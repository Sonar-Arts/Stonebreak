package com.stonebreak.network.client;

import com.openmason.engine.replication.Interpolator;
import com.stonebreak.mobs.entities.Entity;
import org.joml.Vector3d;

/**
 * Smooths a shadow's network state updates into per-frame position/yaw values: the engine's
 * {@link Interpolator} (bursts play out evenly, a stopped entity rests on its last authoritative
 * position) with Stonebreak's timing, reading and writing the game {@link Entity}.
 */
public final class NetworkInterpolator {

    /** Default snapshot period (server tick) in nanos. */
    public static final long DEFAULT_PERIOD_NS = 50_000_000L;

    private static final Interpolator.Settings SETTINGS = new Interpolator.Settings(DEFAULT_PERIOD_NS,
            // Run on by at most this fraction while the next snapshot is due, then ease back.
            0.25f,
            // With this many waiting, play at double speed until the buffer drains.
            2,
            // An absolute correction farther than this (blocks) is a real relocation: snap instead of
            // sliding the shadow across the gap.
            4.0);

    private final Interpolator motion = new Interpolator(SETTINGS);

    /** Start over at rest at this snapshot (and drop anything buffered). */
    public void seed(double x, double y, double z, float yawDeg, float pitchDeg) {
        motion.seed(x, y, z, yawDeg, pitchDeg, System.nanoTime());
    }

    /**
     * Receive an authoritative state. With no segment playing, it starts one from the entity's
     * currently displayed position; otherwise it waits its turn in the buffer.
     */
    public void receive(double x, double y, double z, float yawDeg, float pitchDeg, Entity displayed) {
        receive(x, y, z, yawDeg, pitchDeg, displayed, false);
    }

    public void receive(double x, double y, double z, float yawDeg, Entity displayed) {
        receive(x, y, z, yawDeg, Float.NaN, displayed, false);
    }

    /** {@link #receive} for an absolute pose: a far one puts the entity there at once. */
    public void receiveAbsolute(double x, double y, double z, float yawDeg, Entity displayed) {
        if (receive(x, y, z, yawDeg, Float.NaN, displayed, true)) {
            displayed.setPosition(x, y, z);
            displayed.setYaw(yawDeg);
        }
    }

    private boolean receive(double x, double y, double z, float yawDeg, float pitchDeg, Entity displayed,
                            boolean absolute) {
        Vector3d shown = displayed.getPosition();
        return motion.receive(x, y, z, yawDeg, pitchDeg, shown.x, shown.y, shown.z, displayed.getYaw(), absolute,
                System.nanoTime());
    }

    /** Per-frame: write interpolated position/yaw onto the entity. */
    public void apply(Entity entity) {
        apply(entity, System.nanoTime());
    }

    /** {@link #apply(Entity)} at an explicit clock reading (tests). */
    void apply(Entity entity, long now) {
        if (motion.sample(now)) {
            entity.setPosition(motion.x(), motion.y(), motion.z());
            entity.setYaw(motion.yaw());
        }
    }

    /** Newest received yaw/pitch/position, played or not. */
    public float currentTargetYaw() { return motion.latest() ? motion.yaw() : 0f; }
    public float currentTargetPitch() { return motion.latest() ? motion.pitch() : 0f; }
    public double targetX() { return motion.latest() ? motion.x() : 0.0; }
}
