package com.stonebreak.mobs.vulture;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.format.oma.ParsedAnimClip;
import com.stonebreak.audio.EntitySounds;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobAI;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import com.stonebreak.mobs.sbe.MobStateMapping;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.util.DropUtil;
import com.stonebreak.vehicles.Rideable;
import com.stonebreak.vehicles.SeatToken;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The Dire Vulture: hunts the stony peaks from noon to sunset, stoops on prey and carries it back to
 * its nest for the chicks. Whoever it carries is its one rider ({@link Rideable}, a
 * {@linkplain #isCaptor() captor}); the seat crosses the wire in its visual state.
 *
 * <p>What it does is {@link VultureHuntBehavior}'s. In the air it is {@linkplain #isSelfPropelled()
 * self-propelled} as a goose is; its box then reaches down over what hangs from its talons, so prey is
 * never dragged through the ground.
 */
public class DireVulture extends LivingEntity implements Rideable {

    /** The one seat: what is in the talons. */
    public static final int TALONS = 0;

    // Its voice, bound by its SBE.
    /** The warning as it starts its dive. */
    static final String EVENT_SCREECH = "screech";
    /** The talons closing on prey that did not save. */
    static final String EVENT_GRAB = "grab";
    /** One beat of the wings; heard from the clip on each client, never sent. */
    static final String EVENT_WINGBEAT = "wingbeat";

    private static final float TURN_SPEED = 150f;

    private final PlayerLocator players = PlayerLocator.ofWorld(this);
    private final VultureWings wings;
    private final VultureHuntBehavior hunt;

    private VultureHome home;
    /** Its nest when it has none: where it was when it first acted. */
    private VultureHome makeshift;

    /** Server: the player in the talons, or -1; or the animal, or null. */
    private int heldPlayer = -1;
    private Entity heldEntity;
    /** Whether the held animal was in an entity manager, so that losing its handle means it left the world. */
    private boolean heldEntityTracked;
    /** How far below its feet its box reaches; only while it moves. */
    private float reachBelow;
    /** Client: the wing beat last heard, or -1 while the wings are still. */
    private int lastBeat = -1;
    /** Client shadow: the replicated token of whoever is in the talons. */
    private String talonToken = SeatToken.EMPTY;

    public DireVulture(World world, Vector3dc position) {
        super(world, position, EntityType.DIRE_VULTURE);
        Steering steering = new Steering(this, TURN_SPEED, 0f, 0f);
        this.wings = new VultureWings(this, steering);
        this.hunt = new VultureHuntBehavior(this, wings);
        this.mobAI = new MobAI(this, steering, hunt);
    }

    /** The nest it hunts for; null for one spawned by command. */
    public void setHome(VultureHome home) {
        this.home = home;
    }

    public VultureHome home() {
        return home;
    }

    /** The nest it goes by: its own, or for a bird without one the spot it first acted on. */
    VultureHome den() {
        if (home != null) {
            return home;
        }
        if (makeshift == null) {
            makeshift = new MakeshiftHome(getPosition());
        }
        return makeshift;
    }

    /** Server: player {@code playerId} hurt one of its chicks. It takes them and drops them far off. */
    public void avenge(int playerId) {
        hunt.avenge(new PlayerPrey(players, playerId));
    }

    /** What it is up to; for tests. */
    VultureHuntBehavior hunt() {
        return hunt;
    }

    void emit(String event) {
        EntitySounds.emit(this, event);
    }

    // ─── Flight ──────────────────────────────────────────────────────────────

    /** On the wing it moves itself, without gravity. Stunned, it drops like anything else. */
    @Override
    public boolean isSelfPropelled() {
        return wings.airborne() && !isStunned();
    }

    @Override
    protected void applyPhysics(float deltaTime) {
        if (!isSelfPropelled()) {
            super.applyPhysics(deltaTime);
            return;
        }
        age += deltaTime;
        reachBelow = load();
        if (reachBelow > 0f && !wings.fits(position)) {
            reachBelow = 0f; // just taken, beside a step in the ground: a box starting in it would stick there
        }
        wings.move(deltaTime);
        reachBelow = 0f;
    }

    /** While it moves, what it carries is part of its body. */
    @Override
    public float getLegHeight() {
        return super.getLegHeight() + reachBelow;
    }

    @Override
    protected float clipFadeSeconds() {
        return 0.35f;
    }

    /** It flies or it stands. */
    @Override
    protected boolean hasFootsteps() {
        return false;
    }

    @Override
    public void update(float deltaTime) {
        if (isStunned()) {
            openTalons();
        }
        super.update(deltaTime);
    }

    /** Client: a beat is heard each time the flapping clip comes round, from the bird as it is drawn. */
    @Override
    public void updateClientVisuals(float deltaTime) {
        super.updateClientVisuals(deltaTime);
        float period = beatSeconds();
        int beat = period > 0f ? (int) (clipClock.clipTime() / period) : -1;
        if (beat != lastBeat && beat >= 0 && lastBeat >= 0) {
            EntitySounds.playAt(this, EVENT_WINGBEAT);
        }
        lastBeat = beat;
    }

    /** How long one beat of the current clip takes: the clip's length, or 0 on still wings. */
    private float beatSeconds() {
        MobBehaviorState state = mobAI.getCurrentState();
        if (state != MobBehaviorState.FLYING && state != MobBehaviorState.CARRY) {
            return 0f;
        }
        EntityAsset asset = SbeEntityRegistry.get(getType().getSbeObjectId());
        ParsedAnimClip clip = asset != null ? asset.clipFor(MobStateMapping.sbeState(getType(), state)) : null;
        return clip != null ? clip.duration() : 0f;
    }

    // ─── The talons ──────────────────────────────────────────────────────────

    @Override
    public int seatCount() {
        return 1;
    }

    @Override
    public boolean isCaptor() {
        return true;
    }

    /** The grip, turned with the bird. */
    @Override
    public Vector3d seatPosition(int seat, Vector3d dest) {
        double yaw = Math.toRadians(getRotation().y);
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        return dest.set(getPosition()).add(
                VultureTuning.GRIP_X * cos + VultureTuning.GRIP_Z * sin,
                VultureTuning.GRIP_Y,
                -VultureTuning.GRIP_X * sin + VultureTuning.GRIP_Z * cos);
    }

    @Override
    public float seatYaw(int seat) {
        return getRotation().y;
    }

    @Override
    public String seatToken(int seat) {
        return talonToken;
    }

    /** Server: closes the talons on player {@code playerId}. */
    public void holdPlayer(int playerId) {
        heldPlayer = playerId;
        heldEntity = null;
        wings.setLoad(load());
    }

    /** Server: closes the talons on {@code prey}. */
    public void holdEntity(Entity prey) {
        heldPlayer = -1;
        heldEntity = prey;
        heldEntityTracked = prey.getEntityHandle() != 0L;
        prey.setVehicle(this, TALONS);
        wings.setLoad(load());
    }

    /** Server: opens the talons; whoever is in them, player or animal, falls from where they are. */
    public void openTalons() {
        int player = heldPlayer;
        Entity prey = heldEntity;
        heldPlayer = -1;
        heldEntity = null;
        wings.setLoad(0f);
        if (player >= 0) {
            players.releasePlayer(player, this);
        }
        if (prey != null && prey.getVehicle() == this) {
            prey.setVehicle(null, -1);
        }
    }

    /** How far what it holds hangs below its feet, in blocks; 0 with empty talons. */
    float load() {
        float height;
        if (heldPlayer >= 0) {
            height = PlayerConstants.PLAYER_HEIGHT;
        } else if (heldEntity != null) {
            height = heldEntity.getHeight() + (heldEntity instanceof LivingEntity mob ? mob.getLegHeight() : 0f);
        } else {
            return 0f;
        }
        return Math.max(0f, height - VultureTuning.GRIP_Y);
    }

    /** Server: the player held, or -1. */
    public int heldPlayer() {
        return heldPlayer;
    }

    /** Server: the animal held, or null once it is dead or gone. */
    public Entity heldEntity() {
        boolean here = heldEntity != null && heldEntity.isAlive() && heldEntity.getVehicle() == this
                && !(heldEntityTracked && heldEntity.getEntityHandle() == 0L);
        return here ? heldEntity : null;
    }

    // ─── Replication: "<clip>;<seat token>" ──────────────────────────────────

    @Override
    public String networkVisualState() {
        Entity prey = heldEntity();
        String token = heldPlayer >= 0 ? SeatToken.player(heldPlayer)
                : prey != null && prey.getNetworkId() >= 0 ? SeatToken.entity(prey.getNetworkId())
                : SeatToken.EMPTY;
        return MobStateMapping.sbeState(getType(),
                mobAI != null ? mobAI.getCurrentState() : MobBehaviorState.IDLE) + ";" + token;
    }

    @Override
    public void applyNetworkState(String state) {
        if (state == null) {
            return;
        }
        int split = state.indexOf(';');
        super.applyNetworkState(split < 0 ? state : state.substring(0, split));
        talonToken = split < 0 ? SeatToken.EMPTY : state.substring(split + 1);
    }

    // ─── Entity plumbing ─────────────────────────────────────────────────────

    @Override
    public void render(Renderer renderer) {
        // Rendering handled by EntityRenderer.
    }

    @Override
    public EntityType getType() {
        return EntityType.DIRE_VULTURE;
    }

    /** The nest owns its birds and brings them back; none is saved with the world. */
    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public void onInteract(Player player) {
        // It would rather eat you.
    }

    @Override
    public void onDamage(float damage, DamageSource source) {
        if (mobAI != null) {
            mobAI.onDamaged(damage);
        }
    }

    /** Unloaded, despawned or dead: nobody goes with it. */
    @Override
    public void onRemovedFromWorld() {
        super.onRemovedFromWorld();
        openTalons();
    }

    @Override
    protected void onDeath() {
        openTalons();
        if (mobAI != null) {
            mobAI.cleanup();
        }
        for (ItemStack drop : getDrops()) {
            DropUtil.createItemDrop(world, getPosition(), drop);
        }
        if (home != null) {
            home.birdDied(this);
        }
    }

    @Override
    public ItemStack[] getDrops() {
        return new ItemStack[] {
                new ItemStack(ItemType.RAW_VULTURE, 1 + (int) (Math.random() * 2)),
                new ItemStack(ItemType.VULTURE_FEATHER, 2 + (int) (Math.random() * 3))};
    }

    @Override
    public int getXpReward() {
        return 25;
    }
}
