package com.stonebreak.rendering;

import com.openmason.engine.rendering.frame.FrameGraph;
import com.openmason.engine.rendering.gl.OpenGLErrorHandler;
import com.openmason.engine.rendering.gl.RenderingConfigurationManager;
import com.openmason.engine.rendering.postfx.PostFxFrameParams;
import com.openmason.engine.rendering.postfx.PostProcessingPipeline;
import com.openmason.engine.rendering.postfx.effects.GodRaysEffect;
import com.stonebreak.rendering.core.ResourceManager;
import com.stonebreak.rendering.models.blocks.BlockRenderer;
import com.stonebreak.rendering.models.entities.EntityRenderer;
import com.stonebreak.rendering.models.entities.DropRenderer;
import com.openmason.engine.rendering.blockdisplay.BlockDisplayMeshes;
import com.stonebreak.rendering.gameWorld.WorldRenderer;
import com.stonebreak.rendering.UI.rendering.DebugRenderer;
import com.stonebreak.rendering.UI.UIRenderer;
import com.stonebreak.rendering.UI.backend.skija.SkijaUIBackend;
import com.stonebreak.rendering.UI.components.OverlayRenderer;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import com.stonebreak.rendering.sbo.SBOBlockRegistry;
import com.stonebreak.rendering.sbo.SBOHandMeshRegistry;
import com.openmason.engine.voxel.mms.mmsIntegration.MmsFaceCullingService;
import com.openmason.engine.voxel.stamp.render.StampRendererAPI;
import com.openmason.engine.voxel.stamp.render.StampEmitter;
import com.stonebreak.format.sbo.SBOParseResult;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.ui.chat.ChatSystem;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import com.stonebreak.core.Game;
import com.stonebreak.player.Player;
import com.stonebreak.ui.*;
import com.stonebreak.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Handles rendering of the world and UI elements.
 */
public class Renderer {

    private static final Logger logger = LoggerFactory.getLogger(Renderer.class);

    // Core managers
    private final ResourceManager resourceManager;
    private final RenderingConfigurationManager configManager;
    // Standalone block meshes for the held item, drops and inventory icons
    private final BlockDisplayMeshes displayMeshes;
    
    // SBO renderer API (deferred emitter setup until MmsAPI is initialized)
    private StampRendererAPI sboRendererAPI;

    /** The baked SBO block stamps, or null if SBO initialization failed. */
    public com.openmason.engine.voxel.stamp.render.StampCache getSboStampCache() {
        return sboRendererAPI != null ? sboRendererAPI.getStampCache() : null;
    }
    /** The block SBOs the game runs with. */
    private final SBOBlockRegistry sboBlocks = new SBOBlockRegistry();
    private StampEmitter pendingSBOEmitter;
    private MmsFaceCullingService sboCullingService;

    // SBO bridge for debug/query access
    private SBOBlockBridge sboBlockBridge;

    // SBO-driven block texture array (replaces the texture atlas for block rendering)
    private BlockTextureArray blockTextureArray;

    // SBO-derived hand-rendering meshes (ensures in-hand geometry matches in-world)
    private SBOHandMeshRegistry sboHandMeshRegistry;

    // Specialized renderers
    private final BlockRenderer blockRenderer;
    private final UIRenderer uiRenderer;
    private final SkijaUIBackend skijaBackend;
    private final DebugRenderer debugRenderer;
    private final EntityRenderer entityRenderer;
    private final WorldRenderer worldRenderer;
    private final OverlayRenderer overlayRenderer;
    private final DropRenderer dropRenderer;
    private final com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer animatedBlockRenderer;

    // Post-processing (scene FBO + screen-space effects, e.g. god rays)
    private final PostProcessingPipeline postPipeline;
    /** The engine's post-stack defaults (every effect off); {@link com.stonebreak.rendering.pipeline.PostLook} builds on them. */
    private final com.openmason.engine.rendering.postfx.PostFxSettings postDefaults;
    /** The switches the post stack was last given (bit 0 bloom, 1 AO, 2 AA); -1 = never. */
    private String postSwitches = "";
    /** This frame's TAA jitter (NDC), (0, 0) unless TAA is on. */
    private final float[] taaJitter = new float[2];
    /** The world the TAA history belongs to: a new world drops it. */
    private World lastTemporalWorld;


    /**
     * Creates and initializes the renderer.
     */
    public Renderer(int width, int height) {
        // Initialize core managers
        resourceManager = new ResourceManager();
        resourceManager.initialize(16); // 16x16 texture atlas
        resourceManager.initializeShaderProgram();

        // Initialize SBO block system — scan, parse, build the block texture array
        initializeSBOBlocks();

        configManager = new RenderingConfigurationManager(width, height);

        postPipeline = new PostProcessingPipeline(width, height);
        postPipeline.addEffect(new GodRaysEffect());
        postDefaults = postPipeline.settings();

        displayMeshes = new BlockDisplayMeshes();
        blockRenderer = new BlockRenderer();

        // Build the SBO display meshes. Runs after the SBO bridge and the block
        // texture array (initializeSBOBlocks above) are populated.
        if (sboBlockBridge != null && sboBlockBridge.size() > 0) {
            sboHandMeshRegistry = new SBOHandMeshRegistry(displayMeshes, blockTextureArray);
            int built = sboHandMeshRegistry.buildMeshes(sboBlockBridge, getSboStampCache());
            logger.debug("[Renderer] SBO hand-mesh registry: built {} flower meshes", built);
        }

        uiRenderer = new UIRenderer();
        uiRenderer.initializeBlockIconRenderer(displayMeshes, blockTextureArray, sboHandMeshRegistry, configManager.getWindowHeight());

        com.openmason.engine.ui.masonry.MasonryEnvironment.installClipboard(
                new com.openmason.engine.platform.window.Clipboard(com.stonebreak.core.Main::getWindowHandle));
        skijaBackend = new SkijaUIBackend();
        try {
            skijaBackend.initialize(configManager.getWindowWidth(), configManager.getWindowHeight());
            logger.debug("[Renderer] Skija UI backend initialized ({}x{})",
                    configManager.getWindowWidth(), configManager.getWindowHeight());
        } catch (Throwable t) {
            // Skija is optional — NanoVG handles fallback UI rendering. Log and continue
            // rather than crashing the game over a non-fatal UI backend failure.
            logger.error("[Renderer] Skija backend init failed", t);
        }

        debugRenderer = new DebugRenderer(resourceManager.getShaderProgram(), configManager.getProjectionMatrix());
        
        entityRenderer = new EntityRenderer();
        entityRenderer.initialize();

        dropRenderer = new DropRenderer(displayMeshes, blockTextureArray, sboHandMeshRegistry, resourceManager.getShaderProgram());

        // Animated SBO blocks (doors) — excluded from chunk meshing in
        // initializeSBOBlocks and drawn per-frame instead.
        animatedBlockRenderer = new com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer();
        animatedBlockRenderer.initialize(sboBlockBridge);

        worldRenderer = new WorldRenderer(resourceManager.getShaderProgram(),
                                         blockTextureArray,
                                         configManager.getProjectionMatrix(),
                                         blockRenderer, entityRenderer, dropRenderer,
                                         animatedBlockRenderer);
        worldRenderer.setPostPipeline(postPipeline);
        // The post stack ends the world frame: it reads the scene target itself, not the graph's copies.
        worldRenderer.passes().add("post", FrameGraph.NONE, FrameGraph.COLOR, pass -> finishFrame());
        
        overlayRenderer = new OverlayRenderer();
    }
    
    /**
     * Initializes the SBO block system.
     * Scans for .sbo files, parses them, and builds the block texture array.
     */
    private void initializeSBOBlocks() {
        try {
            SBOBlockRegistry registry = sboBlocks;
            int loaded = registry.scanAndLoad();

            if (loaded > 0) {
                int registered = com.stonebreak.blocks.registry.BlockRegistry.getInstance().loadFrom(registry);
                logger.debug("[Renderer] BlockRegistry: {} blocks auto-populated from SBOs", registered);

                int items = com.stonebreak.items.registry.ItemRegistry.getInstance().scanAndLoad();
                com.stonebreak.rendering.player.items.ItemMeshes.invalidate(); // built from the registry's bytes
                logger.debug("[Renderer] ItemRegistry: {} items auto-populated from SBOs", items);

                SBOBlockBridge bridge = new SBOBlockBridge();
                bridge.initialize(registry);
                this.sboBlockBridge = bridge;

                // Build the SBO-driven block texture array.
                this.blockTextureArray = new BlockTextureArray(bridge);
                logger.debug("[Renderer] BlockTextureArray: {} layers built", blockTextureArray.getLayerCount());

                buildBlockStamps(bridge);
            }
        } catch (Exception e) {
            logger.error("[Renderer] SBO initialization failed (non-fatal)", e);
        }
    }

    /**
     * Bakes every chunk-meshed block's SBO model into stamps and prepares the emitter that draws them
     * ({@link #applySBODispatcher} hands it to the worlds).
     */
    private void buildBlockStamps(SBOBlockBridge bridge) {
        // Build SBO block map for the renderer API
        java.util.Map<com.stonebreak.blocks.BlockType, SBOParseResult> sboBlockMap = new java.util.LinkedHashMap<>();
        for (com.stonebreak.blocks.BlockType blockType : com.stonebreak.blocks.BlockType.values()) {
            if (bridge.isSBOBlock(blockType)) {
                // Blocks with animation clips are never baked into the
                // chunk mesh — no stamp means the mesher skips them and
                // AnimatedBlockRenderer draws them per-frame instead.
                if (com.stonebreak.blocks.anim.AnimatedBlockRegistry.isAnimatedType(blockType)) {
                    continue;
                }
                sboBlockMap.put(blockType, bridge.getSBODefinition(blockType));
            }
        }

        if (!sboBlockMap.isEmpty()) {
            // Initialize the SBO Renderer API — processes all SBO meshes into stamps
            var arrayAdapter = new com.stonebreak.world.chunk.api.voxel.TextureArrayAdapter(blockTextureArray);
            sboRendererAPI = new StampRendererAPI();
            int processed = sboRendererAPI.initialize(
                    com.stonebreak.rendering.sbo.SboBlockModels.of(sboBlockMap), arrayAdapter, arrayAdapter);

            if (processed > 0) {
                // Stairs and spiked walls are orientable: bake one stamp per
                // facing under that facing's state string, so the mesher's
                // existing "block state selects a mesh variant" path draws
                // them turned with no per-instance work.
                com.stonebreak.rendering.sbo.StampVariants.registerAll(
                        sboRendererAPI.getStampCache(), sboBlockMap.keySet());

                // Create deferred emitter with face culling (world set later in applySBODispatcher)
                sboCullingService = new MmsFaceCullingService();

                // Shape-aware occlusion, read straight off the baked
                // stamps: a block only hides a neighbour's face when
                // its model actually fills that boundary plane. Keeps
                // the open side of a stair from cutting a hole in the
                // block behind it.
                com.openmason.engine.voxel.stamp.render.StampCache stamps =
                        sboRendererAPI.getStampCache();
                sboCullingService.setFaceOcclusionPolicy(stamps::occludesFace);

                // Translucency policy: the block's SBO-resolved render
                // layer (BlockRenderTraits) — no code-side list of
                // translucent block types.
                java.util.function.Predicate<com.openmason.engine.voxel.IBlockType> translucencyPolicy = block ->
                        block instanceof com.stonebreak.blocks.BlockType bt && bt.isTranslucent();

                sboCullingService.setTranslucencyPolicy(translucencyPolicy);

                // Cross-plane blocks (flowers) must bypass neighbor
                // face culling — their "faces" are packed planes,
                // so culling can drop visible geometry (most
                // notably when two flowers of the same type are
                // adjacent).
                sboCullingService.setCrossBlockPolicy(block ->
                        block instanceof com.stonebreak.blocks.BlockType bt && bt.isFlower());

                // Snow layers are partial-height: adjacent snow blocks
                // can have different layer counts, leaving the taller
                // block's side face partially exposed above the shorter
                // neighbor. Skip same-type side-face culling for these.
                sboCullingService.setPartialHeightPolicy(block ->
                        block instanceof com.stonebreak.blocks.BlockType bt
                                && bt == com.stonebreak.blocks.BlockType.SNOW);

                MmsFaceCullingService cullingForNeighborLookup = sboCullingService;

                // A stalagmite's anchor draws the whole spire, and everything
                // above its own cell (below, when hanging) is emitted through
                // its top (bottom) face. The cell there is the stalagmite's own
                // part cell — opaque and the same type — so the opaque-vs-opaque
                // rule would drop that whole bucket and leave a size 2-3 spire as
                // a flat-topped stub. Neither side fills the shared plane, so
                // never cull a stalagmite face against another stalagmite.
                com.openmason.engine.voxel.stamp.render.StampCullingPolicy stampCulling =
                        (block, lx, ly, lz, face, chunkData) -> {
                            if (block == com.stonebreak.blocks.BlockType.LIMESTONE_STALAGMITE
                                    && (face == com.openmason.engine.voxel.stamp.render.StampFaceConventions.MMS_TOP
                                        || face == com.openmason.engine.voxel.stamp.render.StampFaceConventions.MMS_BOTTOM)) {
                                int ny = face == com.openmason.engine.voxel.stamp.render.StampFaceConventions.MMS_TOP
                                        ? ly + 1 : ly - 1;
                                if (cullingForNeighborLookup.getAdjacentBlock(lx, ny, lz, chunkData)
                                        == com.stonebreak.blocks.BlockType.LIMESTONE_STALAGMITE) {
                                    return true;
                                }
                            }
                            return cullingForNeighborLookup.shouldRenderFace(block, lx, ly, lz, face, chunkData);
                        };
                pendingSBOEmitter = sboRendererAPI.createEmitter(stampCulling, translucencyPolicy);

                // Per-face cull policy: cull a translucent block's
                // (ice, glass) top face when a snow layer sits directly
                // on it. Snow's bottom face is coplanar with that top
                // face — rendering both produces z-fighting at the
                // shared plane, and the translucent pass cannot depth-
                // resolve it.
                //
                // Cactus stacks: cull the lower cactus's top face when a
                // cactus sits directly above, so stacked formations don't
                // emit geometry that can never be seen. Authoritative
                // regardless of the asset's authored geometry.
                pendingSBOEmitter.setInstanceFaceCullPolicy((block, lx, ly, lz, face, chunkData) -> {
                    if (face != 0) return false; // top face only
                    if (!(block instanceof com.stonebreak.blocks.BlockType bt)) return false;
                    boolean translucent = bt.isTranslucent();
                    if (!translucent && bt != com.stonebreak.blocks.BlockType.CACTUS) return false;
                    com.openmason.engine.voxel.IBlockType above =
                            cullingForNeighborLookup.getAdjacentBlock(lx, ly + 1, lz, chunkData);
                    if (!(above instanceof com.stonebreak.blocks.BlockType ab)) return false;
                    return translucent
                            ? ab == com.stonebreak.blocks.BlockType.SNOW
                            : ab == com.stonebreak.blocks.BlockType.CACTUS;
                });

                logger.debug("[Renderer] SBO Renderer API: {} block types processed (emitter deferred)", processed);
            }
        }
    }

    /**
     * Hot reload: every block and item as its SBO is now, in the same block texture array. The caller re-meshes the
     * worlds. GL thread.
     *
     * @return true when blocks sit in other layers of the array than before
     */
    public boolean reloadBlocksAndItems() {
        if (sboBlockBridge == null || blockTextureArray == null) {
            throw new IllegalStateException("the blocks did not load at start-up");
        }
        sboBlocks.reload();
        com.stonebreak.blocks.registry.BlockRegistry.getInstance().loadFrom(sboBlocks);
        com.stonebreak.items.registry.ItemRegistry.getInstance().reload();
        com.stonebreak.assets.AssetCaches.drop(com.stonebreak.assets.AssetCaches.From.SBO);
        sboBlockBridge.initialize(sboBlocks);

        boolean layersMoved = blockTextureArray.rebuild(sboBlockBridge);
        buildBlockStamps(sboBlockBridge);
        applySBODispatcher();
        if (sboHandMeshRegistry != null) sboHandMeshRegistry.buildMeshes(sboBlockBridge, getSboStampCache());
        animatedBlockRenderer.modelsReloaded();
        entityRenderer.modelsReloaded(); // item meshes are drawn as models
        dropRenderer.blocksAndItemsReloaded();
        uiRenderer.blocksReloaded();
        com.stonebreak.rendering.UI.masonryUI.textures.MTextureRegistry.itemsReloaded();
        com.stonebreak.ui.runtime.providers.GameDrawProviders.iconsReloaded();
        return layersMoved;
    }

    /**
     * Returns the SBO block bridge, or null if SBO initialization failed or no SBO blocks were loaded.
     */
    public SBOBlockBridge getSBOBlockBridge() {
        return sboBlockBridge;
    }

    /**
     * Returns the SBO-driven block texture array, or null if SBO initialization failed.
     */
    public BlockTextureArray getBlockTextureArray() {
        return blockTextureArray;
    }

    /**
     * Updates the projection matrix when the window is resized.
     */
    public void updateProjectionMatrix(int width, int height) {
        configManager.updateWindowSize(width, height);
        if (skijaBackend != null && skijaBackend.isAvailable()) {
            skijaBackend.resize(width, height);
        }
        postPipeline.resize(width, height);
    }

    /** Scripted-camera FOV (degrees). Pair every use with {@link #resetFov()}. */
    public void setCinematicFov(float degrees) {
        configManager.setFieldOfViewDegrees(degrees);
    }

    /** Restores the default gameplay field of view. */
    public void resetFov() {
        configManager.setFieldOfViewDegrees(
                com.openmason.engine.rendering.gl.RenderingConfigurationManager.DEFAULT_FOV_DEGREES);
    }

    public int getWindowWidth() {
        return configManager.getWindowWidth();
    }

    public int getWindowHeight() {
        return configManager.getWindowHeight();
    }


    /**
     * Apply the deferred SBO stamp emitter to MmsAPI.
     * Call this after MmsAPI is initialized.
     */
    public void applySBODispatcher() {
        if (pendingSBOEmitter != null && com.stonebreak.world.chunk.api.mightyMesh.MmsAPI.isInitialized()) {
            com.stonebreak.world.chunk.api.mightyMesh.MmsAPI.getInstance().setSBOStampEmitter(pendingSBOEmitter);
            com.stonebreak.world.chunk.api.mightyMesh.MmsAPI.getInstance().setSBOCullingService(sboCullingService);
            logger.debug("[Renderer] SBO stamp emitter applied to MmsAPI");
            pendingSBOEmitter = null;
        }
    }

    public ShaderProgram getShaderProgram() {
        return resourceManager.getShaderProgram();
    }

    public Matrix4f getProjectionMatrix() {
        return configManager.getProjectionMatrix();
    }
    
    /** Hot reload: starts every FX over from the library as it is now. GL thread. */
    public void restartFx() {
        worldRenderer.restartFx();
    }

    /**
     * Get the entity renderer sub-component.
     * @return EntityRenderer instance
     */
    public EntityRenderer getEntityRenderer() {
        return entityRenderer;
    }

    // ============ UI RENDERER PROXY METHODS ============
    
    /**
     * Get the UIRenderer instance managed by this renderer.
     * @return UIRenderer instance
     */
    public UIRenderer getUIRenderer() {
        return uiRenderer;
    }

    /**
     * Skija-backed UI backend (Skia bindings). Used by next-gen menus that have
     * migrated off NanoVG.
     */
    public SkijaUIBackend getSkijaBackend() {
        return skijaBackend;
    }
    
    /**
     * Render chat system.
     * @param chatSystem Chat system instance
     * @param windowWidth Window width
     * @param windowHeight Window height
     */
    public void renderChat(ChatSystem chatSystem, int windowWidth, int windowHeight) {
        if (uiRenderer != null) {
            uiRenderer.renderChat(chatSystem, windowWidth, windowHeight);
        }
    }
    
    // ============ END UI RENDERER PROXY METHODS ============
    
    // ============ OVERLAY RENDERER METHODS ============
    
    /**
     * Get the overlay renderer instance.
     * @return OverlayRenderer instance
     */
    public OverlayRenderer getOverlayRenderer() {
        return overlayRenderer;
    }
    
    // ============ END OVERLAY RENDERER METHODS ============
    
    



    
    /**
     * Renders the world using the specialized WorldRenderer sub-renderer.
     * UI elements have been stripped from this method and should be rendered separately.
     */
    /** Whether the render origin follows the camera vertically too (see renderWorld). */
    private static final boolean REBASE_Y = "on".equalsIgnoreCase(System.getProperty("stonebreak.originY", "off"));

    public void renderWorld(World world, Player player, float totalTime) {
        // Rebase the frame onto a coordinate origin near the camera BEFORE any
        // pass builds a matrix or uniform: every view/model/light matrix and
        // every mesh origin buffer below is expressed relative to it, which is
        // what keeps float32 shader math precise arbitrarily far from spawn.
        // Must be the first statement in the frame — a pass that read a matrix
        // built against last frame's origin would draw a grid cell out of place.
        // Exact double camera position, 64-block grid. Every terrain/entity/light path is written against
        // all three axes (RenderOrigin.relative/toRender with Y); Y is still pinned to 0 by default
        // because the atmosphere stack (clouds, precipitation, precipitation fog, lightning heights) works
        // in absolute altitude - Stonebreak's world is bounded to [-384, 640), where float Y is exact to
        // 6e-5 blocks. -Dstonebreak.originY=on rebases Y too (see Cubic-Voxel-Runtime.md, 3B-R).
        org.joml.Vector3dc eye = player.getCamera().getPosition();
        com.openmason.engine.rendering.RenderOrigin.update(eye.x(), REBASE_Y ? eye.y() : 0.0, eye.z());

        // Far plane tracks the LOD outer ring: at max settings the ring reaches
        // (24 + 48) * 16 = 1152 blocks — past the 1000-block default — and its
        // square corners lie √2 farther out still. Change-detected inside
        // setFarPlane, so this is free while settings are stable. Must run
        // before any per-frame consumer of the projection matrix (shadow
        // cascades, frustum culling) inside worldRenderer.renderWorld.
        com.stonebreak.config.Settings settings = com.stonebreak.config.Settings.getInstance();
        float outerBlocks = (settings.getRenderDistance()
                + (settings.getLodEnabled() ? settings.getLodDistance() : 0))
                * (float) com.stonebreak.world.operations.WorldConfiguration.CHUNK_SIZE;
        configManager.setFarPlane(Math.max(1000.0f, outerBlocks * 1.4142f + 64.0f));

        com.stonebreak.world.TimeOfDay timeOfDay = Game.getTimeOfDay();
        org.joml.Vector3f sunDirection = timeOfDay != null
                ? timeOfDay.getSunDirection()
                : new org.joml.Vector3f(0.7f, 0.1f, 0.5f).normalize();
        float godRayStrength = !com.stonebreak.battletest.BattleTestSession.isActive()
                && com.stonebreak.config.Settings.getInstance().getGodRaysEnabled()
                // The shafts are the sun's glow streaked out, so bloom off takes them too.
                && com.stonebreak.config.Settings.getInstance().isBloomActive()
                ? computeGodRayStrength(sunDirection)
                : 0.0f;

        // Every frame renders into the HDR scene target and reaches the screen through the
        // tone map; the god-ray effect skips itself when its strength is zero.
        com.stonebreak.rendering.lighting.SkyLight sky = timeOfDay != null
                ? com.stonebreak.rendering.lighting.SkyLight.of(timeOfDay)
                : null;
        // Shafts take the sun's colour: white by day, reddening as it sets.
        org.joml.Vector3f sunColor = sky != null ? sky.sunColor() : new org.joml.Vector3f(1f);
        updatePostSettings(settings);
        // TAA: every scene draw this frame takes the frame's sub-pixel jitter through the shared projection; the
        // post stack reprojects its history with the unjittered camera. (0, 0) unless TAA is on.
        postPipeline.taaJitter(taaJitter);
        configManager.setProjectionJitter(taaJitter[0], taaJitter[1]);
        if (world != lastTemporalWorld) {
            postPipeline.resetHistory();
            lastTemporalWorld = world;
        }
        postInputs = new PostInputs(player, sunDirection, sunColor, godRayStrength, sky);
        postPipeline.beginFrame();
        worldRenderer.renderWorld(world, player, totalTime); // runs the "post" pass last
        // The graph hands back its own target; overlays and the UI draw to the screen.
        org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, 0);
        // Whatever draws after the world (overlays, the UI) draws unjittered.
        configManager.setProjectionJitter(0f, 0f);
    }

    /** What {@link #finishFrame} takes from the frame's start. */
    private record PostInputs(Player player, org.joml.Vector3f sunDirection, org.joml.Vector3f sunColor,
                              float godRayStrength, com.stonebreak.rendering.lighting.SkyLight sky) {
    }

    private PostInputs postInputs;

    /** The world frame's last pass: the HDR scene through the post stack onto the screen. */
    private void finishFrame() {
        PostInputs in = postInputs;
        postPipeline.setTemporalCamera(configManager.getUnjitteredProjectionMatrix(), in.player.getViewMatrix(),
                com.openmason.engine.rendering.RenderOrigin.blockX(), com.openmason.engine.rendering.RenderOrigin.blockY(),
                com.openmason.engine.rendering.RenderOrigin.blockZ());
        postPipeline.endFrame(new PostFxFrameParams(
                in.player.getViewMatrix(),
                configManager.getProjectionMatrix(),
                in.sunDirection,
                in.sunColor,
                in.godRayStrength,
                in.godRayStrength > 0.001f ? worldRenderer.skyTransmittanceTexture(in.player) : 0,
                in.sky != null ? in.sky.exposure() : com.stonebreak.rendering.lighting.SkyLight.DAY_EXPOSURE,
                in.sky != null ? in.sky.nightAdaptation() : 0f));
    }

    /**
     * Hands the post stack the effects the settings turn on (OpenMason #127): bloom with the sun's glow (the
     * Bloom setting), ambient occlusion, anti-aliasing. Only when a switch changed.
     */
    private void updatePostSettings(com.stonebreak.config.Settings settings) {
        boolean bloom = settings.isBloomActive() && !com.stonebreak.battletest.BattleTestSession.isActive();
        boolean ao = settings.isAmbientOcclusionActive();
        String aa = settings.antiAliasingMode();
        String toneMapping = settings.toneMappingMode();
        String switches = bloom + "/" + ao + "/" + aa + "/" + toneMapping;
        if (switches.equals(postSwitches)) return;
        postSwitches = switches;
        postPipeline.setSettings(com.stonebreak.rendering.pipeline.PostLook.settings(postDefaults, bloom, ao, aa,
                toneMapping));
        // The sky and the fog paint colours as the screen shows them and take them back through the curve's
        // inverse: they follow the curve the final pass draws with.
        int mapper = com.stonebreak.rendering.pipeline.PostLook.toneMapper(toneMapping);
        worldRenderer.setToneMapper(mapper);
    }

    /**
     * God ray intensity from sun elevation: off at night, strongest near the horizon
     * (dawn/dusk), subtle at noon.
     */
    private static float computeGodRayStrength(org.joml.Vector3f sunDirection) {
        float elevation = sunDirection.y;
        if (elevation < -0.05f) {
            return 0.0f; // Night — sun below the horizon.
        }
        float horizonRamp = Math.clamp((elevation + 0.05f) / 0.15f, 0.0f, 1.0f);
        float baseStrength = 0.6f * horizonRamp;
        if (elevation > 0.0f && elevation < 0.35f) {
            baseStrength = Math.min(1.0f, baseStrength * 1.5f); // Dawn/dusk drama boost.
        }
        return baseStrength;
    }
    
    
    
    

      /**
     * Renders UI elements on top of the 3D world.
     */




    
    
    /**
     * Renders crack overlay on the block being broken.
     */
    
    
    /**
     * Cleanup method to release resources.
     */
    public void cleanup() {
        // Cleanup post-processing pipeline
        if (postPipeline != null) {
            postPipeline.cleanup();
        }

        // Cleanup core managers
        if (resourceManager != null) {
            resourceManager.cleanup();
        }

        // Cleanup specialized renderers
        if (skijaBackend != null) {
            // Cleanup is best-effort on shutdown — swallow failures to avoid masking any
            // earlier error that caused the shutdown path to be reached.
            try {
                com.stonebreak.rendering.UI.masonryUI.textures.MTextureRegistry.disposeAll();
            } catch (Throwable t) {
                logger.error("[Renderer] MTexture dispose failed", t);
            }
            try {
                skijaBackend.dispose();
            } catch (Throwable t) {
                logger.error("[Renderer] Skija dispose failed", t);
            }
        }
        if (blockRenderer != null) {
            blockRenderer.cleanup();
        }
        if (displayMeshes != null) {
            displayMeshes.close();
        }
        if (entityRenderer != null) {
            entityRenderer.cleanup();
        }
        if (worldRenderer != null) {
            worldRenderer.cleanup();
        }
        if (overlayRenderer != null) {
            overlayRenderer.cleanup();
        }
        if (dropRenderer != null) {
            dropRenderer.cleanup();
        }
        if (animatedBlockRenderer != null) {
            animatedBlockRenderer.cleanup();
        }
    }

    /**
     * Exposes the debug renderer for batched debug-line drawing (model-fitted
     * bounding boxes and AI paths).
     * @return the DebugRenderer instance
     */
    public DebugRenderer getDebugRenderer() {
        return debugRenderer;
    }

    /**
     * Draws a debug wireframe overlay of an entity's model, using the live
     * camera matrices. The overlay re-draws the animated model mesh, so it
     * tracks the entity exactly rather than approximating it with a box.
     * @param entity the entity to outline
     * @param color  RGBA line colour
     */
    public void renderEntityWireframe(com.stonebreak.mobs.entities.Entity entity, Vector4f color) {
        com.stonebreak.player.Player player = Game.getPlayer();
        if (player == null) {
            return;
        }
        entityRenderer.renderEntityWireframe(entity, player.getViewMatrix(),
                configManager.getProjectionMatrix(), color);
    }

    /**
     * Renders all sound emitters as yellow triangle wireframes when debug mode is enabled.
     * @param debugMode Whether debug mode is currently enabled
     */
    public void renderSoundEmitters(boolean debugMode) {
        debugRenderer.renderSoundEmitters(debugMode);
    }


    /**
     * Checks for OpenGL errors and logs them with context information.
     */
    public void checkGLError(String context) {
        OpenGLErrorHandler.checkGLError(context);
    }
    
    
}
