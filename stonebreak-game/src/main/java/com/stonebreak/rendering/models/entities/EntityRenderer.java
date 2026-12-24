package com.stonebreak.rendering.models.entities;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Specialized entity renderer managed by the main Renderer: a thin coordinator
 * that owns the per-kind sub-renderers and dispatches each entity to one of them.
 *
 * <p>All AI-driven mobs render through one generic {@link SbeMobRenderer} path
 * keyed off {@code EntityType.getSbeObjectId()} (ground-anchored via the model's
 * rest-pose feet); player-shaped figures (local third-person, remote players,
 * decoys, previews) go through {@link PlayerFigureRenderer}; fire bolts through
 * {@link FireBoltRenderer}; other effect entities through {@link GlowCubeRenderer};
 * arrows through {@link ArrowRenderer}, which queues the arrow item's sprite for the
 * drop pass; the bobber and anything else through {@link BobberRenderer} and
 * {@link FallbackCubeRenderer}, which draw via the shared {@link SimpleCubePipeline}.
 * The depth-only shadow pass is {@link EntityShadowCasterRenderer}.
 */
public class EntityRenderer {
    private boolean initialized = false;

    // Shared simple-cube shader + VAO for the non-SBE paths.
    private final SimpleCubePipeline simpleCubePipeline = new SimpleCubePipeline();

    // Entity-blind renderer for SBE-driven mobs.
    private final SbeEntityRenderer sbeEntityRenderer = new SbeEntityRenderer();

    // Renderer for multiplayer remote players (cylinder).
    private final RemotePlayerRenderer remotePlayerRenderer = new RemotePlayerRenderer();

    private final SocketItemQueue socketItems = new SocketItemQueue();
    private final EntityAttachmentRenderer attachmentRenderer = new EntityAttachmentRenderer(sbeEntityRenderer, socketItems);
    private final SbeMobRenderer mobRenderer = new SbeMobRenderer(sbeEntityRenderer, attachmentRenderer);
    private final PlayerFigureRenderer playerFigureRenderer =
            new PlayerFigureRenderer(sbeEntityRenderer, remotePlayerRenderer, attachmentRenderer);
    private final FallbackCubeRenderer fallbackCubeRenderer = new FallbackCubeRenderer(simpleCubePipeline);
    private final ArrowRenderer arrowRenderer = new ArrowRenderer(socketItems);
    private final MeatRackItemRenderer meatRackItemRenderer = new MeatRackItemRenderer(socketItems);
    private final CampfireFoodRenderer campfireFoodRenderer = new CampfireFoodRenderer(socketItems);
    private final GlowCubeRenderer glowCubeRenderer = new GlowCubeRenderer(simpleCubePipeline);
    private final FireBoltRenderer fireBoltRenderer = new FireBoltRenderer();
    private final BobberRenderer bobberRenderer = new BobberRenderer(sbeEntityRenderer, fallbackCubeRenderer);
    private final DinghyRenderer dinghyRenderer = new DinghyRenderer(sbeEntityRenderer, fallbackCubeRenderer);
    private final EntityShadowCasterRenderer shadowCasterRenderer =
            new EntityShadowCasterRenderer(sbeEntityRenderer, mobRenderer);

    /**
     * Held items the mob pass posed on sockets this frame, for the drop pass to draw
     * (see {@link SocketItemQueue}).
     */
    public SocketItemQueue socketItems() {
        return socketItems;
    }

    /** Queues the food hanging on nearby meat racks for the drop pass (see {@link MeatRackItemRenderer}). */
    public void queueMeatRackItems(com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        meatRackItemRenderer.queue(world, cameraPos);
    }

    /** Queues the food cooking on nearby campfires for the drop pass (see {@link CampfireFoodRenderer}). */
    public void queueCampfireFood(com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        campfireFoodRenderer.queue(world, cameraPos);
    }

    /**
     * Initialize the entity renderer. Called by the main Renderer.
     */
    public void initialize() {
        if (initialized) return;

        simpleCubePipeline.initialize();
        fallbackCubeRenderer.initialize();
        glowCubeRenderer.initialize();
        fireBoltRenderer.initialize();
        sbeEntityRenderer.initialize();
        remotePlayerRenderer.initialize();
        initialized = true;
    }

    /** Hot reload: drops every upload and pose made from a model; the next draw makes them again. GL thread. */
    public void modelsReloaded() {
        sbeEntityRenderer.forgetModels();
        playerFigureRenderer.modelsReloaded();
        shadowCasterRenderer.modelsReloaded();
        bobberRenderer.modelsReloaded();
    }

    /**
     * Wires the cascaded-shadow state so entities receive sun shadows.
     * Called by WorldRenderer once at construction.
     */
    public void setShadowMapRenderer(com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer renderer) {
        sbeEntityRenderer.setShadowMapRenderer(renderer);
    }

    /** Wires the Shade's ground fog. Called by WorldRenderer once at construction. */
    public void setGroundFog(com.stonebreak.rendering.gameWorld.fog.GroundFog fog) {
        sbeEntityRenderer.setGroundFog(fog);
        simpleCubePipeline.setGroundFog(fog);
    }

    /**
     * Render an entity. Called by the main Renderer.
     */
    public void renderEntity(Entity entity, Matrix4f viewMatrix, Matrix4f projectionMatrix) {
        renderEntity(entity, viewMatrix, projectionMatrix, null, null);
    }

    /**
     * Whether the camera may see the entity: false only for a mob whose whole model, in any pose, lies outside
     * {@code frustum} (render space). Everything else is drawn as ever.
     */
    public boolean mayBeSeen(Entity entity, org.joml.FrustumIntersection frustum) {
        if (!SbeMobRenderer.handles(entity)) return true;
        org.joml.Vector3d p = entity.getPosition();
        return frustum.testSphere(com.openmason.engine.rendering.RenderOrigin.relativeX(p.x),
                com.openmason.engine.rendering.RenderOrigin.relativeY(p.y),
                com.openmason.engine.rendering.RenderOrigin.relativeZ(p.z),
                SbeMobRenderer.boundingRadius((com.stonebreak.mobs.entities.LivingEntity) entity));
    }

    /**
     * Render an entity with underwater fog support.
     *
     * @param entity           The entity to render
     * @param viewMatrix       The view matrix
     * @param projectionMatrix The projection matrix
     * @param world            The world (for underwater detection), can be null
     * @param cameraPos        The camera position (for fog distance), can be null
     */
    public void renderEntity(Entity entity, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                            com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        if (!initialized || !entity.isAlive()) return;
        if (!isInRenderableChunk(entity, world)) return;

        EntityType entityType = entity.getType();

        if (entityType == EntityType.LIGHT_ORB) {
            return; // the Glint cantrip's orb is its FX (and its light) alone
        }

        if (entityType == EntityType.REMOTE_PLAYER
                && entity instanceof com.stonebreak.mobs.entities.RemotePlayer rp) {
            // Untextured fallback hue is stable per remote player (same scheme as the cylinder). The pose is the
            // body's own graph instance (#457); facing = PlayerBodyOrientation's model-space body yaw.
            playerFigureRenderer.renderPlayerModel(rp,
                    new Vector4f(RemotePlayerRenderer.colorFor(rp.getPlayerId()), 1f),
                    viewMatrix, projectionMatrix, world, cameraPos);
            return;
        }

        // Illusion decoys are visual copies of the caster: render them through the SAME player
        // model the local player uses, so any texture/model change to SB_Player.sbe propagates to
        // decoys automatically. The untextured fallback reuses the local player's colour so an
        // untextured decoy matches the caster instead of an obvious "illusion" hue.
        if (entityType == EntityType.ILLUSION_DECOY
                && entity instanceof com.stonebreak.mobs.entities.IllusionDecoy decoy) {
            playerFigureRenderer.renderPlayerModel(decoy, playerFigureRenderer.ensureLocalPlayerColor(),
                    viewMatrix, projectionMatrix, world, cameraPos);
            return;
        }

        // Every SBE-driven mob with an AI renders through this single path — the goose
        // included, now that its flight states live in the shared vocabulary. New mobs
        // need no renderer changes at all.
        if (SbeMobRenderer.handles(entity)) {
            mobRenderer.render((com.stonebreak.mobs.entities.LivingEntity) entity,
                    viewMatrix, projectionMatrix, world, cameraPos);
            return;
        }

        if (entity instanceof com.stonebreak.mobs.entities.FireBolt bolt) {
            fireBoltRenderer.render(bolt, viewMatrix, projectionMatrix);
            return;
        }

        if (GlowCubeRenderer.handles(entityType)) {
            glowCubeRenderer.render(entity, viewMatrix, projectionMatrix, cameraPos);
            return;
        }

        if (entity instanceof com.stonebreak.mobs.entities.Arrow arrow) {
            arrowRenderer.render(arrow);
            return;
        }

        if (entityType == EntityType.BOBBER) {
            bobberRenderer.render(entity, viewMatrix, projectionMatrix, world, cameraPos);
            return;
        }

        if (entity instanceof com.stonebreak.vehicles.Dinghy dinghy) {
            dinghyRenderer.render(dinghy, viewMatrix, projectionMatrix, world, cameraPos);
            return;
        }

        fallbackCubeRenderer.render(entity, viewMatrix, projectionMatrix, world, cameraPos);
    }

    /**
     * Renders the local player's full body model in third-person view.
     *
     * <p>The local {@link com.stonebreak.player.Player} is not an
     * {@link Entity} so it cannot go through {@link #renderEntity}; this
     * dedicated method drives the SBE pipeline directly with the player's
     * state and animation clock.
     */
    public void renderLocalPlayer(com.stonebreak.player.Player player,
                                  Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                  com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        if (!initialized) return;
        playerFigureRenderer.renderLocalPlayer(player, viewMatrix, projectionMatrix, world, cameraPos);
    }

    /** The local player's arms in first person (#462), from its first-person pose this frame. */
    public void renderFirstPersonBody(com.stonebreak.player.animation.FirstPersonPose pose, Matrix4f viewMatrix,
                                      com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        if (!initialized || pose == null || !pose.valid()) return;
        playerFigureRenderer.renderFirstPerson(pose,
                com.stonebreak.core.Game.getPlayer() != null ? com.stonebreak.core.Game.getPlayer().mounts() : null,
                viewMatrix, world, cameraPos);
    }

    /**
     * Renders a glossary/preview pose of an SBE-driven entity into whatever
     * viewport/scissor the caller has set up, using a caller-supplied camera.
     *
     * <p>Unlike {@link #renderEntity}, this needs no live {@link Entity}: the
     * caller picks the appearance variant and SBE animation state directly. The
     * asset is resolved from the type's object id, exactly as the live path does.
     * Intended for UI previews (Entity Glossary): no underwater fog, and lit by the
     * fixed UI preview rig rather than the world's time of day.
     *
     * @param type        glossary entity type (must be SBE-driven)
     * @param variant     appearance variant name (case-insensitive; unknown → default)
     * @param stateName   SBE animation-state name (unknown/null → rest pose)
     * @param animationTime elapsed clip time in seconds
     * @param position    model-space position to place the origin at
     * @param yawDegrees  Y-axis rotation in degrees
     * @param scale       world scale
     * @param viewMatrix  preview camera view matrix
     * @param projectionMatrix preview camera projection matrix
     */
    public void renderEntityPreview(EntityType type, String variant, String stateName,
                                    float animationTime, Vector3f position, float yawDegrees,
                                    Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix) {
        if (!initialized || type == null) return;
        withUiPreviewLighting(() -> mobRenderer.renderPreview(type, variant, stateName, animationTime,
                position, yawDegrees, scale, viewMatrix, projectionMatrix));
    }

    /**
     * Draws an item's model ({@link com.stonebreak.items.ItemModels}) at rest with an arbitrary
     * base transform, into whatever target/viewport is bound: an inventory icon cell (lit by the
     * UI preview rig) or the first-person hand (lit by the world).
     *
     * @return false when the model asset is not loaded (the caller falls back to the sprite)
     */
    public boolean renderItemModel(com.stonebreak.items.ItemModels.ItemModel model, Matrix4f base,
                                   Matrix4f viewMatrix, Matrix4f projectionMatrix, boolean uiLighting) {
        return drawStaticAsset(com.stonebreak.mobs.sbe.SbeEntityRegistry.get(model.sbeObjectId()), base,
                viewMatrix, projectionMatrix, null, uiLighting);
    }

    /**
     * Draws a sprite item's generated mesh ({@link com.stonebreak.rendering.player.items.ItemMeshes}, SBO 1.13)
     * lit like any entity: by the world (sun/moon key light, the sky-light probe at {@code base}'s translation,
     * torches, sun shadows) or, with {@code uiLighting}, by the UI preview rig. {@code base} is the render-space
     * model matrix the voxelized sprite would be drawn under (its frame times the sprite transform), so the mesh
     * lands exactly where the voxels did. Restores the GL program/texture/VAO it found; the caller re-binds its
     * own shader wrapper.
     *
     * @param cameraPos world camera position for underwater/weather fog, or null for none
     * @return false when nothing was drawn (no asset, renderer not initialized)
     */
    public boolean renderItemMesh(com.openmason.engine.entity.model.EntityAsset asset, Matrix4f base,
                                  Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                  org.joml.Vector3dc cameraPos, boolean uiLighting) {
        return drawStaticAsset(asset, base, viewMatrix, projectionMatrix, cameraPos, uiLighting);
    }

    /** One rest-pose, default-variant draw of {@code asset} under {@code base} (item models and item meshes). */
    private boolean drawStaticAsset(com.openmason.engine.entity.model.EntityAsset asset, Matrix4f base,
                                    Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                    org.joml.Vector3dc cameraPos, boolean uiLighting) {
        if (!initialized || asset == null) return false;
        Runnable draw = () -> sbeEntityRenderer.render(asset,
                com.openmason.engine.entity.model.EntityAsset.DEFAULT_VARIANT, null, base,
                viewMatrix, projectionMatrix, uiLighting ? null : com.stonebreak.core.Game.getWorld(),
                uiLighting ? null : cameraPos, 0f, 0f);
        if (uiLighting) {
            withUiPreviewLighting(draw);
        } else {
            draw.run();
        }
        return true;
    }

    /**
     * {@link #renderEntityPreview} keyed by SBE object id instead of {@link EntityType}, for
     * asset-only models that have no mob definition (the Focus battle's Ice Archon). The model
     * origin is placed at {@code position} exactly as authored: no ground anchoring, no fog.
     * Lit by the world (the battle stage is part of the world pass), not the UI preview rig.
     *
     * @param sbeObjectId registry object id, e.g. {@code stonebreak:ice_archon}; unknown ids draw nothing
     */
    public void renderSbePreview(String sbeObjectId, String variant, String stateName,
                                 float animationTime, Vector3f position, float yawDegrees,
                                 Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix) {
        if (!initialized || sbeObjectId == null) return;
        mobRenderer.renderPreviewByObjectId(sbeObjectId, variant, stateName, animationTime,
                position, yawDegrees, scale, viewMatrix, projectionMatrix);
    }

    /**
     * Draws the player model as a UI preview (character creation, inventory) into whatever viewport/scissor the
     * caller has set up, with a caller-supplied camera: a standing body animated by the player graph (#457), head
     * forward, no fog, under the fixed UI preview lighting rig. {@code time} is the preview clock (seconds) that
     * advances it. {@code mounts} adds socket-mounted accessories (the character creation Looks tab passes the
     * look being edited); null skips them.
     */
    public void renderPlayerPreview(float time, Vector3f position, float yawDegrees, Vector3f scale,
                                    Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                    com.stonebreak.mobs.sbe.BodyMounts mounts) {
        if (!initialized) return;
        withUiPreviewLighting(() -> playerFigureRenderer.renderPlayerPreview(time, position, yawDegrees, scale,
                viewMatrix, projectionMatrix, mounts));
    }

    /**
     * The Focus battle's monk, staged <em>inside</em> the world pass and lit by it: a named clip at a caller time
     * (its combat clips are not on the player graph; the battle stage goes with the player rebuild).
     */
    public void renderStagedPlayer(String stateName, float animationTime,
                                   Vector3f position, float yawDegrees, Vector3f scale,
                                   Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                   com.stonebreak.mobs.sbe.BodyMounts mounts) {
        if (!initialized) return;
        playerFigureRenderer.renderStagedPose(stateName, animationTime, position, yawDegrees, scale,
                viewMatrix, projectionMatrix, mounts);
    }

    /**
     * Runs a UI preview draw under the fixed preview lighting rig, so a model
     * shown over the UI never picks up the world's day/night, torches or shadows
     * (issue #303). Restores the previous mode even if the draw throws.
     */
    private void withUiPreviewLighting(Runnable draw) {
        boolean previous = sbeEntityRenderer.setUiPreviewLighting(true);
        try {
            draw.run();
        } finally {
            sbeEntityRenderer.setUiPreviewLighting(previous);
        }
    }

    /**
     * Depth-only shadow-caster pass: draws every shadow-casting entity through
     * the SBE flat-colored path into the currently bound shadow framebuffer.
     * The shadow FBO has no color attachment, so only depth lands — the flat
     * color is discarded. Called once per cascade by ShadowMapRenderer, with
     * the cascade's light matrices standing in for view/projection.
     */
    public void renderShadowCasters(com.stonebreak.player.Player player,
                                    Matrix4f lightView, Matrix4f lightProj,
                                    Vector3f cascadeCenter, float cascadeRadius) {
        renderShadowCasters(player, null, lightView, lightProj, new org.joml.Vector3d(cascadeCenter), cascadeRadius, null);
    }

    /**
     * As {@link #renderShadowCasters(com.stonebreak.player.Player, Matrix4f, Matrix4f, Vector3f, float)},
     * leaving out {@code excluded} — the figure carrying the light being rendered, whose body
     * sits on top of its own torch.
     */
    public void renderShadowCasters(com.stonebreak.player.Player player, Entity excluded,
                                    Matrix4f lightView, Matrix4f lightProj,
                                    org.joml.Vector3dc cascadeCenter, float cascadeRadius) {
        renderShadowCasters(player, excluded, lightView, lightProj, cascadeCenter, cascadeRadius, null);
    }

    /** ... and {@code beforeFirst} runs once before the first caster is drawn, not at all when none is. */
    public void renderShadowCasters(com.stonebreak.player.Player player, Entity excluded,
                                    Matrix4f lightView, Matrix4f lightProj,
                                    org.joml.Vector3dc cascadeCenter, float cascadeRadius, Runnable beforeFirst) {
        if (!initialized) return;
        shadowCasterRenderer.render(player, excluded, lightView, lightProj, cascadeCenter, cascadeRadius, beforeFirst);
    }

    /** Collect casters once before rendering any of the frame's sun/torch shadow views. */
    public void prepareShadowCasters(com.stonebreak.world.World world) {
        if (initialized) shadowCasterRenderer.prepare(world);
    }

    /**
     * Network-shadow entities (remote players, replicated mobs/drops) are intentionally
     * NOT removed when their chunk unloads client-side (the server owns their lifecycle —
     * see EntityManager.removeEntitiesInChunk), so they must be hidden at render time when
     * standing in a chunk this client hasn't streamed/meshed yet. Otherwise they draw
     * floating in the void. Locally-owned entities (bobber, decoy) always render.
     */
    public static boolean isInRenderableChunk(Entity entity, com.stonebreak.world.World world) {
        if (world == null || !entity.isNetworkShadow()) {
            return true;
        }
        org.joml.Vector3d p = entity.getPosition();
        // "Renderable" = the shadow stands on known ground (its cell and the one below are known).
        return world.isAreaReadyAt((long) Math.floor(p.x), (long) Math.floor(p.y), (long) Math.floor(p.z));
    }

    /**
     * Draws a debug wireframe overlay of an entity's actual model.
     *
     * <p>Unlike a bounding box, this re-draws the model's own mesh through the
     * same animated transform pipeline used by {@link #renderEntity}, so the
     * overlay always tracks the rendered entity exactly. Supported for SBE-driven
     * mobs and player-shaped bodies (remote players, decoys); other entity types are ignored.
     *
     * @param color RGBA line colour for the wireframe
     */
    public void renderEntityWireframe(Entity entity, Matrix4f viewMatrix,
                                      Matrix4f projectionMatrix, Vector4f color) {
        if (!initialized || !entity.isAlive()) return;

        // Same generic SBE-mob bindings (state, clip time, ground anchoring) as
        // renderEntity, so the wireframe tracks the rendered model exactly.
        if (SbeMobRenderer.handles(entity)) {
            mobRenderer.renderWireframe((com.stonebreak.mobs.entities.LivingEntity) entity,
                    viewMatrix, projectionMatrix, color);
            return;
        }
        // Player-shaped bodies: the very palette the figure and its shadow draw (#457).
        if (entity instanceof com.stonebreak.mobs.entities.RemotePlayer rp) {
            PosedPlayerBody body = PosedPlayerBody.of(rp);
            if (body != null) {
                sbeEntityRenderer.renderWireframePosed(body.asset(),
                        com.openmason.engine.entity.model.EntityAsset.DEFAULT_VARIANT, body.palette(), body.base(),
                        viewMatrix, projectionMatrix, color, body.appearance());
                playerFigureRenderer.garments().renderWireframe(body, viewMatrix, projectionMatrix, color);
            }
        }
    }

    /**
     * Cleanup method called by the main Renderer.
     */
    public void cleanup() {
        if (!initialized) return;

        simpleCubePipeline.cleanup();
        fallbackCubeRenderer.cleanup();
        glowCubeRenderer.cleanup();
        fireBoltRenderer.cleanup();

        playerFigureRenderer.cleanup();
        sbeEntityRenderer.cleanup();
        remotePlayerRenderer.cleanup();
        initialized = false;
    }
}
