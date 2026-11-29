package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import org.joml.Matrix4f;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/**
 * What a player-shaped body draws with in EVERY pass (#457): its graph palette (model space, posed once per update)
 * and its render-space base matrix. The figure ({@link PlayerFigureRenderer}), the sun/torch shadow casters
 * ({@link EntityShadowCasterRenderer}) and the debug wireframe all take it from here, so the shadow is the drawn
 * pose - head look and the attack layer included (the old shadow pass posed the base clip alone). Its
 * {@code appearance} (the graph's morph weights, the covered skin's hidden vertex groups, OpenMason #171/#172) rides
 * along the same way, and so do its {@code mounts}: the garments it wears ({@link GarmentRenderer}) are drawn with
 * its palette in every pass, and the skin they cover is hidden ({@link #of(PlayerBodyAnimator, Vector3dc, float,
 * Vector3f, BodyMounts)} keeps the appearance's hidden groups = the worn garments').
 */
record PosedPlayerBody(EntityAsset asset, JointPalette palette, Matrix4f base,
                       com.openmason.engine.rendering.model.draw.ModelAppearance appearance, BodyMounts mounts) {

    private static final Vector3f UNIT_SCALE = new Vector3f(1f, 1f, 1f);

    /** The local player's body, or null before its first tick. */
    static PosedPlayerBody of(Player player) {
        return player == null ? null
                : of(player.getBodyAnimator(), player.getPosition(), player.getBodyYaw(), UNIT_SCALE,
                        player.mounts());
    }

    /** A remote player's or decoy's body, or null until it has been posed. */
    static PosedPlayerBody of(RemotePlayer rp) {
        return rp == null ? null
                : of(rp.bodyAnimator(), rp.getPosition(), rp.getBodyYaw(), rp.getScale(), rp.lookMounts());
    }

    /**
     * {@code body} under {@code position}/{@code yawDegrees}/{@code scale}, wearing {@code mounts}' garments (null =
     * none): the body's appearance hides the skin they cover (the same set instance until they change, so this never
     * re-resolves the body's mask plan per frame).
     */
    static PosedPlayerBody of(PlayerBodyAnimator body, Vector3dc position, float yawDegrees, Vector3f scale,
                              BodyMounts mounts) {
        if (body == null || !body.posed()) return null;
        dress(body, mounts);
        return new PosedPlayerBody(body.set().asset(), body.palette(),
                SbePoseSolver.baseMatrix(position, yawDegrees, scale), body.appearance(), mounts);
    }

    /** Hides the skin {@code mounts}' garments cover on {@code body} (nothing hidden without mounts). */
    static void dress(PlayerBodyAnimator body, BodyMounts mounts) {
        body.setHiddenGroups(mounts != null ? mounts.hiddenGroups() : java.util.Set.of());
    }
}
