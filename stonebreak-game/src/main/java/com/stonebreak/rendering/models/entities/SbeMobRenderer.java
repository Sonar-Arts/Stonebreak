package com.stonebreak.rendering.models.entities;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * The single generic path for every AI-driven SBE mob (cow, goose, ...): asset
 * from the registry by the type's object id, clip name from
 * {@link com.stonebreak.mobs.sbe.MobStateMapping}, clip time from
 * {@code MobAI.clipTime}, and ground anchoring so the feet rest on the collision
 * ground. A mob posed ahead of the draw ({@code LivingEntity.posedBody()}: a graph, #460, or fading clips) draws that
 * palette instead, in every pass. Provides the lit colour draw (plus socket attachments), the
 * flat-colour depth-only draw, the debug wireframe, and the glossary preview.
 * New mobs need no renderer changes at all.
 */
final class SbeMobRenderer {
    private final SbeEntityRenderer sbeEntityRenderer;
    private final EntityAttachmentRenderer attachmentRenderer;

    SbeMobRenderer(SbeEntityRenderer sbeEntityRenderer, EntityAttachmentRenderer attachmentRenderer) {
        this.sbeEntityRenderer = sbeEntityRenderer;
        this.attachmentRenderer = attachmentRenderer;
    }

    /** Whether the entity is an SBE-driven mob with an AI (the only inputs this path needs). */
    static boolean handles(Entity entity) {
        return entity.getType().getSbeObjectId() != null
                && entity instanceof LivingEntity mob
                && mob.getAI() != null;
    }

    private static com.openmason.engine.entity.model.EntityAsset assetFor(EntityType type) {
        return com.stonebreak.mobs.sbe.SbeEntityRegistry.get(type.getSbeObjectId());
    }

    /** How far each model reaches from its origin at rest, by asset (cached singletons). */
    private static final java.util.Map<com.openmason.engine.entity.model.EntityAsset, Float> REACH =
            new java.util.IdentityHashMap<>();

    /**
     * A radius round the mob's position that holds it in any pose, with what it carries: twice the reach of its
     * largest variant at rest, and two blocks for a held weapon. GL thread.
     */
    static float boundingRadius(LivingEntity mob) {
        com.openmason.engine.entity.model.EntityAsset asset = assetFor(mob.getType());
        if (asset == null) return Float.MAX_VALUE;
        float reach = REACH.computeIfAbsent(asset, a -> {
            float longest = 0f;
            for (com.openmason.engine.entity.model.EntityGeometry g : a.variants().values()) {
                float[] v = g.vertices();
                for (int i = 0; i + 2 < v.length; i += 3) {
                    longest = Math.max(longest, v[i] * v[i] + v[i + 1] * v[i + 1] + v[i + 2] * v[i + 2]);
                }
            }
            return (float) Math.sqrt(longest);
        });
        Vector3f scale = mob.getScale();
        return 2f * reach * Math.max(scale.x, Math.max(scale.y, scale.z)) + 2f;
    }

    private static String stateName(EntityType type, LivingEntity mob) {
        return com.stonebreak.mobs.sbe.MobStateMapping.sbeState(type, mob.getAI().getCurrentState());
    }

    private static float clipTime(LivingEntity mob) {
        return mob.getAI().clipTime();
    }

    /**
     * The render-space base matrix of a mob posed ahead of the draw ({@link LivingEntity#posedBody}: an animation
     * graph, #460, or clips that fade into each other), or null for one drawn from its named clip. Every pass below
     * draws the one pose.
     */
    private static Matrix4f posedBase(LivingEntity mob, com.openmason.engine.entity.model.EntityAsset asset) {
        if (mob.posedBody() == null) return null;
        return SbePoseSolver.baseMatrix(SbeRenderSupport.groundAnchoredPosition(mob, asset), mob.getRotation().y,
                mob.getScale());
    }

    /** Lit, textured draw of the mob followed by its socket attachments. */
    void render(LivingEntity mob, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        EntityType entityType = mob.getType();
        com.openmason.engine.entity.model.EntityAsset asset = assetFor(entityType);
        Matrix4f base = posedBase(mob, asset);
        if (base != null) {
            com.openmason.engine.rig.JointPalette posed = mob.posedBody();
            sbeEntityRenderer.setLook(lookOf(mob, cameraPos));
            sbeEntityRenderer.renderPosed(asset, mob.getTextureVariant(), posed, base, viewMatrix, projectionMatrix,
                    world, cameraPos, mob.bodyAppearance());
            sbeEntityRenderer.setLook(SbeEntityRenderer.Look.NONE);
            attachmentRenderer.renderPosed(mob.mountsIfAny(), asset, mob.getTextureVariant(), posed, base,
                    viewMatrix, projectionMatrix, world, cameraPos);
            return;
        }
        String stateName = stateName(entityType, mob);
        float clipTime = clipTime(mob);
        org.joml.Vector3d anchoredPos = SbeRenderSupport.groundAnchoredPosition(mob, asset);
        sbeEntityRenderer.setLook(lookOf(mob, cameraPos));
        sbeEntityRenderer.render(
                asset,
                mob.getTextureVariant(),
                stateName,
                clipTime,
                anchoredPos,
                mob.getRotation().y,
                mob.getScale(),
                viewMatrix, projectionMatrix, world, cameraPos);
        sbeEntityRenderer.setLook(SbeEntityRenderer.Look.NONE);
        attachmentRenderer.render(mob.mountsIfAny(), asset, mob.getTextureVariant(),
                com.stonebreak.mobs.sbe.AnimState.single(stateName, clipTime),
                anchoredPos, mob.getRotation().y, mob.getScale(), 0f, 0f,
                viewMatrix, projectionMatrix, world, cameraPos);
    }

    /** Veiled body opacity, and the eyes' through the veil (unless dimmed, when they match the body). */
    static final float VEILED_BODY_ALPHA = 0.05f;
    static final float VEILED_EYE_ALPHA = 0.4f;
    /** A veiled Vestige starts to shimmer inside this many blocks of the camera, fully by the near one. */
    static final float SHIMMER_FAR = 4f;
    static final float SHIMMER_NEAR = 1.5f;

    /**
     * How a mob is drawn beyond its clip: a Vestige's eyes glow, and veiled it is nearly invisible, a
     * shimmer up close. Every other mob draws as authored.
     */
    static SbeEntityRenderer.Look lookOf(LivingEntity mob, org.joml.Vector3dc cameraPos) {
        if (!(mob instanceof com.stonebreak.mobs.vestige.Vestige vestige)) {
            return SbeEntityRenderer.Look.NONE;
        }
        if (!vestige.isVeiled()) {
            return new SbeEntityRenderer.Look(1f, 0f, com.stonebreak.mobs.vestige.Vestige.EYE_PARTS, 1f);
        }
        float distance = cameraPos != null ? (float) cameraPos.distance(vestige.getPosition()) : Float.MAX_VALUE;
        float shimmer = Math.clamp((SHIMMER_FAR - distance) / (SHIMMER_FAR - SHIMMER_NEAR), 0f, 1f);
        // Eyes dimmed, they fade with the body: nothing left to track.
        return new SbeEntityRenderer.Look(VEILED_BODY_ALPHA, shimmer, com.stonebreak.mobs.vestige.Vestige.EYE_PARTS,
                vestige.eyesDark() ? VEILED_BODY_ALPHA : VEILED_EYE_ALPHA);
    }

    /** Whether the mob casts no shadow right now (a veiled Vestige). */
    static boolean castsNoShadow(LivingEntity mob) {
        return mob instanceof com.stonebreak.mobs.vestige.Vestige vestige && vestige.isVeiled();
    }

    /** Flat-colored draw with the same bindings as {@link #render} (shadow-caster pass). */
    void renderColored(LivingEntity mob, Matrix4f viewMatrix, Matrix4f projectionMatrix, Vector4f color) {
        EntityType type = mob.getType();
        com.openmason.engine.entity.model.EntityAsset asset = assetFor(type);
        Matrix4f base = posedBase(mob, asset);
        if (base != null) {
            sbeEntityRenderer.renderColoredPosed(asset, mob.getTextureVariant(), mob.posedBody(), base,
                    viewMatrix, projectionMatrix, color, mob.bodyAppearance());
            return;
        }
        sbeEntityRenderer.renderColored(
                asset,
                mob.getTextureVariant(),
                stateName(type, mob),
                clipTime(mob),
                SbeRenderSupport.groundAnchoredPosition(mob, asset), mob.getRotation().y, mob.getScale(),
                viewMatrix, projectionMatrix, color);
    }

    /** Debug wireframe with the same bindings as {@link #render}, so it tracks the model exactly. */
    void renderWireframe(LivingEntity mob, Matrix4f viewMatrix, Matrix4f projectionMatrix, Vector4f color) {
        EntityType entityType = mob.getType();
        com.openmason.engine.entity.model.EntityAsset asset = assetFor(entityType);
        Matrix4f base = posedBase(mob, asset);
        if (base != null) {
            sbeEntityRenderer.renderWireframePosed(asset, mob.getTextureVariant(), mob.posedBody(), base,
                    viewMatrix, projectionMatrix, color, mob.bodyAppearance());
            return;
        }
        sbeEntityRenderer.renderWireframe(
                asset,
                mob.getTextureVariant(),
                stateName(entityType, mob),
                clipTime(mob),
                SbeRenderSupport.groundAnchoredPosition(mob, asset),
                mob.getRotation().y,
                mob.getScale(),
                viewMatrix, projectionMatrix, color);
    }

    /** Glossary/preview pose: caller-chosen variant and state, no live entity, no fog. */
    void renderPreview(EntityType type, String variant, String stateName,
                       float animationTime, Vector3f position, float yawDegrees,
                       Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix) {
        com.openmason.engine.entity.model.EntityAsset asset = assetFor(type);
        if (asset == null) return;
        sbeEntityRenderer.render(asset, variant, stateName, animationTime,
                position, yawDegrees, scale, viewMatrix, projectionMatrix, null, null);
    }

    /** Tint for an untextured asset drawn through {@link #renderPreviewByObjectId}. */
    private static final Vector4f UNTEXTURED_PREVIEW_TINT = new Vector4f(0.62f, 0.80f, 0.95f, 1f);

    /**
     * {@link #renderPreview} for an asset that has no {@link EntityType}: the same registry lookup
     * the live path does through {@code type.getSbeObjectId()}, keyed by the object id directly.
     * Lets asset-only models (the Focus battle's Ice Archon) be staged without a mob definition.
     * Untextured assets take the flat-coloured path, which the textured path would draw as nothing.
     */
    void renderPreviewByObjectId(String sbeObjectId, String variant, String stateName,
                                 float animationTime, Vector3f position, float yawDegrees,
                                 Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix) {
        com.openmason.engine.entity.model.EntityAsset asset =
                com.stonebreak.mobs.sbe.SbeEntityRegistry.get(sbeObjectId);
        if (asset == null) return;
        if (SbeRenderSupport.isTextured(asset)) {
            sbeEntityRenderer.render(asset, variant, stateName, animationTime,
                    position, yawDegrees, scale, viewMatrix, projectionMatrix, null, null);
        } else {
            sbeEntityRenderer.renderColored(asset, variant, stateName, animationTime,
                    position, yawDegrees, scale, viewMatrix, projectionMatrix, UNTEXTURED_PREVIEW_TINT);
        }
    }
}
