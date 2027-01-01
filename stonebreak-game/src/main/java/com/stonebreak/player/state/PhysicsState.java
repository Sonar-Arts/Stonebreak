package com.stonebreak.player.state;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_player;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.world.World;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The player's body ({@code sbg_player}): where it is, how it moves, what it stands and swims in, what the jump key and flying remember. What
 * happens to it is libstonebreak's ({@code stonebreak/player.h}); the controllers around it ask for their part of that.
 *
 * <p>{@link #getPosition()} and {@link #getVelocity()} are the objects themselves, which others keep and write into: {@link #push} hands what they
 * hold to the native side before a call, {@link #pull} takes them back after it.
 */
public class PhysicsState {

    private static final int ASKS_PHYSICS = PlayerAbi.SBG_STEP_WATER | PlayerAbi.SBG_STEP_CURRENT | PlayerAbi.SBG_STEP_MOVE;

    private final MemorySegment self = Arena.ofAuto().allocate(sbg_player.BYTES, 8);
    private final Vector3d position = new Vector3d();
    private final Vector3f velocity = new Vector3f();

    /** The {@code sbg_player}, with the position and velocity as they are now. What changes them there has to be followed by {@link #pull}. */
    public MemorySegment push() {
        sbg_player.set_x(self, position.x);
        sbg_player.set_y(self, position.y);
        sbg_player.set_z(self, position.z);
        sbg_player.set_vx(self, velocity.x);
        sbg_player.set_vy(self, velocity.y);
        sbg_player.set_vz(self, velocity.z);
        return self;
    }

    /** The {@code sbg_player} for what is neither its position nor its velocity. */
    public MemorySegment handle() {
        return self;
    }

    public void pull() {
        position.set(sbg_player.get_x(self), sbg_player.get_y(self), sbg_player.get_z(self));
        velocity.set(sbg_player.get_vx(self), sbg_player.get_vy(self), sbg_player.get_vz(self));
    }

    /** What a frame does to the body, or some of it: {@code SBG_STEP_*}. Without a world nothing is in its way. */
    public void step(World world, int parts, float dt, float time) {
        boolean moves = (parts & PlayerAbi.SBG_STEP_MOVE) != 0 && !isSpectating();
        MemorySegment physics = (parts & ASKS_PHYSICS) == 0 ? MemorySegment.NULL : physicsOf(world, moves);
        push();
        if (world == null || (parts & PlayerAbi.SBG_STEP_WATER) == 0) {
            step(MemorySegment.NULL, physics, parts, dt, time);
        } else {
            WorldCells.of(world).lend(cells -> step(cells, physics, parts, dt, time));
        }
        pull();
    }

    private int step(MemorySegment cells, MemorySegment physics, int parts, float dt, float time) {
        return GameLibrary.check(PlayerAbi.sbg_player_step(self, GameContent.handle(), cells, physics, parts, dt, time));
    }

    /** The {@code cp_world} of a world, NULL of none. {@code current}: with its doors and torches as they are now. */
    public static MemorySegment physicsOf(World world, boolean current) {
        if (world == null) return MemorySegment.NULL;
        WorldPhysics physics = WorldPhysics.of(world);
        if (current) physics.syncModelBoxes();
        return physics.engine().nativeHandle();
    }

    /** To another place: at rest, in no fall. */
    public void put(double x, double y, double z) {
        PlayerAbi.sbg_player_put(self, x, y, z);
        pull();
    }

    /** {@code SBG_FORGET_*}. */
    public void forget(int what) {
        PlayerAbi.sbg_player_forget(push(), what);
        pull();
    }

    public Vector3d getPosition() { return position; }
    public Vector3f getVelocity() { return velocity; }

    /** Along the ground, blocks per second. */
    public float horizontalSpeed() { return PlayerAbi.sbg_player_speed(push()); }
    /** Along the ground, in the last move, blocks. */
    public float travelled() { return sbg_player.get_travelled(self); }

    public boolean isOnGround() { return sbg_player.get_on_ground(self) != 0; }
    public void setOnGround(boolean onGround) { sbg_player.set_on_ground(self, onGround ? 1 : 0); }

    /** The height a fall is measured from. */
    public double getPreviousY() { return sbg_player.get_fall_from(self); }
    public void setPreviousY(double previousY) { sbg_player.set_fall_from(self, previousY); }

    public boolean wasFalling() { return sbg_player.get_falling(self) != 0; }
    public void setWasFalling(boolean wasFalling) { sbg_player.set_falling(self, wasFalling ? 1 : 0); }

    public boolean isPhysicallyInWater() { return sbg_player.get_in_water(self) != 0; }
    public void setPhysicallyInWater(boolean inWater) { sbg_player.set_in_water(self, inWater ? 1 : 0); }

    public boolean wasInWaterLastFrame() { return sbg_player.get_was_in_water(self) != 0; }
    public void setWasInWaterLastFrame(boolean was) { sbg_player.set_was_in_water(self, was ? 1 : 0); }

    public boolean justEnteredWaterThisFrame() { return sbg_player.get_entered_water(self) != 0; }
    /** How fast it fell into the water it just entered, blocks per second. */
    public float splashSpeed() { return sbg_player.get_splash(self); }

    /** Seconds since it came out of water. */
    public void setWaterExitTime(float t) { sbg_player.set_since_water(self, t); }

    public boolean isFlying() { return sbg_player.get_flying(self) != 0; }
    public boolean isSpectating() { return sbg_player.get_spectating(self) != 0; }
}
