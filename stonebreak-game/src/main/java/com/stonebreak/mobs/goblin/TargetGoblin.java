package com.stonebreak.mobs.goblin;

import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobAI;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * A practice target: an unarmed goblin with nothing in its head. It stands on its post and takes hits as a goblin does
 * (same size, resistances and status effects, so the damage numbers are a real goblin's), but it never moves, fights or
 * dies. Not a {@link Goblin}: it has no pack, camp, loadout or drops.
 */
public final class TargetGoblin extends LivingEntity {

    /** Far above any one hit, and refilled every tick: nothing can kill it. */
    private static final float HEALTH = 100_000f;

    private final Vector3d post;

    /** Stands at {@code post} (feet), its front turned to {@code yaw} degrees. */
    public TargetGoblin(World world, Vector3dc post, float yaw) {
        super(world, post, EntityType.GOBLIN);
        this.post = new Vector3d(post);
        this.scale.set(Goblin.MODEL_SCALE);
        this.rotation.y = yaw;
        this.onGround = true;
        setMaxHealth(HEALTH);
        setHealth(HEALTH);
        // The renderer reads the animation state from an AI; this one has no behaviours and is never ticked.
        this.mobAI = new MobAI(this, new Steering(this, 0f, 0f, 0f));
    }

    @Override
    public void update(float deltaTime) {
        super.update(deltaTime);
        setHealth(getMaxHealth());
        velocity.zero();
        position.set(post);
    }

    @Override
    protected void updateAI(float deltaTime) {
        // blank on purpose
    }

    /** It holds its post itself: no gravity, no sliding. */
    @Override
    public boolean isSelfPropelled() {
        return true;
    }

    @Override
    public void applyKnockback(Vector3f horizontalDirection, float horizontalForce, float verticalForce) {
        // rooted to its post
    }

    @Override
    protected boolean hasFootsteps() {
        return false;
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public EntityType getType() {
        return EntityType.GOBLIN;
    }

    @Override
    public void render(Renderer renderer) {
        // Rendering handled by EntityRenderer
    }

    @Override
    public void onInteract(Player player) {
    }

    @Override
    public void onDamage(float damage, DamageSource source) {
        // The number over its head and its voice come from LivingEntityCombat.
    }

    @Override
    protected void onDeath() {
    }

    @Override
    public ItemStack[] getDrops() {
        return new ItemStack[0];
    }
}
