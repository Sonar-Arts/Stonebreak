package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.Scratch;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

/**
 * Perception turned around ({@code sbg_gaze_*}): not whether a mob sees the player, but whether the player could see
 * the mob — the question a stalker lives by. Pure geometry; whether a wall is in the way is the
 * caller's line-of-sight test, kept separate so this stays testable without a world.
 */
public final class PlayerGaze {

    /**
     * Half-angle of what a player takes in at all: a little wider than half the default field of
     * view, so a mob at the edge of the screen counts as in view.
     */
    public static final float VIEW_HALF_ANGLE_DEG = MindsAbi.SBG_GAZE_VIEW;

    /** Half-angle of what a player is looking <em>at</em>, as opposed to merely has on screen. */
    public static final float FOCUS_HALF_ANGLE_DEG = MindsAbi.SBG_GAZE_FOCUS;

    private PlayerGaze() {}

    /**
     * Whether {@code point} lies within {@code halfAngleDeg} of the direction a player at
     * {@code eye} is looking ({@code look}, unit length) and no further than {@code maxDistance}.
     */
    public static boolean inCone(Vector3dc eye, Vector3fc look, Vector3dc point,
                                 float halfAngleDeg, float maxDistance) {
        try (Scratch s = Scratch.open()) {
            return MindsAbi.sbg_gaze_within(s.point(eye), s.floats(look.x(), look.y(), look.z()), s.point(point), halfAngleDeg, maxDistance) != 0;
        }
    }

    /**
     * Horizontal angle, in degrees (0..180), between where the player looks and the direction from
     * them to {@code point}: 0 is dead ahead, 180 directly behind them.
     */
    public static float horizontalAngleTo(Vector3dc eye, Vector3fc look, Vector3dc point) {
        try (Scratch s = Scratch.open()) {
            return MindsAbi.sbg_gaze_angle(s.point(eye), s.floats(look.x(), look.y(), look.z()), s.point(point));
        }
    }
}
