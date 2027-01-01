package com.stonebreak.mobs.entities;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_bobber_state;
import com.stonebreak.assets.GameContent;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;

/**
 * The bobber of a cast fishing rod. It is thrown in an arc, and where it comes down it stays; in water a fish bites after a while, and lets go of it
 * again when nobody reels it in. That is libstonebreak's ({@code things/fishing.cpp}).
 */
public class FishingBobber extends Entity {

    /** {@code sbg_bobber_state}, in the entity. */
    private final MemorySegment values;

    public FishingBobber(World world, Vector3dc position, Vector3f direction) {
        super(world, position, desc -> {
            try (Scratch s = Scratch.open()) {
                return ThingsAbi.sbg_bobber_create(desc, ThingHost.FUNCTIONS, GameContent.handle(), s.floats(direction.x, direction.y, direction.z));
            }
        });
        values = ThingHost.values(this, ThingsAbi.sbg_bobber_values(handle()), sbg_bobber_state.BYTES);
    }

    @Override
    public void update(float deltaTime) {
        ThingHost.tick(this, deltaTime);
    }

    /** How far over or under its place it is drawn: in water it bobs, and with a fish on it it is pulled under. */
    public float getBobOffset() {
        return ThingsAbi.sbg_bobber_offset(handle());
    }

    @Override
    public EntityType getType() {
        return EntityType.BOBBER;
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    public boolean isSettled() {
        return sbg_bobber_state.get_settled(values) != 0;
    }

    public boolean isFishBiting() {
        return sbg_bobber_state.get_bites(values) != 0;
    }

    // ─── Replication (#341: the bobber is a server entity; clients hold shadows) ─────────

    /** Replicated visual states: in flight or on land, floating, biting. */
    static final String STATE_CAST = "cast";
    static final String STATE_FLOAT = "float";
    static final String STATE_BITE = "bite";

    @Override
    public String networkVisualState() {
        if (sbg_bobber_state.get_floats(values) == 0) return STATE_CAST;
        return isFishBiting() ? STATE_BITE : STATE_FLOAT;
    }

    /** Shadow side: adopt the server bobber's float/bite state so {@link #getBobOffset} matches it. */
    @Override
    public void applyNetworkState(String state) {
        boolean floats = STATE_FLOAT.equals(state) || STATE_BITE.equals(state);
        sbg_bobber_state.set_floats(values, floats ? 1 : 0);
        sbg_bobber_state.set_bites(values, STATE_BITE.equals(state) ? 1 : 0);
        sbg_bobber_state.set_settled(values, floats ? 1 : 0);
    }

    /** Shadows skip {@link #update}: advance the clock the bob animation reads. */
    @Override
    public void updateClientVisuals(float deltaTime) {
        setAge(getAge() + deltaTime);
    }

    /**
     * The live bobber cast by player {@code ownerPlayerId} in {@code entityManager} (its
     * replicated shadow on a client), or null.
     */
    public static FishingBobber findOwnedBy(EntityManager entityManager, int ownerPlayerId) {
        if (entityManager == null || ownerPlayerId < 0) {
            return null;
        }
        for (Entity e : entityManager.getEntitiesByType(EntityType.BOBBER)) {
            if (e instanceof FishingBobber bobber && bobber.isAlive()
                    && bobber.getOwnerPlayerId() == ownerPlayerId) {
                return bobber;
            }
        }
        return null;
    }
}
