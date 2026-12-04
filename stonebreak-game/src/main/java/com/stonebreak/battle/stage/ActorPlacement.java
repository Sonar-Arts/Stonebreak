package com.stonebreak.battle.stage;

import com.openmason.engine.entity.model.EntityGeometry;
import com.stonebreak.battle.api.ActorPose;
import com.stonebreak.battle.api.BattleStageLayout;
import com.stonebreak.battle.api.CombatantId;
import org.joml.Vector3f;

/**
 * Where and which way a battle actor's SBE model is drawn. Pure math, GL-free.
 *
 * <p><b>Yaw convention</b>: the model standard - every model's front is -Z - and its one rule,
 * {@code ModelFacing}: the SBE base transform is {@code T(position) · Ry(yaw) · S(scale)}, and the yaw
 * that turns the -Z front onto a world direction is {@code ModelFacing.yawToward}. The monk (the player
 * model) and the Ice Archon are both authored to it, so no actor carries a correction.
 *
 * <p><b>Vertical convention</b>: the preview render path places the model-space origin at the given
 * position with no ground anchoring, so the lowest rest-pose vertex ({@code restMinY}) is lifted onto
 * the floor here, exactly as {@code SbeRenderSupport.groundAnchoredPosition} does for live mobs.
 */
public final class ActorPlacement {
    private ActorPlacement() {}

    /**
     * Model-origin position and yaw to hand to the SBE preview renderer.
     *
     * @param position   world position of the model-space origin
     * @param yawDegrees rotation about +Y, in the SBE renderer's sense
     */
    public record Placement(Vector3f position, float yawDegrees) {
        public Placement {
            position = new Vector3f(position);
        }
    }

    /**
     * Yaw that points a model along a world direction.
     *
     * @param facing world direction to face (only X/Z are used; need not be normalized)
     * @return yaw in degrees, normalized to [0, 360)
     */
    public static float yawDegrees(Vector3f facing) {
        float yaw = com.openmason.engine.model.ModelFacing.yawToward(facing.x, facing.z);
        yaw %= 360f;
        return yaw < 0f ? yaw + 360f : yaw;
    }

    /**
     * World direction a model drawn at {@code yawDegrees} actually faces: the inverse of
     * {@link #yawDegrees}, its -Z front turned by {@code Ry(yaw)}.
     */
    public static Vector3f facingOf(float yawDegrees) {
        return com.openmason.engine.model.ModelFacing.forward(yawDegrees, new Vector3f());
    }

    /** How far below the floor a fading actor has sunk: 0 when fully present, its whole height when gone. */
    public static float sinkDepth(float presence, float height) {
        float p = Math.max(0f, Math.min(1f, presence));
        return (1f - p) * Math.max(0f, height);
    }

    /**
     * Places one combatant for this frame.
     *
     * @param restMinY     lowest rest-pose model-space Y of the asset ({@code EntityGeometry.restMinY})
     * @param scaleY       vertical render scale
     * @param sinkOnFade   true to lower the actor into the floor as {@code pose.presence()} falls
     */
    public static Placement place(BattleStageLayout layout, CombatantId id, ActorPose pose,
                                  float restMinY, float scaleY, boolean sinkOnFade) {
        Vector3f feet = layout.feet(id, pose);
        float y = feet.y - restMinY * scaleY;
        if (sinkOnFade) {
            y -= sinkDepth(pose.presence(), layout.height(id));
        }
        return new Placement(new Vector3f(feet.x, y, feet.z),
                yawDegrees(layout.facing(id)));
    }
}
