package com.stonebreak.mobs.bass;

import com.stonebreak.world.WorldRandom;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobAI;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.List;

/**
 * A largemouth bass: harmless life for the lakes and rivers. It lives in a {@link BassSchool}, is a
 * {@link BassSize} of its own, and bolts as soon as someone gets into the water near it.
 *
 * <p>In the water it moves itself ({@link SwimMotion}), without gravity or buoyancy; out of it, it falls
 * and flops like anything else. {@link EntityType#BASS} has the body of the model as authored, one block
 * long, which each fish scales to its size.
 */
public class Bass extends LivingEntity {

    /** Swimming flat out, its tail beats this many times faster than at a potter. */
    private static final float MAX_TAIL_RATE = 2.5f;
    /** The speed, in blocks per second, its tail beats at the clip's own rate for. */
    private static final float CLIP_SPEED = 1.5f;

    private final BassSize size;
    private final SwimMotion motion;
    private final PlayerLocator players = PlayerLocator.ofWorld(this);
    private BassSchool school = new BassSchool(this);
    private boolean swimming;
    /** Client: where it was drawn last, for how fast it is going. */
    private final Vector3d drawnAt = new Vector3d();

    /** A bass of a random size. */
    public Bass(World world, Vector3dc position) {
        this(world, position, BassSize.random(WorldRandom.of(world).stream("bass sizes")));
    }

    public Bass(World world, Vector3dc position, BassSize size) {
        super(world, position, EntityType.BASS);
        this.size = size;
        float length = size.length();
        setScale(length, length, length);
        setSize(getWidth() * length, getHeight() * length, getLength() * length);
        setMaxHealth(size.maxHealth());
        setHealth(getMaxHealth());
        this.drawnAt.set(position);

        Steering steering = new Steering(this, 0f, 0f, 0f); // the motion gives its own turn speeds
        this.motion = new SwimMotion(this, steering);
        this.mobAI = new MobAI(this, steering,
                new StrandedBehavior(this), new BoltBehavior(this), new SchoolBehavior(this));
    }

    public BassSize size() {
        return size;
    }

    SwimMotion motion() {
        return motion;
    }

    /** The middle of its body, where it is asked whether it is in the water. */
    Vector3d middle() {
        return getPosition().add(0.0, getHeight() * 0.5, 0.0);
    }

    /** Where to swim now to end up at {@code place}: straight there, or along {@code route} when a bank is in the way. */
    Vector3d wayTo(Vector3d place, WaterRoute route, float deltaTime) {
        if (canSwimTo(place)) {
            route.forget();
            return place;
        }
        Vector3d next = route.to(this, place, deltaTime);
        return next != null ? next : place;
    }

    /** Whether it could swim straight to {@code point} (a place for its feet, as positions are). */
    boolean canSwimTo(Vector3dc point) {
        Vector3d from = middle();
        return SwimSpace.around(world, from.x, from.y, from.z)
                .clear(from, new Vector3d(point).add(0.0, getHeight() * 0.5, 0.0), flank());
    }

    /** From its middle to the tip of its nose. */
    float nose() {
        return size.length() * 0.5f;
    }

    /** Half its width, a hair less so that a flank along a bank does not count as in it. */
    float flank() {
        return getWidth() * 0.45f;
    }

    // ─── School ──────────────────────────────────────────────────────────────

    BassSchool school() {
        return school;
    }

    /** Leaves the school it is in for {@code other}. */
    void join(BassSchool other) {
        if (other != school) {
            school.remove(this);
            other.add(this);
            school = other;
        }
    }

    /** On its own from now on. */
    void leaveSchool() {
        school.remove(this);
        school = new BassSchool(this);
    }

    @Override
    public void onSpawnedWithGroup(List<Entity> group) {
        BassSchool.gather(group.stream().filter(Bass.class::isInstance).map(Bass.class::cast).toList());
    }

    @Override
    protected void updateAI(float deltaTime) {
        if (school.leader() == this) {
            school.tick(players, random(), deltaTime);
        }
        super.updateAI(deltaTime);
    }

    // ─── Water ───────────────────────────────────────────────────────────────

    @Override
    public boolean isAquatic() {
        return true;
    }

    @Override
    public boolean canSwim() {
        return true;
    }

    /** Whether it is in water, where it moves itself. */
    boolean isSwimming() {
        return swimming;
    }

    @Override
    public boolean isSelfPropelled() {
        return swimming;
    }

    @Override
    protected void applyPhysics(float deltaTime) {
        Vector3d middle = middle();
        swimming = new SwimSpace(world, false).open(middle.x, middle.y, middle.z);
        if (!swimming) {
            super.applyPhysics(deltaTime);
            return;
        }
        setAge(getAge() + deltaTime);
        setSubmersion(1f);
        if (isStunned()) {
            motion.hover(); // nothing steers it: the water stops it
        }
        motion.move(deltaTime);
    }

    // ─── Client ──────────────────────────────────────────────────────────────

    /** The faster it goes, the faster it beats its tail. */
    @Override
    public void updateClientVisuals(float deltaTime) {
        float speed = deltaTime > 0f ? (float) getPosition().distance(drawnAt) / deltaTime : 0f;
        drawnAt.set(getPosition());
        super.updateClientVisuals(deltaTime * Math.max(1f, Math.min(MAX_TAIL_RATE, speed / CLIP_SPEED)));
    }

    @Override
    protected float clipFadeSeconds() {
        return 0.25f;
    }

    @Override
    protected boolean hasFootsteps() {
        return false;
    }

    // ─── Entity plumbing ─────────────────────────────────────────────────────

    @Override
    public EntityType getType() {
        return EntityType.BASS;
    }

    /** The waters fill up again by themselves; no fish is saved with the world. */
    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public void onDamage(float damage, DamageSource source) {
        mobAI.onDamaged(damage);
    }

    @Override
    protected void onDeath() {
        mobAI.cleanup();
        for (ItemStack drop : getDrops()) {
            DropUtil.createItemDrop(world, getPosition(), drop);
        }
    }

    @Override
    public void onRemovedFromWorld() {
        super.onRemovedFromWorld();
        leaveSchool();
    }

    @Override
    public ItemStack[] getDrops() {
        return new ItemStack[] {new ItemStack(ItemType.BASS, 1)};
    }

    @Override
    public int getXpReward() {
        return 2;
    }
}
