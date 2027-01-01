package com.stonebreak.mobs.entities;

import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_drop_state;
import com.stonebreak.assets.GameContent;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.NetItemStack;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

import java.lang.foreign.MemorySegment;

/**
 * What lies about until somebody takes it. How it falls, bounces and floats, who near by becomes part of it, and how long it stays are libstonebreak's
 * ({@code things/drops.cpp}).
 */
public abstract class Drop extends Entity {

    private static final float PICKUP_RANGE = 1.5f;

    /** {@code sbg_drop_state}, in the entity. */
    private final MemorySegment values;

    Drop(World world, Vector3dc position, int item, int count, String state) {
        super(world, position, desc -> {
            try (Scratch s = Scratch.open()) {
                MemorySegment stack = s.bytes(sbg_stack.BYTES);
                sbg_stack.set_item(stack, item);
                sbg_stack.set_count(stack, count);
                sbg_stack.set_state(stack, s.of(state));
                return ThingsAbi.sbg_drop_create(desc, ThingHost.FUNCTIONS, GameContent.handle(), stack);
            }
        });
        values = ThingHost.values(this, ThingsAbi.sbg_drop_values(handle()), sbg_drop_state.BYTES);
    }

    /** What a player who takes {@code count} of it gets. */
    abstract NetItemStack packed(int count);

    /**
     * How many the nearest player in range with room for them takes now. The server decides; on a client it is added when the server says so, and what
     * does not fit stays here.
     */
    final int taken(int count) {
        return MultiplayerSession.tryServerPickup(getPosition(), PICKUP_RANGE, packed(count));
    }

    @Override
    public void update(float deltaTime) {
        ThingHost.tick(this, deltaTime);
    }

    /** A shadow does not live, but it hovers and turns by its age. */
    @Override
    public void updateClientVisuals(float deltaTime) {
        setAge(getAge() + deltaTime);
    }

    /** How many items it holds. */
    public int getStackCount() { return sbg_drop_state.get_count(values); }
    public void setStackCount(int count) { sbg_drop_state.set_count(values, Math.max(1, count)); }

    /** Seconds until it is gone. */
    public float getDespawnTimer() { return sbg_drop_state.get_left(values); }
    public void setDespawnTimer(float timer) { sbg_drop_state.set_left(values, timer); }

    /** Seconds until somebody can take it: longer for what was thrown away on purpose. */
    public void setPickupDelay(float seconds) { sbg_drop_state.set_wait(values, seconds); }

    /** The angle (radians) that its turning and hovering begin at. */
    public float getHoverPhase() { return sbg_drop_state.get_phase(values); }
}
