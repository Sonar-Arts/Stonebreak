package com.stonebreak.mobs.entities.runes;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * How the Glint cantrip's orb of light trails its caster: on a slow spring toward a spot ahead of the eye, to the right and up, so a turn of the head
 * or a jump moves it smoothly and late ({@code sbg_follow}, {@code things/orbs.cpp}). The server's orb has one of its own; this one is for the
 * caster's client, which steps it every frame from the camera, so that the light moves at the frame rate and not at the network's.
 */
public final class LightOrbFollow {

    /** A solid-block test at a world point (a spot inside a wall is pulled back toward the eye). */
    @FunctionalInterface
    public interface Solid {
        boolean at(double x, double y, double z);
    }

    /** Where the orb rests, in the view's own axes from the eye, blocks: ahead, to the right, up. */
    static final double AHEAD = ThingsAbi.SBG_FOLLOW_AHEAD, RIGHT = ThingsAbi.SBG_FOLLOW_RIGHT, UP = ThingsAbi.SBG_FOLLOW_UP;

    private final MemorySegment follow;

    /** Starts the orb at {@code at}, at rest (it leaves the caster's fingertip). */
    public LightOrbFollow(Vector3dc at) {
        try (Scratch s = Scratch.open()) {
            MemorySegment made = ThingsAbi.sbg_follow_create(s.point(at));
            if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
            follow = made.reinterpret(Arena.ofAuto(), ThingsAbi::sbg_follow_destroy);
        }
    }

    /** Where the orb is now. */
    public Vector3dc position() {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(24);
            ThingsAbi.sbg_follow_at(follow, at);
            return read(at, new Vector3d());
        }
    }

    private static Vector3d read(MemorySegment at, Vector3d dest) {
        return dest.set(at.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), at.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), at.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
    }

    /**
     * Advances the orb {@code dt} seconds toward its spot by the caster's {@code eye} looking along {@code look}
     * (any length); {@code solid} may be null (no walls).
     */
    public void step(float dt, Vector3dc eye, Vector3fc look, Solid solid) {
        if (eye == null || look == null) return;
        try (Scratch s = Scratch.open()) {
            MemorySegment from = s.point(eye), way = s.floats(look.x(), look.y(), look.z());
            Ground.lend(solid, ask -> ThingsAbi.sbg_follow_step(follow, dt, from, way, ask, MemorySegment.NULL));
        }
    }

    /** The orb's resting spot for an eye looking along {@code look}, nearer to the eye while it would sit inside a solid block. */
    public Vector3d spot(Vector3dc eye, Vector3fc look, Solid solid, Vector3d dest) {
        try (Scratch s = Scratch.open()) {
            MemorySegment from = s.point(eye), way = s.floats(look.x(), look.y(), look.z()), out = s.bytes(24);
            Ground.lend(solid, ask -> ThingsAbi.sbg_follow_spot(follow, from, way, ask, MemorySegment.NULL, out));
            return read(out, dest);
        }
    }

    /** The unit look direction of a camera yaw / pitch, degrees ({@code Camera}'s convention, as players replicate). */
    public static Vector3f look(double yawDegrees, double pitchDegrees) {
        double yaw = Math.toRadians(yawDegrees), pitch = Math.toRadians(pitchDegrees);
        return new Vector3f((float) (Math.cos(yaw) * Math.cos(pitch)), (float) Math.sin(pitch),
                (float) (Math.sin(yaw) * Math.cos(pitch)));
    }
}
