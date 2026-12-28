package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.mobs.sbe.AnimState;
import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerPoseInputs;
import com.stonebreak.rendering.lighting.DynamicLights;
import com.stonebreak.rendering.lighting.TorchLight;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Every player-shaped figure through the shared {@code SB_Player.sbe} model: the local player in third person,
 * remote players, illusion decoys and the UI preview. Each body is posed by its own animation graph instance
 * ({@link PlayerBodyAnimator}, #457) once per update; this class only draws that palette under the body's base
 * matrix - textured, or flat-coloured for an untextured asset - and its socket attachments. The shadow passes draw
 * the very same palette ({@link EntityShadowCasters}). Remote figures fall back to the cylinder until their
 * body has been posed once.
 */
final class PlayerFigureRenderer {
    /** A preview frame never advances the preview body by more than this (a hidden preview resumes calmly). */
    private static final float MAX_PREVIEW_STEP = 0.1f;

    private final SbeEntityRenderer sbeEntityRenderer;
    private final RemotePlayerRenderer remotePlayerRenderer;
    private final EntityAttachmentRenderer attachmentRenderer;
    private final GarmentRenderer garmentRenderer;

    // Stable-per-session random colour for the local player's untextured body model.
    private Vector4f localPlayerColor;

    /** The UI preview's own body (standing; lazily created, lives with the renderer). */
    private PlayerBodyAnimator previewBody;
    private final PlayerPoseInputs previewInputs = new PlayerPoseInputs().standing();
    private float previewTime = Float.NaN;

    PlayerFigureRenderer(SbeEntityRenderer sbeEntityRenderer,
                         RemotePlayerRenderer remotePlayerRenderer,
                         EntityAttachmentRenderer attachmentRenderer) {
        this.sbeEntityRenderer = sbeEntityRenderer;
        this.remotePlayerRenderer = remotePlayerRenderer;
        this.attachmentRenderer = attachmentRenderer;
        this.garmentRenderer = new GarmentRenderer(sbeEntityRenderer);
    }

    /** The garment draws every pass of a player body shares (shadow casters, wireframe). */
    GarmentRenderer garments() {
        return garmentRenderer;
    }

    /** The local player's body in third person (and the main menu's preview of the last world). */
    void renderLocalPlayer(com.stonebreak.player.Player player,
                           Matrix4f viewMatrix, Matrix4f projectionMatrix,
                           com.stonebreak.world.World world, Vector3dc cameraPos) {
        PosedPlayerBody body = PosedPlayerBody.of(player);
        if (body == null) return;
        lit(DynamicLights.isHoldingTorch(player), () -> draw(body, ensureLocalPlayerColor(), viewMatrix, projectionMatrix,
                world, cameraPos, player.mounts()));
    }

    /**
     * The local player's body seen in first person (#462): its first-person draw palette (arms only, through the
     * first-person lens and pull; the palette carries the placement) with the first-person projection, and the
     * garments it wears ({@code mounts}: sleeves, gloves, bracers) in that same palette. Its sockets' attachments are
     * not drawn (they sit on the hidden head).
     */
    void renderFirstPerson(com.stonebreak.player.animation.FirstPersonPose pose, BodyMounts mounts, boolean holdsTorch,
                           Matrix4f viewMatrix, com.stonebreak.world.World world, Vector3dc cameraPos) {
        com.stonebreak.player.animation.PlayerBodyAnimator body = pose.body();
        if (body == null) return;
        PosedPlayerBody.dress(body, mounts);
        PosedPlayerBody posed = new PosedPlayerBody(pose.set().asset(), pose.drawPalette(), IDENTITY,
                body.appearance(), mounts);
        lit(holdsTorch, () -> drawBody(posed, ensureLocalPlayerColor(), viewMatrix, pose.projection(), world, cameraPos));
    }

    private static final Matrix4f IDENTITY = new Matrix4f();

    /**
     * A {@link com.stonebreak.mobs.entities.RemotePlayer} or its {@code IllusionDecoy} subclass, posed by its own
     * body ({@link com.stonebreak.mobs.entities.RemotePlayer#bodyAnimator()}); the cylinder until that body exists.
     */
    void renderPlayerModel(com.stonebreak.mobs.entities.RemotePlayer rp, Vector4f untexturedTint,
                           Matrix4f viewMatrix, Matrix4f projectionMatrix,
                           com.stonebreak.world.World world, Vector3dc cameraPos) {
        PosedPlayerBody body = PosedPlayerBody.of(rp);
        if (body == null) {
            remotePlayerRenderer.render(rp, viewMatrix, projectionMatrix);
            return;
        }
        lit(DynamicLights.isHoldingTorch(rp), () -> draw(body, untexturedTint, viewMatrix, projectionMatrix, world, cameraPos,
                rp.lookMounts()));
    }

    /** Draws a body, by the light of the torch it holds if it does. */
    private void lit(boolean holdsTorch, Runnable draw) {
        if (holdsTorch) sbeEntityRenderer.withTorchFill(TorchLight.HOLDER_FILL, draw);
        else draw.run();
    }

    /**
     * The UI preview (character creation, inventory): a standing body with the head forward, advanced by the preview
     * clock {@code time} (seconds); {@code mounts} null skips socket attachments.
     */
    void renderPlayerPreview(float time, Vector3f position, float yawDegrees, Vector3f scale,
                             Matrix4f viewMatrix, Matrix4f projectionMatrix, BodyMounts mounts) {
        if (previewBody == null) previewBody = PlayerBodyAnimator.player();
        float dt = Float.isNaN(previewTime) ? 0f : Math.clamp(time - previewTime, 0f, MAX_PREVIEW_STEP);
        previewTime = time;
        if (dt > 0f || !previewBody.posed()) previewBody.update(dt, previewInputs, PlayerBodyAnimator.Events.NONE);
        PosedPlayerBody.dress(previewBody, mounts);
        draw(new PosedPlayerBody(previewBody.set().asset(), previewBody.palette(),
                        SbePoseSolver.baseMatrix(position, yawDegrees, scale), previewBody.appearance(), mounts),
                ensureLocalPlayerColor(),
                viewMatrix, projectionMatrix, null, null, mounts);
    }

    /**
     * The Focus battle's monk: a named clip at a caller time (its combat clips are not on the graph; the battle stage
     * is to be retired with the player rebuild, #457).
     */
    void renderStagedPose(String stateName, float animationTime, Vector3f position, float yawDegrees, Vector3f scale,
                          Matrix4f viewMatrix, Matrix4f projectionMatrix, BodyMounts mounts) {
        EntityAsset asset = SbeRenderSupport.playerAsset();
        if (asset == null) return;
        AnimState anim = AnimState.single(stateName, animationTime);
        Vector3d at = new Vector3d(position);
        // Posed once in model space, so the body and the garments its look wears draw the same palette.
        com.openmason.engine.entity.model.EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        if (geometry == null) return;
        SbePoseSolver.pose(geometry, asset, anim, IDENTITY, 0f, 0f, null, stagedPalette);
        if (stagedAppearance == null) stagedAppearance = new com.openmason.engine.rendering.model.draw.ModelAppearance();
        stagedAppearance.setHiddenGroups(mounts != null ? mounts.hiddenGroups() : java.util.Set.of());
        drawBody(new PosedPlayerBody(asset, stagedPalette, SbePoseSolver.baseMatrix(at, yawDegrees, scale),
                stagedAppearance, mounts), ensureLocalPlayerColor(), viewMatrix, projectionMatrix, null, null);
        if (mounts != null) {
            attachmentRenderer.render(mounts, asset, EntityAsset.DEFAULT_VARIANT, anim, at, yawDegrees, scale,
                    0f, 0f, viewMatrix, projectionMatrix, null, null);
        }
    }

    /** The battle stage's clip-posed palette and appearance (reused; GL thread only). */
    private final JointPalette stagedPalette = new JointPalette();
    private com.openmason.engine.rendering.model.draw.ModelAppearance stagedAppearance;

    /** The one way a posed player body is drawn: textured or tinted, its garments, then its sockets. */
    private void draw(PosedPlayerBody body, Vector4f tint,
                      Matrix4f viewMatrix, Matrix4f projectionMatrix,
                      com.stonebreak.world.World world, Vector3dc cameraPos, BodyMounts mounts) {
        drawBody(body, tint, viewMatrix, projectionMatrix, world, cameraPos);
        EntityAsset asset = body.asset();
        JointPalette posed = body.palette();
        Matrix4f base = body.base();
        if (mounts != null) {
            attachmentRenderer.renderPosed(mounts, asset, EntityAsset.DEFAULT_VARIANT, posed, base,
                    viewMatrix, projectionMatrix, world, cameraPos);
        }
    }

    /** The body (textured or tinted) and the garments it wears, in its palette. */
    private void drawBody(PosedPlayerBody body, Vector4f tint, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                          com.stonebreak.world.World world, Vector3dc cameraPos) {
        EntityAsset asset = body.asset();
        if (SbeRenderSupport.isTextured(asset)) {
            sbeEntityRenderer.renderPosed(asset, EntityAsset.DEFAULT_VARIANT, body.palette(), body.base(),
                    viewMatrix, projectionMatrix, world, cameraPos, body.appearance());
        } else {
            sbeEntityRenderer.renderColoredPosed(asset, EntityAsset.DEFAULT_VARIANT, body.palette(), body.base(),
                    viewMatrix, projectionMatrix, tint, body.appearance());
        }
        garmentRenderer.render(body, tint, viewMatrix, projectionMatrix, world, cameraPos);
    }

    /**
     * Stable-per-session colour for the local player's untextured body model. Decoys reuse this so an untextured decoy
     * matches its caster. Lazily initialised on first use.
     */
    Vector4f ensureLocalPlayerColor() {
        if (localPlayerColor == null) {
            localPlayerColor = new Vector4f(
                    RemotePlayerRenderer.colorFor(new java.util.Random().nextInt()), 1f);
        }
        return localPlayerColor;
    }

    /** Hot reload: forgets everything made from the player's and the garments' models. */
    void modelsReloaded() {
        garmentRenderer.modelsReloaded();
        cleanup();
    }

    void cleanup() {
        if (previewBody != null) {
            previewBody.close();
            previewBody = null;
        }
    }
}
