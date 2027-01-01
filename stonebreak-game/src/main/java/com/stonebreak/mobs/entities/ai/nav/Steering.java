package com.stonebreak.mobs.entities.ai.nav;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.Mind;
import org.joml.Vector3f;

/**
 * Turns an intended heading into actual movement: rotation toward the travel direction, horizontal
 * velocity, and the hop that gets a body over a ledge ({@code sbg_mind_steer}, {@code stonebreak/minds.h}).
 *
 * <p>Steering is separate from routing on purpose. A route says which way to go; this says how the
 * body gets there, and plenty of behaviour needs one without the other — fleeing straight away from
 * a threat, paddling across water, turning to face something while standing still.
 */
public final class Steering {

    private final Mind mind;

    public Steering(LivingEntity entity, float rotationSpeedDegPerSec,
                    float hopBoostSpeed, float hopDurationSeconds) {
        mind = new Mind(entity);
        EntityHost.check(MindsAbi.sbg_mind_steer(mind.handle(), rotationSpeedDegPerSec, hopBoostSpeed, hopDurationSeconds));
    }

    /** The mind this is a part of; the mob's {@link PathAgent} joins it. */
    public Mind mind() {
        return mind;
    }

    /** Advances cooldowns; call once per tick before issuing movement. */
    public void tick(float deltaTime) {
        EntityHost.check(MindsAbi.sbg_mind_rest(mind.handle(), deltaTime));
    }

    /**
     * One tick of steering along a heading: rotate toward it, optionally hop an obstacle in the
     * way, and drive horizontal velocity.
     *
     * @param direction       normalized horizontal heading
     * @param speedMultiplier scales the entity's base move speed for this behaviour
     * @param allowJump       false to suppress the obstacle hop (swimming, for one)
     */
    public void steerAlong(Vector3f direction, float speedMultiplier, float deltaTime, boolean allowJump) {
        EntityHost.check(MindsAbi.sbg_mind_go(mind.handle(), direction.x, direction.z, speedMultiplier, deltaTime, allowJump ? 1 : 0));
    }

    /**
     * Gets the mob upward: a jump on land, a swim stroke in water. Routes and the obstacle probe
     * share its one cooldown, which is what stops the two firing as a double hop; the water case is
     * what lets a floating mob climb out over a bank.
     *
     * @return whether the mob actually pushed upward
     */
    public boolean requestJump() {
        return EntityHost.check(MindsAbi.sbg_mind_rise(mind.handle())) != 0;
    }

    /** Zeroes horizontal velocity (idling, grazing, standing to look at something). */
    public void stopMoving() {
        EntityHost.check(MindsAbi.sbg_mind_halt(mind.handle()));
    }

    /**
     * Turns the entity toward {@code direction} at an explicit rate without touching velocity, so
     * behaviours that move outside the ground path (flight) still take their facing from here and
     * the facing rule stays in exactly one place.
     */
    public void faceDirection(Vector3f direction, float turnSpeedDegPerSec, float deltaTime) {
        EntityHost.check(MindsAbi.sbg_mind_turn(mind.handle(), direction.x, direction.z, turnSpeedDegPerSec, deltaTime));
    }

    /**
     * How far the entity still has to turn to face {@code direction}, in degrees along the shortest
     * arc. Always non-negative — so a behaviour can wait until a mob is actually pointing somewhere
     * before acting, without re-deriving the target yaw itself.
     */
    public float yawErrorTo(Vector3f direction) {
        return MindsAbi.sbg_mind_turn_left(mind.handle(), direction.x, direction.z);
    }
}
