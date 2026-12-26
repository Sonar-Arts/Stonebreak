package com.stonebreak.mobs.bass;

import com.stonebreak.mobs.entities.ai.nav.AirborneMotion;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * How a bass gets through the water: it always moves the way it faces, turns away from banks before it
 * reaches them, and rises over a shelf in its way. It never swims out of the water it is in.
 */
final class SwimMotion {

    /** Headings weighed when the way ahead is not clear, evenly round the compass. */
    private static final int HEADINGS = 16;
    /** Seconds of travel, on top of its own length, that must be clear ahead. */
    private static final float LOOK_SECONDS = 0.4f;
    /** What keeping to the wanted way, and to the way it faces, is worth against clear water. */
    private static final float KEEP_COURSE = 0.6f;
    private static final float KEEP_FACING = 0.25f;
    /** Share of its pace it keeps while it still faces well off its heading. */
    private static final float TURNING_PACE = 0.2f;
    /** Water it leaves under and over itself. */
    private static final double MARGIN = 0.1;
    /** With its nose against something it still pushes on this fast, to slip along it. */
    private static final float NUDGE = 0.3f;
    private static final float MIN_CLIMB = 0.4f;
    /** How fast it can rise or sink, as a share of its speed. */
    private static final float CLIMB_SHARE = 0.7f;
    private static final float MIN_LOOK = 0.3f;
    /** What is left of its speed after a tick of not swimming. */
    private static final float GLIDE = 0.8f;

    private final Bass fish;
    private final Steering steering;
    private final AirborneMotion body;
    private final Vector3f heading = new Vector3f();

    SwimMotion(Bass fish, Steering steering) {
        this.fish = fish;
        this.steering = steering;
        this.body = new AirborneMotion(fish);
    }

    /** One tick of swimming to {@code point}, a place for its feet, or as near to it as the water allows. */
    void swimTo(Vector3dc point, float speed, float turnSpeed, float deltaTime) {
        float x = (float) (point.x() - fish.getX());
        float z = (float) (point.z() - fish.getZ());
        float level = (float) Math.sqrt(x * x + z * z);
        float steep = (float) Math.abs(point.y() - fish.getY());
        Vector3f ahead = fish.getForwardDirection();
        swim(level > 1.0e-3f ? x / level : ahead.x, level > 1.0e-3f ? z / level : ahead.z, point.y(), level,
                speed * Math.min(1f, level / Math.max(0.1f, steep)), speed, turnSpeed, deltaTime);
    }

    /** One tick of swimming on along the unit heading, at the depth it is at. */
    void swimAlong(Vector3f direction, float speed, float turnSpeed, float deltaTime) {
        swim(direction.x, direction.z, fish.getY(), Float.MAX_VALUE, speed, speed, turnSpeed, deltaTime);
    }

    /**
     * @param distance how far along the heading it means to go: what lies beyond does not matter
     * @param speed    along the heading, and {@code climbSpeed} up or down
     */
    private void swim(float dirX, float dirZ, double depthY, float distance, float speed, float climbSpeed,
                      float turnSpeed, float deltaTime) {
        Vector3d at = fish.middle();
        SwimSpace water = SwimSpace.around(fish.getWorld(), at.x, at.y, at.z);
        double skim = water.surface(at.x, at.y, at.z) - fish.getHeight() - MARGIN; // belly depth just under the surface
        double skimMiddle = skim + fish.getHeight() * 0.5;
        float pace = speed * fish.getMoveSpeedMultiplier();
        float look = Math.min(fish.nose() + pace * LOOK_SECONDS, Math.max(MIN_LOOK, distance));

        chooseHeading(water, at, skimMiddle, dirX, dirZ, look);
        steering.faceDirection(heading, turnSpeed, deltaTime);
        Vector3f facing = fish.getForwardDirection();

        float clear = water.reach(at.x, at.y, at.z, facing.x, facing.z, fish.flank(), look);
        if (clear < look && water.reach(at.x, skimMiddle, at.z, facing.x, facing.z, fish.flank(), look) > clear) {
            depthY = skim; // a shelf ahead: over it
        }
        float along = Math.max(TURNING_PACE, facing.x * heading.x + facing.z * heading.z);
        float ahead = pace * along;
        if (clear < look) {
            ahead = Math.min(ahead, Math.max(NUDGE, (clear - fish.nose()) / LOOK_SECONDS));
        }

        double x = at.x + facing.x * fish.nose();
        double z = at.z + facing.z * fish.nose();
        double lowest = (water.open(x, at.y, z) ? water.bed(x, at.y, z) : water.bed(at.x, at.y, at.z)) + MARGIN;
        double wanted = Math.min(Math.max(depthY, lowest), skim) - fish.getY();
        float climb = Math.max(MIN_CLIMB, climbSpeed * fish.getMoveSpeedMultiplier() * CLIMB_SHARE);
        fish.setVelocity(new Vector3f(facing.x * ahead,
                (float) Math.max(-climb, Math.min(climb, wanted * 2.0)), facing.z * ahead));
    }

    /** One tick of hanging in the water where it is. */
    void hover() {
        fish.setVelocity(fish.getVelocity().mul(GLIDE));
    }

    /** The wanted heading when it is clear, else the best trade of clear water, course and facing. */
    private void chooseHeading(SwimSpace water, Vector3d at, double skimMiddle, float dirX, float dirZ, float look) {
        heading.set(dirX, 0f, dirZ);
        if (reach(water, at, skimMiddle, dirX, dirZ, look) >= look) {
            return;
        }
        Vector3f facing = fish.getForwardDirection();
        float best = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < HEADINGS; i++) {
            double angle = Math.PI * 2 * i / HEADINGS;
            float x = (float) Math.cos(angle);
            float z = (float) Math.sin(angle);
            float score = reach(water, at, skimMiddle, x, z, look) / look
                    + KEEP_COURSE * (x * dirX + z * dirZ) + KEEP_FACING * (x * facing.x + z * facing.z);
            if (score > best) {
                best = score;
                heading.set(x, 0f, z);
            }
        }
    }

    /** Clear water at its own depth or along the surface, whichever goes further. */
    private float reach(SwimSpace water, Vector3d at, double skimMiddle, float x, float z, float look) {
        float here = water.reach(at.x, at.y, at.z, x, z, fish.flank(), look);
        return here >= look ? here : Math.max(here, water.reach(at.x, skimMiddle, at.z, x, z, fish.flank(), look));
    }

    /** Carries the body one tick along its velocity, however it came by it, without leaving the water. */
    void move(float deltaTime) {
        Vector3d at = fish.middle();
        SwimSpace water = SwimSpace.around(fish.getWorld(), at.x, at.y, at.z);
        Vector3f v = fish.getVelocity();
        double x = at.x + v.x * deltaTime;
        double z = at.z + v.z * deltaTime;
        if (!water.open(x, at.y, z)) { // along the bank, not into it
            boolean alongX = water.open(x, at.y, at.z);
            boolean alongZ = !alongX && water.open(at.x, at.y, z);
            v.x = alongX ? v.x : 0f;
            v.z = alongZ ? v.z : 0f;
        }
        double skim = water.surface(at.x, at.y, at.z) - fish.getHeight();
        v.y = (float) Math.min(v.y, Math.max(0.0, skim - fish.getY()) / deltaTime);
        fish.setVelocity(v);
        body.move(deltaTime);
    }
}
