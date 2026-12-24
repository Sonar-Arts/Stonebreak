package com.stonebreak.rendering.gameWorld;

// Standard Library Imports
import java.util.*;

// JOML Math Library
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Matrix4f;
import org.joml.Vector3f;

// LWJGL OpenGL Classes
import org.lwjgl.opengl.GL13;

// LWJGL OpenGL Static Imports
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING;

// Project Imports
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.player.Player;
import com.openmason.engine.rendering.frame.FrameGraph;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.rendering.models.blocks.BlockRenderer;
import com.stonebreak.rendering.models.entities.EntityRenderer;
import com.stonebreak.rendering.models.entities.DropRenderer;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.openmason.engine.rendering.sky.SkyParams;
import com.openmason.engine.rendering.sky.SkyRenderer;
import com.stonebreak.rendering.lighting.SkyLight;
import com.stonebreak.rendering.gameWorld.clouds.CloudRenderer;
import com.stonebreak.rendering.gameWorld.fog.AtmosphereFog;
import com.stonebreak.rendering.gameWorld.fog.AtmosphereLook;
import com.stonebreak.rendering.gameWorld.fog.SunsetFog;
import com.stonebreak.rendering.gameWorld.clouds.CloudsInFront;
import com.stonebreak.rendering.gameWorld.weather.LightningRenderer;
import com.stonebreak.rendering.gameWorld.weather.PrecipitationFog;
import com.stonebreak.rendering.gameWorld.weather.PrecipitationBench;
import com.stonebreak.rendering.gameWorld.weather.PrecipitationFx;
import com.stonebreak.rendering.gameWorld.weather.PrecipitationRenderer;
import com.stonebreak.rendering.gameWorld.weather.WeatherEffects;
import com.stonebreak.rendering.gameWorld.weather.WeatherFog;
import com.stonebreak.world.weather.ClientWeather;
import com.stonebreak.rendering.gameWorld.fastlod.FastLodRenderPass;
import com.stonebreak.world.World;

/**
 * Specialized renderer for 3D world elements including chunks, entities, and world-specific effects.
 * This renderer handles all world rendering without UI elements.
 */
public class WorldRenderer {


    // Dependencies
    private final ShaderProgram shaderProgram;
    private final BlockTextureArray blockTextureArray;
    private final Matrix4f projectionMatrix;
    private final BlockRenderer blockRenderer;
    private final EntityRenderer entityRenderer;
    private final DropRenderer dropRenderer;
    private final AnimatedBlockRenderer animatedBlockRenderer;
    private final SkyRenderer skyRenderer;
    private final CloudRenderer cloudRenderer;
    private final com.stonebreak.rendering.gameWorld.clouds.CloudShadowCache cloudShadowCache =
            new com.stonebreak.rendering.gameWorld.clouds.CloudShadowCache();
    private final Vector3f cloudCacheEye = new Vector3f();
    private final PrecipitationFog precipitationFog;
    /** This frame's fog for every pass: the engine's fog block (OpenMason #125). */
    private final AtmosphereFog atmosphereFog;
    private final com.stonebreak.rendering.gameWorld.fog.GroundFog groundFog;
    /** The point the sky turns about ({@link com.stonebreak.world.TimeOfDay#celestialPole}). */
    private static final Vector3f CELESTIAL_POLE = com.stonebreak.world.TimeOfDay.celestialPole();
    /** How much a full lightning flash adds to the scene's ambient light. */
    private static final float LIGHTNING_AMBIENT = 0.6f;
    private final WeatherEffects weatherEffects =
            new WeatherEffects();
    private final PrecipitationRenderer precipitationRenderer;
    private final LightningRenderer lightningRenderer;
    private final com.stonebreak.rendering.gameWorld.water.WaterRenderer waterRenderer;
    private final com.stonebreak.rendering.gameWorld.water.UnderwaterRenderer underwaterRenderer;
    private final com.stonebreak.rendering.gameWorld.water.WaterSurface waterSurface =
            new com.stonebreak.rendering.gameWorld.water.WaterSurface();
    private final com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer shadowMapRenderer;
    private final com.stonebreak.rendering.gameWorld.shadow.TorchShadowRenderer torchShadowRenderer;
    private final com.stonebreak.rendering.lighting.TorchIndirectLighting torchIndirectLighting =
            new com.stonebreak.rendering.lighting.TorchIndirectLighting();
    private final FastLodRenderPass lodRenderPass;
    private static final boolean OCTREE_ONLY = Boolean.getBoolean("stonebreak.octreeLod.noFallback");
    /**
     * Dev cost probe of the world shader's per-pixel terms ({@code -Dstonebreak.debugShade=<mask>}): 1 = no cloud
     * shadow, 2 = no sun cascades, 4 = no torch lights, 8 = texture only. Wrong pictures on purpose; 0 = normal.
     */
    private static final int DEBUG_SHADE = Integer.getInteger("stonebreak.debugShade", 0);
    private final com.stonebreak.rendering.gameWorld.fastlod.OctreeLodRenderer octreeLodRenderer =
            new com.stonebreak.rendering.gameWorld.fastlod.OctreeLodRenderer();
    // Shared region arenas for FastLOD nodes (multidraw batching); created
    // lazily on the GL thread once region rendering is known to be enabled.
    private com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher lodRegionBatcher;
    private final ChunkFrustumCuller frustumCuller = new ChunkFrustumCuller();
    private final com.stonebreak.rendering.models.entities.FishingLineRenderer fishingLineRenderer;
    private final com.stonebreak.rendering.gameWorld.effects.WorldEffectsRenderer effectsRenderer;
    /** Open Mason FX (Stonebreak#436): simulation, ambient FX and the particle draw around the water pass. */
    private com.stonebreak.rendering.gameWorld.particles.ParticlePass particlePass;
    /** The first-person FX projection this frame ({@code FirstPersonPose.trueToDrawn}). */
    private final org.joml.Matrix4f firstPersonFxProjection = new org.joml.Matrix4f();
    /** Near rain and snow as FX particles (the lanes keep the far ring); {@code -Dstonebreak.rain=lanes} = A/B. */
    private PrecipitationFx precipitationFx;

    /** The camera pass's cube set: visibility walk + back-to-front lists (Phase 5). */
    private final CubeVisibility cubeVisibility = new CubeVisibility();
    /** Fog-coloured boxes for visible cubes that are not loaded yet. */
    private final CubeProxyRenderer proxyRenderer = new CubeProxyRenderer();
    /** The engine post stack the frame draws into (ambient capture + AO, OpenMason #127); null in tests. */
    private com.openmason.engine.rendering.postfx.PostProcessingPipeline postPipeline;
    /** The frame's passes in order, their shared scene copies and the GL state between them (OpenMason #132). */
    private final FrameGraph passes = new FrameGraph();
    /** What this frame's passes share. */
    private final WorldFrame frame = new WorldFrame();
    private final int[] viewport = new int[4];
    /** Render-space camera clip matrix of this frame. */
    private final Matrix4f cameraViewProj = new Matrix4f();
    private final List<com.stonebreak.rendering.gameWorld.water.WaterRenderer.LodWaterNode> reusableLodWater = new ArrayList<>();
    
    /**
     * Creates a WorldRenderer with the required dependencies.
     */
    public WorldRenderer(ShaderProgram shaderProgram, BlockTextureArray blockTextureArray,
                        Matrix4f projectionMatrix,
                        BlockRenderer blockRenderer, EntityRenderer entityRenderer,
                        DropRenderer dropRenderer, AnimatedBlockRenderer animatedBlockRenderer) {
        this.shaderProgram = shaderProgram;
        this.blockTextureArray = blockTextureArray;
        this.projectionMatrix = projectionMatrix;
        this.blockRenderer = blockRenderer;
        this.entityRenderer = entityRenderer;
        this.dropRenderer = dropRenderer;
        this.animatedBlockRenderer = animatedBlockRenderer;
        this.skyRenderer = new SkyRenderer();
        this.cloudRenderer = new CloudRenderer();
        this.precipitationFog = new PrecipitationFog();
        this.atmosphereFog = new AtmosphereFog();
        this.atmosphereFog.attach(shaderProgram);
        this.groundFog = new com.stonebreak.rendering.gameWorld.fog.GroundFog();
        this.precipitationRenderer = new PrecipitationRenderer();
        this.lightningRenderer = new LightningRenderer();
        this.shadowMapRenderer =
                new com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer(projectionMatrix, blockTextureArray);
        if (entityRenderer != null) {
            entityRenderer.setShadowMapRenderer(shadowMapRenderer);
            entityRenderer.setGroundFog(groundFog);
        }
        if (animatedBlockRenderer != null) {
            animatedBlockRenderer.setShadowMapRenderer(shadowMapRenderer);
        }
        this.torchShadowRenderer = new com.stonebreak.rendering.gameWorld.shadow.TorchShadowRenderer(blockTextureArray);
        this.lodRenderPass = new FastLodRenderPass();
        this.fishingLineRenderer = new com.stonebreak.rendering.models.entities.FishingLineRenderer(shaderProgram, projectionMatrix);
        this.waterRenderer = new com.stonebreak.rendering.gameWorld.water.WaterRenderer();
        this.waterRenderer.setOctreeLod(octreeLodRenderer);
        this.underwaterRenderer = new com.stonebreak.rendering.gameWorld.water.UnderwaterRenderer();
        this.effectsRenderer = new com.stonebreak.rendering.gameWorld.effects.WorldEffectsRenderer(
                shaderProgram, projectionMatrix, entityRenderer);
        this.particlePass = new com.stonebreak.rendering.gameWorld.particles.ParticlePass(precipitationFog, cloudRenderer);
        this.precipitationFx = new PrecipitationFx(particlePass);
        declarePasses();
    }

    /** Hot reload: starts every FX over from the library as it is now. GL thread. */
    public void restartFx() {
        particlePass.close();
        particlePass = new com.stonebreak.rendering.gameWorld.particles.ParticlePass(precipitationFog, cloudRenderer);
        precipitationFx = new PrecipitationFx(particlePass);
    }
    
    /**
     * Renders the 3D world including chunks, entities, and world effects.
     */
    private final com.stonebreak.battletest.BattleTestRenderer battleRenderer =
            new com.stonebreak.battletest.BattleTestRenderer();
    private boolean battleWasRendered;

    /** Reused per frame by {@link #collectRemotePlayers}. */
    private final java.util.List<com.stonebreak.mobs.entities.RemotePlayer> frameRemotePlayers =
            new java.util.ArrayList<>();

    /** This frame's remote-player figures (their held torches light the world). */
    private java.util.List<com.stonebreak.mobs.entities.RemotePlayer> collectRemotePlayers() {
        frameRemotePlayers.clear();
        com.stonebreak.mobs.entities.EntityManager entityManager = Game.getEntityManager();
        if (entityManager != null) {
            for (com.stonebreak.mobs.entities.Entity entity
                    : entityManager.getEntitiesByType(com.stonebreak.mobs.entities.EntityType.REMOTE_PLAYER)) {
                if (entity instanceof com.stonebreak.mobs.entities.RemotePlayer rp) {
                    frameRemotePlayers.add(rp);
                }
            }
        }
        return frameRemotePlayers;
    }

    /** The post stack this renderer's frames draw into (ambient capture + AO); null leaves both off. */
    public void setPostPipeline(com.openmason.engine.rendering.postfx.PostProcessingPipeline postPipeline) {
        this.postPipeline = postPipeline;
    }

    /** A scene's particles fade into nothing: there is no fog there. */
    private static final Vector3f SCENE_FOG_COLOR = new Vector3f();

    /**
     * The tone curve the post stack draws with ({@code PostFxSettings.TONEMAPPER_*}): the sky and the fog paint their
     * colours as the screen shows them and take them back through its inverse.
     */
    public void setToneMapper(int toneMapper) {
        skyRenderer.setToneMapper(toneMapper);
        atmosphereFog.setToneMapper(toneMapper);
    }

    /**
     * The frame's passes in draw order, run by the engine's frame graph (OpenMason #132). Every pass starts from the
     * graph's baseline GL state (no program, no vertex array, blending off, depth test and writes on) with the scene
     * target bound, so each binds what it draws with; texture bindings carry over from pass to pass. Passes that need
     * the scene behind them ask the graph for its shared depth / colour copy. {@link Renderer} appends the post stack.
     */
    private void declarePasses() {
        final int depth = FrameGraph.DEPTH, color = FrameGraph.COLOR, both = FrameGraph.DEPTH | FrameGraph.COLOR;
        final int none = FrameGraph.NONE;

        // The battle stage replaces the whole world frame.
        passes.add("battle_scene", none, both, () -> !frame.inWorld(), pass -> drawBattleScene());
        passes.add("battle_particles", depth, color, () -> !frame.inWorld(), this::drawBattleParticles);

        // Offscreen: shadow maps, then everything the receivers of light, cloud shadow and fog read.
        passes.add("shadows", none, none, frame::inWorld, pass -> drawShadows());
        passes.add("atmosphere", none, none, frame::inWorld, pass -> prepareAtmosphere());

        // Opaque: sky, near terrain, far terrain, the screen passes over them, then everything that fogs itself.
        passes.add("sky", none, color, frame::inWorld, pass -> drawSky());
        passes.add("terrain", none, both, frame::inWorld, pass -> drawTerrain());
        passes.add("lod", none, both, frame::inWorld, pass -> drawLod());
        // Over the terrain's captured ambient light, before the ground fog fogs it and before anything reads the
        // scene back (water, translucents).
        passes.add("ambient_occlusion", none, color, () -> frame.inWorld() && ambientOcclusion(),
                pass -> postPipeline.applyAmbientOcclusion(projectionMatrix));
        // The Shade's ground fog over the sky and the opaque terrain, once per pixel from the depth;
        // everything drawn from here on fogs itself.
        passes.add("ground_fog", depth, color, () -> frame.inWorld() && groundFog.enabled(),
                pass -> groundFog.renderScreen(pass, projectionMatrix, frame.player.getViewMatrix(),
                        frame.player.getRenderPosition(new Vector3f())));
        // After opaque blocks but before the water, which blends over them.
        passes.add("entities", none, both, frame::inWorld, pass -> drawEntities());

        // Volumetric clouds draw after the opaque world but BEFORE anything translucent: the raymarch stops at the
        // scene depth, and glass/ice write depth, so marching after them hid every cloud behind a window. Here they
        // march to opaque depth (clouds behind mountains stay hidden, clouds below a high camera cover the terrain
        // under them) and glass blends over them. Water, drawn later, fades itself out under the cloud in front of
        // it (WaterRenderer). Not underwater, for the same reason the sky is skipped there: clouds are never fogged,
        // and they would draw into exactly the gaps that have no water in front of them - the unloaded horizon.
        // Bolts write depth before the clouds march, so cloud in front of a bolt hides it and cloud behind it
        // doesn't paint over it.
        passes.add("lightning", none, both, frame::aboveWater, this::drawLightning);
        passes.add("clouds", depth, color, frame::aboveWater, this::drawClouds);

        // Translucent solids (ice, glass) write depth, so whatever draws after them is hidden behind them. Above
        // water they go AFTER the water pass: water behind a window or under lake ice is drawn first and the glass
        // or ice blends over it (drawn before, the water was depth-rejected - invisible through glass, and ice
        // showed the bare lakebed). Underwater the ice lies beyond the water surface, so there it goes first and
        // the water blends over it.
        passes.add("translucent_underwater", none, both, frame::underwater, pass -> renderTranslucentSolids(true));
        // Transparent drops and the crack overlay draw BEFORE water: the water pass leaves its nearest surface in
        // the depth buffer (to self-occlude - no water visible through water), so anything drawn after it is hidden
        // behind that surface. Neither writes depth.
        passes.add("overlays", none, color, frame::inWorld, pass -> drawOverlays());

        // FX beyond the water surface (under it, seen from above) draw before the water so it blends over them; the
        // camera's side draws after it. Soft particles read the depth of the scene behind them.
        passes.add("particles_behind", depth, color, frame::inWorld, this::drawParticlesBehind);
        // The nearest water surface stays in the depth buffer, so later passes (fire bolts, particles) are occluded
        // by water in front of them - physically correct compositing.
        passes.add("water", both, both, frame::inWorld, this::drawWater);
        passes.add("particles_front", none, color, frame::inWorld, pass -> drawParticlesFront());
        // Rain and snow fall below the clouds and in front of them. Before glass and ice: those write depth, so
        // rain drawn after them vanished behind every window; drawn first, it shows through them, tinted by them.
        // (Rain in front of a pane takes the pane's faint tint too.)
        passes.add("precipitation", none, color, () -> frame.aboveWater() && cloudRenderer.mapsReady(),
                pass -> drawPrecipitation());
        passes.add("translucent", none, both, frame::aboveWater, pass -> drawTranslucentAboveWater());

        // Ability and player VFX go after the water: effects in front of water draw over it, effects behind a water
        // surface are occluded by it, and opaque blocks in front still occlude them.
        passes.add("effects", none, both, frame::inWorld, pass -> effectsRenderer.renderAll(frame.player));
        // Underwater, the whole frame is seen through the water between it and the eye: extinction and in-scattered
        // daylight by distance and depth, caustics on the bed, sun shafts. Before the arm, which is at the eye.
        passes.add("underwater", both, color, frame::underwater, this::drawUnderwater);
        // The player's arm or body, last, to appear in front of entities.
        passes.add("view_model", none, both, pass -> {
            renderPlayerArm(frame.player);
            endBenchFrame();
        });

        passes.setListener(new FrameGraph.Listener() {
            @Override
            public void before(String pass) {
            }

            @Override
            public void after(String pass) {
                checkGLError(pass);
            }
        });
    }

    /** The world frame's passes, for a host that adds its own at a named point ({@link FrameGraph#insertAfter}). */
    public FrameGraph passes() {
        return passes;
    }

    /** Draws the frame into the bound framebuffer and its viewport; leaves GL in the graph's baseline state. */
    public void renderWorld(World world, Player player, float totalTime) {
        // First person (#462): the arms' pose for this frame, before the lights, the rod line and the staff read it.
        updateFirstPersonPose(player);
        frame.begin(world, player, totalTime, com.stonebreak.battletest.BattleTestSession.current());
        if (frame.battle != null) {
            prepareBattle();
        } else {
            prepareWorld();
        }
        int target = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        glGetIntegerv(GL_VIEWPORT, viewport);
        passes.render(target, viewport[0], viewport[1], viewport[2], viewport[3]);
    }

    // ---- The battle stage ----

    private void prepareBattle() {
        shadowMapRenderer.suspend();
        torchShadowRenderer.suspend();
        torchIndirectLighting.suspend();
        com.stonebreak.rendering.lighting.DynamicLights.update(
                frame.world, frame.player, frame.cameraPos, frame.totalTime);
        particlePass.update(frame.world, frame.player, frame.totalTime);
        // No sky, weather or water in a scene: drop what the last world frame left of them.
        cloudRenderer.skipFrame();
        atmosphereFog.clear(frame.player.getRenderPosition(new Vector3f()));
        battleWasRendered = true;
    }

    private void drawBattleScene() {
        Player player = frame.player;
        // The arena scene mesh is baked in ABSOLUTE world coordinates (arena.json and the
        // authored OMO), so it must not be drawn through the RenderOrigin-rebased view matrix
        // the rest of the frame uses: as soon as the camera leaves the origin's 64-block cell —
        // which the battle camera does the moment a shot sits at negative x or z — the whole
        // arena is drawn a grid step away from the actors, which the SBE path rebases correctly.
        // The arena lives within a few tens of blocks of world zero, so the absolute matrix
        // costs no precision here.
        battleRenderer.render(frame.battle.mesh(), projectionMatrix,
                player.getCamera().getAbsoluteViewMatrix(),
                player.getCamera().getPosition(), frame.totalTime);
        renderEntities(player);
        renderAnimatedBlocks(frame.world, player, frame.totalTime);
        com.stonebreak.battle.stage.BattleActors.renderIfActive(entityRenderer, projectionMatrix, player.getViewMatrix());
        effectsRenderer.renderAll(player);
    }

    private void drawBattleParticles(FrameGraph.Pass pass) {
        particlePass.drawBehind(pass, frame.player, projectionMatrix, 1f, false, SCENE_FOG_COLOR, 0f, 0f,
                WorldConfiguration.MIN_Y);
        particlePass.drawFront();
    }

    // ---- The world ----

    /** The CPU half of the frame that every pass depends on: lights, FX step, weather, sky colours, terrain events. */
    private void prepareWorld() {
        World world = frame.world;
        Player player = frame.player;
        if (battleWasRendered) {
            battleRenderer.close();
            battleWasRendered = false;
        }
        // Debug: Log first call
        if (debugRenderWorldCount < 1) {
            System.out.println("[WorldRenderer.renderWorld] Called! world=" + (world != null) + " player=" + (player != null));
            debugRenderWorldCount++;
        }

        // Clear any pending OpenGL errors from previous operations
        clearPendingGLErrors();

        // Gather this frame's dynamic point lights (placed + held torches, other players'
        // included) once; the world, water and entity shaders all read the same set.
        com.stonebreak.rendering.lighting.DynamicLights.update(
                world, player, frame.cameraPos, frame.totalTime, collectRemotePlayers());
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.beginFrame();
        // FX step once per frame; ambient FX (torch flames, furnace smoke) follow that light selection.
        if (bench != null) bench.begin(PrecipitationBench.Section.FX_UPDATE);
        particlePass.update(world, player, frame.totalTime);
        if (bench != null) bench.end(PrecipitationBench.Section.FX_UPDATE);

        resolveLight();

        // Cube terrain: this world's stream events feed the region renderer (idempotent attach); publish
        // last frame's stats and prune emptied regions before this frame's first draws. The FastLOD handover
        // hides detail cubes of non-READY columns whenever the LOD is there to cover them.
        com.stonebreak.rendering.gameWorld.regions.CubeTerrain.attach(world);
        if (com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            var regions = com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance();
            regions.beginFrame();
            regions.setHandover(lodHandoverActive(world));
        }
    }

    /** This frame's sun or moon, sky, ambient light and horizon colours, with the weather over them. */
    private void resolveLight() {
        // Get time of day system for lighting. The engine sky/cloud renderers are decoupled
        // from TimeOfDay, so resolve the values they need here (static fallback when absent).
        com.stonebreak.world.TimeOfDay timeOfDay = Game.getTimeOfDay();
        // Weather first: it dims the ambient light, greys the sky read below and
        // veils it with rain/snow fog, and lightning flashes brighten it. None of
        // it reaches past the terrain's horizon.
        frame.weatherReach = horizonDistance(com.stonebreak.config.Settings.getInstance());
        float lightningFlash = lightningRenderer.update(Game.getWeather(), frame.world, frame.player.getCamera().getPosition(),
                frame.weatherReach);
        weatherEffects.update(Game.getWeather(), frame.world, frame.player.getCamera().getPosition(), frame.totalTime,
                LIGHTNING_AMBIENT * lightningFlash);
        SkyLight sky = timeOfDay != null ? SkyLight.of(timeOfDay) : null;
        frame.sky = sky;
        float seaHorizon = SunsetFog.seaHorizon((float) frame.player.getCamera().getPosition().y, frame.weatherReach);
        if (sky != null) {
            frame.sunDirection = sky.sunDir();
            frame.keyDirection = sky.keyDir();
            frame.skyColor = weatherEffects.tintSky(sky.skyColor(), new Vector3f());
            frame.clearFogColor = weatherEffects.tintSky(
                    new Vector3f(sky.clearZenith()).lerp(sky.clearHorizon(), 0.5f), new Vector3f());
            weatherEffects.tintSky(sky.sunsetColor(), frame.horizonGold);
            frame.sunsetCoverage = sky.sunsetCoverage();
            // Overcast hides the sun and the twilight bands it casts on the sky.
            float clear = 1f - weatherEffects.storminess();
            weatherEffects.tintSky(sky.earthShadowColor(), frame.earthShadow);
            frame.earthShadowHeight = sky.earthShadowHeight();
            frame.twilightBand = sky.twilightBand() * clear;
            // Bloom off: no painted glow round the sun, on the painted sky or on the land fogged
            // toward it. (The physical sky's glow round it is the atmosphere's Mie scattering.)
            float aureole = com.stonebreak.config.Settings.getInstance().isBloomActive() ? 1f : 0f;
            SunsetFog.sunAureole(sky, clear * aureole, seaHorizon, frame.sunAureole);
            weatherEffects.updateFogColor(sky);
            frame.ambientLight = com.stonebreak.rendering.lighting.SceneLight.ambient();
            frame.skyParams = new SkyParams(frame.sunDirection, sky.moonDir(), sky.moonLight(),
                    weatherEffects.tintSky(sky.clearZenith(), new Vector3f()), sky.daylight(), seaHorizon,
                    CELESTIAL_POLE, com.stonebreak.world.TimeOfDay.skyAngle(timeOfDay.getNormalizedTime()),
                    frame.totalTime, sky.exposure(), viewAltitudeKm(frame.player),
                    // The hand-painted sunset, through the golden hour to the blue hour.
                    SkyLight.paintedSky(frame.sunDirection),
                    weatherEffects.tintSky(sky.clearHorizon(), new Vector3f()),
                    weatherEffects.tintSky(sky.sunsetColor(), new Vector3f()), sky.sunsetCoverage(),
                    new Vector3f(sky.sunGlow()).mul(clear), sky.sunColor(),
                    frame.earthShadow, frame.earthShadowHeight, frame.twilightBand, sky.aerosol(), aureole);
        } else {
            frame.sunDirection = new Vector3f(0.7f, 0.1f, 0.5f).normalize();
            frame.keyDirection = frame.sunDirection;
            frame.skyColor = new Vector3f(0.53f, 0.81f, 0.92f); // Day sky
            frame.clearFogColor = frame.skyColor;
            frame.ambientLight = 1.0f;
            frame.skyParams = new SkyParams(frame.sunDirection, new Vector3f(frame.sunDirection).negate(), 0f,
                    frame.skyColor, 1f, seaHorizon, CELESTIAL_POLE, 0f, frame.totalTime, SkyLight.DAY_EXPOSURE,
                    viewAltitudeKm(frame.player), 0f, new Vector3f(frame.skyColor).mul(1.15f), new Vector3f(), -1f,
                    new Vector3f(), new Vector3f(1f), new Vector3f(), 0f, 0f, 1f, 1f);
        }
    }

    /** Sun cascades, torch point shadows and the torches' bounce light. */
    private void drawShadows() {
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.begin(PrecipitationBench.Section.SHADOWS);
        if (entityRenderer != null) entityRenderer.prepareShadowCasters(frame.world);
        torchIndirectLighting.update(frame.world);
        shadowMapRenderer.renderShadowPass(frame.world, frame.player, frame.keyDirection, entityRenderer);
        torchShadowRenderer.render(frame.world, frame.player, entityRenderer, animatedBlockRenderer, frame.totalTime);
        if (bench != null) bench.end(PrecipitationBench.Section.SHADOWS);
    }

    /** Clouds, water surface, weather and the one fog block, before any receiver of them draws. */
    private void prepareAtmosphere() {
        PrecipitationBench bench = PrecipitationBench.get();
        // The local weather and terrain relief follow the camera; rain and
        // lightning read them even with clouds switched off.
        if (bench != null) bench.begin(PrecipitationBench.Section.CLOUD_PREP);
        frame.weather = Game.getWeather();
        if (frame.weather != null) {
            frame.weather.focus(frame.cameraPos.x, frame.cameraPos.z, frame.world.terrain());
        }
        // Clouds resolve before any receiver of cloud shadows is set up.
        cloudRenderer.prepareFrame(frame.weather, frame.cameraPos, frame.keyDirection,
                com.stonebreak.config.Settings.getInstance().getCloudsEnabled());
        // The shadow column cache, from the uniforms just prepared, before any receiver is set up.
        // (Not while they read the clouds' light volume instead: cloud_shadow.glsl.)
        if (!cloudRenderer.uniforms().volumeShadows()) {
            cloudShadowCache.build(cloudRenderer.uniforms(), frame.player.getRenderPosition(cloudCacheEye),
                    frame.world.getConfig().getHorizontalRenderRadiusBlocks());
        }
        if (bench != null) bench.end(PrecipitationBench.Section.CLOUD_PREP);
        frame.cameraUnderwater = frame.world.isPositionUnderwater(
                (int) Math.floor(frame.cameraPos.x), (int) Math.floor(frame.cameraPos.y), (int) Math.floor(frame.cameraPos.z));
        // The surface of the water at the eye, measured from the world: what the murk deepens under and
        // where the particle pass splits "under the water" from "over it".
        waterSurface.update(frame.world, frame.cameraPos);
        UnderwaterFog.setSurface(waterSurface.measured() && frame.cameraUnderwater
                ? waterSurface.y() : WorldConfiguration.SEA_LEVEL);
        // Rain and snow fog for every pass this frame; underwater the murk replaces it.
        WeatherFog.set(
                frame.cameraUnderwater ? 0f : weatherEffects.extinction(), weatherEffects.localFogColor(new Vector3f()));
        precipitationFog.prepare(!frame.cameraUnderwater, weatherEffects);
        // The Shade's night ground fog; underwater the murk replaces it too.
        groundFog.prepare(!frame.cameraUnderwater, frame.sky, frame.world.terrain(), frame.cameraPos,
                projectionMatrix, frame.player.getViewMatrix());
        // The far dissolve: world geometry fades into the sky behind it from the native ring's edge out to
        // the LOD outer ring, so distant terrain dissolves at the horizon instead of ending in a hard edge;
        // off when the LOD is. Underwater there is none: the water's volume is one pass over the finished
        // frame (underwaterRenderer, below), so terrain, mobs, particles and the surface all fade alike.
        com.stonebreak.config.Settings settings = com.stonebreak.config.Settings.getInstance();
        frame.fogStart = 0f;
        frame.fogEnd = 0f;
        frame.fogColor = frame.cameraUnderwater ? UnderwaterFog.COLOR : frame.clearFogColor;
        if (!frame.cameraUnderwater && settings.getLodEnabled() && settings.getLodDistance() > 0) {
            frame.fogStart = settings.getRenderDistance() * (float) WorldConfiguration.CHUNK_SIZE;
            frame.fogEnd = horizonDistance(settings);
        }
        // ONE fog block for every pass of the frame (the engine's fog model): the height haze, the rain
        // and snow, the far dissolve and the sky it fades into (the evening gold on the sun's side, the
        // Earth's shadow opposite, the sun's aureole). Before the sky: its veil reads the block.
        atmosphereFog.update(frame.player.getRenderPosition(new Vector3f()), (float) frame.cameraPos.y, frame.cameraUnderwater,
                frame.clearFogColor, frame.fogStart, frame.fogEnd, frame.sky, frame.sunDirection, frame.horizonGold, frame.sunsetCoverage,
                frame.earthShadow, frame.earthShadowHeight, frame.twilightBand, frame.sunAureole,
                precipitationFog.density(), PrecipitationFog.DEPTH, precipitationFog.color(),
                AtmosphereLook.hazeScale(frame.sky, weatherEffects.storminess()));
        // Near rain and snow drops for the FX pass (drawn with the other particles, before the water).
        if (bench != null) bench.begin(PrecipitationBench.Section.SPAWN);
        precipitationFx.update(frame.world, frame.weather, frame.cameraPos, frame.totalTime, frame.cameraUnderwater);
        if (bench != null) bench.end(PrecipitationBench.Section.SPAWN);
    }

    private void drawSky() {
        PrecipitationBench bench = PrecipitationBench.get();
        if (frame.cameraUnderwater) {
            // Fog alone cannot hide the horizon, because it only tints pixels
            // something was drawn to. The sky gradient and the sun disc are
            // drawn at full brightness and never fogged, and wherever no chunk
            // has loaded there is no fragment at all — so in a deep ocean the
            // far water ends in a bright band of sky exactly where visibility
            // is supposed to have run out. Skip the sky and fill the frame with
            // the colour the fog saturates to, so "further than 20 blocks" and
            // "nothing rendered there" are the same colour.
            float[] previousClear = new float[4];
            glGetFloatv(GL_COLOR_CLEAR_VALUE, previousClear);
            glClearColor(UnderwaterFog.COLOR.x, UnderwaterFog.COLOR.y, UnderwaterFog.COLOR.z, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT);
            // Put back whatever the clear colour was — FrameRenderer clears
            // with it before this method is reached, and the next frame may be
            // above water.
            glClearColor(previousClear[0], previousClear[1], previousClear[2], previousClear[3]);
        } else {
            // Render sky first (before world geometry for proper depth testing)
            // The engine sky takes the WORLD camera position and rebases it itself (RenderOrigin.toRender):
            // handing it the render position subtracted the origin twice, so once the origin was ~1000 blocks
            // from zero the sky cube (camera + 1000) no longer surrounded the camera and the sky beyond it
            // stayed the black clear colour - a black sector toward +X/+Z (or -X/-Z) far from spawn.
            // Float world X/Z keep the cube around the camera out to ~2^33 blocks (float ulp < its 1000-block
            // half size); beyond that the engine needs a render-space overload (doc: engine note).
            if (bench != null) bench.begin(PrecipitationBench.Section.SKY);
            skyRenderer.renderSky(projectionMatrix, frame.player.getViewMatrix(),
                    new Vector3f((float) frame.cameraPos.x, (float) frame.cameraPos.y, (float) frame.cameraPos.z), frame.skyParams);
            precipitationFog.renderSky();
            if (bench != null) bench.end(PrecipitationBench.Section.SKY);
        }
    }

    /** With ambient occlusion on, the terrain also writes its ambient light for the post stack. */
    private boolean ambientOcclusion() {
        return postPipeline != null && postPipeline.isAmbientOcclusionActive();
    }

    /** Opaque terrain: the visible cubes, then the proxies for what is missing. */
    private void drawTerrain() {
        PrecipitationBench bench = PrecipitationBench.get();
        shaderProgram.bind();
        setupWorldUniforms(frame.player);
        // Block textures stay bound for the passes after this one.
        bindTextureAtlas();

        // The camera's cube set: visibility-graph walk inside the frustum (+ the missing cubes it reached).
        cullCubes(frame.world, frame.player);

        // Render opaque pass (atlas + stamps of the visible cubes), then the proxies for what is missing.
        // With ambient occlusion on, the terrain also writes its ambient light (world.frag, location 1)
        // for the post stack, which takes the occluded share out once the opaque terrain is down.
        boolean ambientOcclusion = ambientOcclusion();
        if (bench != null) bench.begin(PrecipitationBench.Section.OPAQUE);
        if (ambientOcclusion) {
            postPipeline.beginAmbientCapture();
            shaderProgram.setUniform("u_ambientCapture", true);
        }
        try {
            renderOpaquePass();
        } finally {
            if (ambientOcclusion) {
                shaderProgram.setUniform("u_ambientCapture", false);
                postPipeline.endAmbientCapture();
            }
        }
        if (bench != null) bench.end(PrecipitationBench.Section.OPAQUE);
        proxyRenderer.render(cubeVisibility,
                com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance(),
                projectionMatrix, frame.player.getViewMatrix(), frame.fogColor);
        shaderProgram.bind();
        publishTerrainStats();
    }

    private void drawLod() {
        PrecipitationBench bench = PrecipitationBench.get();
        shaderProgram.bind();
        // Render distant-terrain LOD between detail opaque and SBO; shares shader/atlas state.
        // frustumCuller was updated for this frame's camera by the terrain pass —
        // the LOD pass reuses those planes, so keep this call after it. Surviving nodes'
        // water sheets are collected for the dedicated water pass below.
        frame.world.ensureFastLodManager(blockTextureArray);
        int lodPlayerCx = (int) Math.floor(frame.player.getPosition().x / WorldConfiguration.CHUNK_SIZE);
        int lodPlayerCz = (int) Math.floor(frame.player.getPosition().z / WorldConfiguration.CHUNK_SIZE);
        reusableLodWater.clear();
        if (lodRegionBatcher == null
                && com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            lodRegionBatcher = new com.stonebreak.rendering.gameWorld.fastlod.FastLodRegionBatcher();
        }
        // Octree LOD (cv_lod): ticked here on the owner thread after the stream tick; FastLOD then draws only
        // the FALLBACK footprints it hands back, the octree nodes draw right after.
        org.joml.Vector3d lodEye = frame.player.getCamera().getPosition();
        if (bench != null) bench.begin(PrecipitationBench.Section.LOD_TICK);
        octreeLodRenderer.update(frame.world, frame.world.getFastLodManager(), lodEye.x, lodEye.y, lodEye.z);
        if (bench != null) bench.end(PrecipitationBench.Section.LOD_TICK);
        // Dev: -Dstonebreak.octreeLod.noFallback=true hides FastLOD (octree nodes + detail only, smoke checks).
        if (bench != null) bench.begin(PrecipitationBench.Section.FASTLOD);
        frame.lodStamp = OCTREE_ONLY ? 0 : lodRenderPass.render(shaderProgram, frame.world.getFastLodManager(),
                lodPlayerCx, lodPlayerCz,
                frustumCuller, this::lodColumnCovered, lodRegionBatcher, reusableLodWater,
                octreeLodRenderer.octree());
        if (bench != null) bench.end(PrecipitationBench.Section.FASTLOD);
        if (bench != null) bench.begin(PrecipitationBench.Section.OCTREE);
        octreeLodRenderer.drawTerrain(shaderProgram, cameraViewProj);
        if (bench != null) bench.end(PrecipitationBench.Section.OCTREE);
    }

    /** Mobs, animated blocks and opaque drops: all of them fog themselves. */
    private void drawEntities() {
        shaderProgram.bind();
        groundFog.applyTo(shaderProgram);
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.begin(PrecipitationBench.Section.ENTITIES);
        renderEntities(frame.player);

        // Animated blocks (doors etc.) draw entity-style right after the mobs:
        // they depth-sort against opaque terrain and water still blends over them.
        renderAnimatedBlocks(frame.world, frame.player, frame.totalTime);

        // Opaque drops write depth, so the water occludes them properly.
        renderOpaqueDrops(frame.player);
        if (bench != null) bench.end(PrecipitationBench.Section.ENTITIES);
    }

    private void drawLightning(FrameGraph.Pass pass) {
        PrecipitationBench bench = PrecipitationBench.get();
        // The section covers the bolts and the clouds: drawClouds ends it.
        if (bench != null) bench.begin(PrecipitationBench.Section.CLOUDS);
        if (!lightningRenderer.render(projectionMatrix, frame.player.getViewMatrix(), frame.cameraPos)) {
            pass.wrote(FrameGraph.NONE);
        }
    }

    private void drawClouds(FrameGraph.Pass pass) {
        cloudRenderer.render(pass, projectionMatrix, frame.player.getViewMatrix(),
                frame.player.getRenderPosition(new Vector3f()), frame.sky, frame.skyColor, frame.clearFogColor,
                Game.getTimeOfDay() != null ? com.stonebreak.rendering.lighting.SceneLight.steadyAmbient()
                        : frame.ambientLight,
                lightningRenderer.flashes(), precipitationFog, groundFog, frame.weatherReach,
                frame.world.getConfig().getLodQuality());
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.end(PrecipitationBench.Section.CLOUDS);
    }

    /**
     * Transparent drops, then the crack overlay. ORDER MATTERS: the crack overlay samples a 2D texture through the
     * world shader and needs {@link #useFlatTextures} first (drops manage their own texture state).
     */
    private void drawOverlays() {
        shaderProgram.bind();
        renderTransparentDrops(frame.player);
        useFlatTextures();
        renderWorldOverlays(frame.player);
    }

    private void drawParticlesBehind(FrameGraph.Pass pass) {
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.begin(PrecipitationBench.Section.FX_BEHIND);
        particlePass.drawBehind(pass, frame.player, projectionMatrix, frame.ambientLight, frame.cameraUnderwater,
                frame.fogColor, frame.fogStart, frame.fogEnd, waterSurface.y());
        if (bench != null) bench.end(PrecipitationBench.Section.FX_BEHIND);
    }

    /** Every cube's water mesh with the water shader, in the back-to-front order the terrain pass sorted. */
    private void drawWater(FrameGraph.Pass pass) {
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.begin(PrecipitationBench.Section.WATER);
        waterRenderer.render(pass, cubeVisibility.waterBackToFront(), projectionMatrix, frame.player.getViewMatrix(),
                frame.cameraPos, frame.totalTime, frame.keyDirection, frame.ambientLight,
                // Waves + flow scroll; also the LOD sea-sheet drift.
                com.stonebreak.config.Settings.getInstance().getWaterShaderEnabled(),
                frame.skyColor, frame.clearFogColor, frame.fogColor, frame.fogStart, frame.fogEnd,
                frame.cameraUnderwater, reusableLodWater, lodRegionBatcher, frame.lodStamp, cloudRenderer.uniforms(),
                cloudRenderer, precipitationFog, groundFog);
        if (bench != null) bench.end(PrecipitationBench.Section.WATER);
    }

    private void drawParticlesFront() {
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.begin(PrecipitationBench.Section.FX_FRONT);
        particlePass.drawFront();
        if (bench != null) bench.end(PrecipitationBench.Section.FX_FRONT);
    }

    private void drawPrecipitation() {
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench != null) bench.begin(PrecipitationBench.Section.LANES);
        precipitationRenderer.render(frame.world, cloudRenderer, precipitationFog, projectionMatrix,
                frame.player.getViewMatrix(), frame.cameraPos, frame.totalTime, frame.ambientLight,
                weatherEffects.snow(), !precipitationFx.active());
        if (bench != null) bench.end(PrecipitationBench.Section.LANES);
    }

    private void drawTranslucentAboveWater() {
        shaderProgram.bind();
        shaderProgram.setUniform("u_useTextureArray", true);
        renderTranslucentSolids(false);
        useFlatTextures();
    }

    private void drawUnderwater(FrameGraph.Pass pass) {
        underwaterRenderer.render(pass, projectionMatrix, frame.player.getViewMatrix(), frame.cameraPos,
                waterSurface.y(), frame.totalTime, frame.keyDirection, frame.ambientLight, shadowMapRenderer,
                cloudRenderer.uniforms(), cloudShadowCache);
    }

    /** The world draws are done (the bench's frame ends before the post stack). */
    private void endBenchFrame() {
        PrecipitationBench bench = PrecipitationBench.get();
        if (bench == null || !frame.inWorld()) return;
        var gpu = particlePass.renderer().gpu();
        bench.endFrame(precipitationFx.active() ? "particles" + (gpu != null ? "-gpu" : "-cpu") : "lanes",
                precipitationFx.spawnedLastFrame(),
                particlePass.runtime().liveParticles() + (gpu != null ? gpu.lastAlive() : 0));
    }

    /**
     * The eye's height above sea level in kilometres (a block is a metre), for the
     * atmosphere: never below the sea, which is the planet's surface.
     */
    private static float viewAltitudeKm(Player player) {
        double above = player.getCamera().getPosition().y - WorldConfiguration.SEA_LEVEL;
        return (float) Math.max(above, 0.0) / 1000f;
    }

    /**
     * How much of the sky's light reaches the eye at each pixel through this
     * frame's cloud and rain (alpha), for screen-space effects such as god rays;
     * 0 when nothing veils the sky. Call after {@link #renderWorld}.
     */
    public int skyTransmittanceTexture(Player player) {
        int clouds = cloudRenderer.transmittanceTexture();
        return precipitationFog.sunVisibility(clouds);
    }

    /**
     * Clear any pending OpenGL errors from previous operations.
     */
    private void clearPendingGLErrors() {
        int pendingError;
        while ((pendingError = glGetError()) != GL_NO_ERROR) {
            String errorString = switch (pendingError) {
                case 0x0500 -> "GL_INVALID_ENUM";
                case 0x0501 -> "GL_INVALID_VALUE";
                case 0x0502 -> "GL_INVALID_OPERATION";
                case 0x0503 -> "GL_STACK_OVERFLOW";
                case 0x0504 -> "GL_STACK_UNDERFLOW";
                case 0x0505 -> "GL_OUT_OF_MEMORY";
                case 0x0506 -> "GL_INVALID_FRAMEBUFFER_OPERATION";
                default -> "UNKNOWN_ERROR_" + Integer.toHexString(pendingError);
            };
            System.err.println("PENDING OPENGL ERROR: " + errorString + " (0x" + Integer.toHexString(pendingError) + ") from previous operation");
        }
    }
    
    /**
     * Blocks to the edge of the drawn terrain: the native ring plus the LOD
     * ring when LOD is on. The atmospheric fog is opaque there, and the
     * weather ends there too.
     */
    private static float horizonDistance(com.stonebreak.config.Settings settings) {
        int chunks = settings.getRenderDistance() + (settings.getLodEnabled() ? settings.getLodDistance() : 0);
        return chunks * (float) WorldConfiguration.CHUNK_SIZE;
    }

    /**
     * Set up common uniforms for world rendering.
     */
    private void setupWorldUniforms(Player player) {
        shaderProgram.setUniform("projectionMatrix", projectionMatrix);
        shaderProgram.setUniform("viewMatrix", player.getViewMatrix());
        shaderProgram.setUniform("modelMatrix", new Matrix4f()); // Identity for world chunks
        shaderProgram.setUniform("texture_sampler", 0);
        shaderProgram.setUniform("block_sampler", 1); // Keep the array sampler off unit 0
        shaderProgram.setUniform("u_useSolidColor", false); // World objects are textured
        shaderProgram.setUniform("u_isText", false);        // World objects are not text
        shaderProgram.setUniform("u_isUIElement", false);   // World objects are not UI elements
        shaderProgram.setUniform("u_transformUVsForItem", false); // Chunks use tile-local UVs directly
        // World chunks/SBO geometry sample the block texture array (unit 1).
        shaderProgram.setUniform("u_useTextureArray", true);

        // Set lighting uniforms from TimeOfDay system
        com.stonebreak.world.TimeOfDay timeOfDay = Game.getTimeOfDay();
        if (timeOfDay != null) {
            shaderProgram.setUniform("u_ambientLight", com.stonebreak.rendering.lighting.SceneLight.ambient());
            shaderProgram.setUniform("u_sunDirection", com.stonebreak.rendering.lighting.SceneLight.keyDirection());
            shaderProgram.setUniform("u_keyLight", com.stonebreak.rendering.lighting.SceneLight.keyLight());
            shaderProgram.setUniform("u_debugShade", DEBUG_SHADE);
        } else {
            // Fallback to default lighting if TimeOfDay not initialized
            shaderProgram.setUniform("u_ambientLight", 1.0f);
            shaderProgram.setUniform("u_sunDirection", new Vector3f(0.5f, 1.0f, 0.3f).normalize());
            shaderProgram.setUniform("u_keyLight", new Vector3f(1f));
        }

        // Set view position for specular lighting calculations. Render space —
        // it is differenced against fragPos, which the mesh origin buffers put
        // in render space too.
        shaderProgram.setUniform("u_viewPos", player.getRenderPosition(new Vector3f()));

        // Dynamic point lights (torches) for this frame.
        com.stonebreak.rendering.lighting.DynamicLights.applyTo(shaderProgram);

        // Cascaded sun-shadow sampling state (binds the map on its own unit;
        // disables sampling when the pass was skipped — night, setting off).
        shadowMapRenderer.applyToShader(shaderProgram);
        // Cloud shadows (sunlight dimmed by the cloud above, Beer-Lambert).
        cloudRenderer.uniforms().applyTo(shaderProgram);
        cloudShadowCache.applyTo(shaderProgram);
        CloudsInFront.bindSampler(shaderProgram);
        shaderProgram.setBool("u_cloudsInFront", false);

        // Reset underwater fog uniforms for world rendering (blocks/chunks don't use fog)
        shaderProgram.setUniform("u_cameraPos", new Vector3f(0, 0, 0));
        shaderProgram.setUniform("u_underwaterFogDensity", 0.0f);
        shaderProgram.setUniform("u_underwaterFogColor", new Vector3f(0, 0, 0));

        // Distance fog, height haze, rain and snow: the engine's fog block (atmosphereFog), not uniforms.
        // The Shade's ground fog: the opaque passes leave it to its screen pass.
        com.stonebreak.rendering.gameWorld.fog.GroundFog.applyDisabled(shaderProgram);
    }
    
    /**
     * Bind the texture atlas for world rendering.
     */
    private void bindTextureAtlas() {
        // Block texture array on unit 1 — world/voxel geometry samples this.
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        blockTextureArray.bind();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /**
     * Whether detail cubes of non-READY columns stay hidden this frame: only while the FastLOD ring is on
     * to draw those columns instead ({@code -Dstonebreak.lodHandover=off} always draws every resident cube).
     */
    private static boolean lodHandoverActive(World world) {
        if ("off".equalsIgnoreCase(System.getProperty("stonebreak.lodHandover", "on"))) {
            return false;
        }
        com.stonebreak.config.Settings settings = com.stonebreak.config.Settings.getInstance();
        return world.isRenderOnly() && settings.getLodEnabled() && settings.getLodDistance() > 0
                && world.getFastLodManager() != null;
    }

    /** FastLOD node test: the native detail of this 16-block LOD column is drawn (its cube column READY). */
    private boolean lodColumnCovered(int chunkX16, int chunkZ16) {
        if (!com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            return false;
        }
        return com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance()
                .isColumnReady(chunkX16 >> 1, chunkZ16 >> 1);
    }

    /**
     * This frame's camera cube set: the frustum (for the LOD pass and debug) plus the visibility-graph walk
     * from the camera cube ({@link CubeVisibility}), which also lists the visible missing cubes.
     */
    private void cullCubes(World world, Player player) {
        frustumCuller.update(projectionMatrix, player.getViewMatrix());
        projectionMatrix.mul(player.getViewMatrix(), cameraViewProj);
        if (!com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            return;
        }
        org.joml.Vector3d cam = player.getCamera().getPosition();
        cubeVisibility.update(world, com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance(),
                cameraViewProj, cam.x, cam.y, cam.z, world.getConfig().getHorizontalRenderRadiusBlocks());
    }

    private void publishTerrainStats() {
        if (!com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            return;
        }
        var regions = com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance();
        TerrainRenderStats.publish(new TerrainRenderStats.Snapshot(regions.residentCubes(),
                cubeVisibility.visible().size(), cubeVisibility.walkFrame(), cubeVisibility.missingCount(),
                cubeVisibility.missingTotal(), proxyRenderer.lastDrawn(), cubeVisibility.lastWalkNanos(),
                regions.hiddenByHandover(), regions.handover(), cubeVisibility.walkActive()));
    }

    /** Proxies drawn last frame (F3). */
    public int proxiesDrawn() {
        return proxyRenderer.lastDrawn();
    }

    /**
     * Back-face culling for opaque cube quads in the opaque pass (see
     * {@code u_cullBackQuads} in world.vert). {@code -Dstonebreak.backfaceCull=false}
     * turns it off for A/B comparisons.
     */
    private static final boolean BACKFACE_CULL =
        !"false".equalsIgnoreCase(System.getProperty("stonebreak.backfaceCull"));

    /**
     * Opaque pass: atlas (opaque + cutout QUAD16) and stamp (COMPACT20) geometry of every enabled cube - the
     * enable bits carry the column handover and this frame's visibility walk; GPU cull on GL 4.3, CPU
     * multidraw otherwise. Opaque cube faces that point away from the camera are dropped. Scoped to this
     * pass only: the same shader draws items, entities and LOD, which must not be culled.
     */
    private void renderOpaquePass() {
        shaderProgram.setUniform("u_cullBackQuads", BACKFACE_CULL);
        try {
            drawOpaqueAtlas();
        } finally {
            shaderProgram.setUniform("u_cullBackQuads", false);
        }
    }

    private void drawOpaqueAtlas() {
        shaderProgram.setUniform("u_renderPass", 0); // 0 for opaque/non-water pass
        glDepthMask(true);  // Enable depth writing for opaque objects
        glDisable(GL_BLEND); // Opaque objects typically don't need blending
        if (!com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            return;
        }
        var regionRenderer = com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance();
        regionRenderer.prepareCameraPass(cubeVisibility.walkFrame());
        // Hi-Z two-phase on the GPU path: the pyramid is built from this terrain depth inside the call, before
        // proxies, LOD or the first-person arm (depth-range tricks) write depth. -Dopenmason.hiz=off disables.
        regionRenderer.drawCameraSolid(cameraViewProj);
    }

    private static int debugOpaquePassCount = 0;


    /**
     * Translucent solids (ice, glass), composited behind the cloud in front of
     * them: blended over the clouds they would paint over that cloud.
     */
    private void renderTranslucentSolids(boolean cameraUnderwater) {
        shaderProgram.bind();
        CloudsInFront.Bindings previousCloudTexture = CloudsInFront.enable(
                shaderProgram, cameraUnderwater ? null : cloudRenderer);
        renderTransparentPass();
        shaderProgram.bind();
        CloudsInFront.disable(shaderProgram, previousCloudTexture);
    }

    /**
     * Render transparent pass (translucent solids) over the chunks
     * {@link CubeVisibility#translucentBackToFront} ordered this frame.
     */
    private void renderTransparentPass() {
        shaderProgram.bind(); // re-bind in case entity rendering left a different shader active
        shaderProgram.setUniform("u_renderPass", 1); // 1 for transparent pass
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        // Translucent solids (ice, glass) only, depth-write ON so they occlude any farther translucent
        // surface. Only cubes whose mesh holds translucent quads, farthest first (region granularity).
        glDepthMask(true);
        if (com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance()
                .drawCubes(cubeVisibility.translucentBackToFront(),
                    com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.LAYER_TRANSLUCENT);
        }
    }

    /** The world shader back to 2D textures, which the passes after the terrain (overlays, effects) sample. */
    private void useFlatTextures() {
        shaderProgram.setUniform("u_useTextureArray", false);
    }

    /**
     * Render world-specific overlays like block crack effects.
     */
    private void renderWorldOverlays(Player player) {
        // Render block crack overlay if breaking a block
        blockRenderer.renderBlockCrackOverlay(player, shaderProgram, projectionMatrix);
    }
    
    /**
     * Render player arm (first-person) or full body (third-person) in appropriate game states.
     */
    private void renderPlayerArm(Player player) {
        GameState currentState = Game.getInstance().getState();
        // PAUSED included: the pause menu draws over a live view of the world (the HUD stays
        // too, see FrameRenderer.HUD_STATES), so the arm/body must not vanish behind it.
        boolean activeState = currentState == GameState.PLAYING
                || currentState == GameState.PAUSED
                || currentState == GameState.INVENTORY_UI
                || currentState == GameState.CHARACTER_SHEET_UI
                || currentState == GameState.RECIPE_BOOK_UI
                || currentState == GameState.WORKBENCH_UI
                || currentState == GameState.FURNACE_UI
                || currentState == GameState.CHEST_UI
                || currentState == GameState.RUNES_UI;
        if (isMenuPreview()) {
            renderPreviewBody(player);
            return;
        }
        if (!activeState) return;

        if (player.isThirdPerson()) {
            // Render the full body model instead of the first-person arm.
            if (entityRenderer != null) {
                World world = Game.getWorld();
                org.joml.Vector3d cameraPos = player.getCamera().getPosition();
                entityRenderer.renderLocalPlayer(player, player.getViewMatrix(), projectionMatrix, world, cameraPos);
            }
        } else if (!armHiddenWithHud(currentState)) {
            renderFirstPersonBody(player);
        }
    }

    /**
     * Poses the local player's first person for this frame (#462), or marks it stale (third person, dead).
     */
    private void updateFirstPersonPose(Player player) {
        if (player == null) return;
        com.stonebreak.player.animation.FirstPersonPose pose = player.firstPersonPose();
        if (pose == null) return;
        if (player.isThirdPerson() || player.isDead() || isMenuPreview()) {
            pose.invalidate();
            return;
        }
        pose.update(player.getBodyAnimator(), player.getViewMatrix(), projectionMatrix);
    }

    /**
     * First person from the player's own body (#462): its arms (the body's {@code fp_*} view layer) and the held
     * object on the first-person grip, both through the first-person lens. Nothing when there is no first-person pose
     * this frame.
     */
    private void renderFirstPersonBody(Player player) {
        com.stonebreak.player.animation.FirstPersonPose pose = player.activeFirstPersonPose();
        if (pose == null || entityRenderer == null) return;
        World world = Game.getWorld();
        org.joml.Vector3d cameraPos = player.getCamera().getPosition();
        entityRenderer.renderFirstPersonBody(pose, player.getViewMatrix(), world, cameraPos);
        // FX in the hand (a cast's gust on the palm) over the arms, through their lens.
        particlePass.drawFirstPerson(player, player.getViewMatrix(),
                pose.trueToDrawn(player.getViewMatrix(), firstPersonFxProjection));
        org.joml.Matrix4f frame = com.stonebreak.rendering.models.entities.HeldItemFrames.firstPerson(player,
                new org.joml.Matrix4f());
        if (frame != null && dropRenderer != null) {
            com.stonebreak.items.ItemStack stack = player.getHeldStack();
            String state = player.getHeldItem() == com.stonebreak.items.ItemType.BOW
                    ? player.getBowSboState() : stack != null ? stack.getState() : null;
            dropRenderer.renderHeldItems(java.util.List.of(new DropRenderer.HeldDraw(player.getHeldItem(), state, frame)),
                    shaderProgram, pose.projection(), player.getViewMatrix(), cameraPos);
        }
    }

    /** Closer than this to the eye, the main menu preview's camera would see inside the head. */
    private static final float PREVIEW_BODY_MIN_EYE_DISTANCE = 0.6f;

    /**
     * The main menu's preview of the last-played world: its camera orbits the player, so the whole
     * body is drawn, until Resume brings the camera into the eye.
     */
    private void renderPreviewBody(Player player) {
        if (entityRenderer == null || !previewBodyVisible(player)) {
            return;
        }
        org.joml.Vector3d cameraPos = player.getCamera().getPosition();
        entityRenderer.renderLocalPlayer(player, player.getViewMatrix(), projectionMatrix, Game.getWorld(), cameraPos);
    }

    /** The main menu shows the last-played world's preview (its player's body is drawn whatever the perspective). */
    private static boolean isMenuPreview() {
        return Game.getInstance().getState() == GameState.MAIN_MENU
                && com.stonebreak.network.MultiplayerSession.isPreview();
    }

    /** The preview's camera is clear of the player's head (Resume flies it into the eye). */
    private static boolean previewBodyVisible(Player player) {
        org.joml.Vector3d cameraPos = player.getCamera().getPosition();
        org.joml.Vector3d feet = player.getPosition();
        float dx = (float) (cameraPos.x - feet.x);
        float dy = (float) (cameraPos.y - (feet.y + com.stonebreak.player.PlayerCharacter.get().eyeHeight()));
        float dz = (float) (cameraPos.z - feet.z);
        return dx * dx + dy * dy + dz * dz >= PREVIEW_BODY_MIN_EYE_DISTANCE * PREVIEW_BODY_MIN_EYE_DISTANCE;
    }

    /**
     * F1 hid the HUD and the "Hide Arm With HUD" setting is on. Mirrors FrameRenderer's rule: the
     * HUD only hides while PLAYING, so the arm stays behind the pause menu and in-game screens.
     */
    private static boolean armHiddenWithHud(GameState state) {
        return state == GameState.PLAYING && Game.isHudHidden()
                && com.stonebreak.config.Settings.getInstance().getHideArmWithHud();
    }

    /**
     * Collect drop entities and remote players from the entity manager.
     */
    private void collectDrops(java.util.List<com.stonebreak.mobs.entities.Entity> drops,
                              java.util.List<com.stonebreak.mobs.entities.RemotePlayer> remotePlayers) {
        com.stonebreak.mobs.entities.EntityManager entityManager = Game.getEntityManager();
        if (entityManager == null) return;

        World world = Game.getWorld();
        for (com.stonebreak.mobs.entities.Entity entity : entityManager.getAllEntities()) {
            if (!entity.isAlive()) continue;
            // Same not-yet-streamed-chunk cull as the entity pass — a drop or a remote
            // player's held item must not float in the void either.
            if (!com.stonebreak.rendering.models.entities.EntityRenderer.isInRenderableChunk(entity, world)) continue;
            if (isDropEntity(entity)) {
                drops.add(entity);
            } else if (entity instanceof com.stonebreak.mobs.entities.RemotePlayer rp) {
                remotePlayers.add(rp);
            }
        }
    }

    /**
     * The held objects drawn on grip sockets this frame (#458): other players' and decoys', and the local player's in
     * third person and on the main menu's preview body (in first person its held object is drawn with the
     * first-person arms, #462).
     */
    private static java.util.List<DropRenderer.HeldDraw> heldDraws(Player player,
            java.util.List<com.stonebreak.mobs.entities.RemotePlayer> remotePlayers) {
        java.util.List<DropRenderer.HeldDraw> draws = new java.util.ArrayList<>();
        for (com.stonebreak.mobs.entities.RemotePlayer rp : remotePlayers) {
            org.joml.Matrix4f frame = com.stonebreak.rendering.models.entities.HeldItemFrames.of(rp,
                    new org.joml.Matrix4f());
            if (frame != null) draws.add(new DropRenderer.HeldDraw(rp.getHeldItem(), rp.heldItemState(), frame));
        }
        boolean bodyDrawn = player != null && (isMenuPreview() ? previewBodyVisible(player)
                : player.isThirdPerson() && !player.isDead());
        if (bodyDrawn) {
            org.joml.Matrix4f frame = com.stonebreak.rendering.models.entities.HeldItemFrames.of(player,
                    new org.joml.Matrix4f());
            if (frame != null) {
                com.stonebreak.items.ItemStack stack = player.getHeldStack();
                String state = player.getHeldItem() == com.stonebreak.items.ItemType.BOW
                        ? player.getBowSboState() : stack != null ? stack.getState() : null;
                draws.add(new DropRenderer.HeldDraw(player.getHeldItem(), state, frame));
            }
        }
        return draws;
    }

    /**
     * Render opaque block/item drops before the transparent water pass.
     * Writing depth here allows water to occlude drops behind it.
     */
    private void renderOpaqueDrops(Player player) {
        com.stonebreak.mobs.entities.EntityManager entityManager = Game.getEntityManager();
        if (entityManager == null || dropRenderer == null) return;

        java.util.List<com.stonebreak.mobs.entities.Entity> drops = new java.util.ArrayList<>();
        java.util.List<com.stonebreak.mobs.entities.RemotePlayer> remotePlayers = new java.util.ArrayList<>();
        collectDrops(drops, remotePlayers);

        World world = Game.getWorld();
        org.joml.Vector3d cameraPos = player.getCamera().getPosition();

        if (!drops.isEmpty()) {
            dropRenderer.renderOpaqueDrops(drops, shaderProgram, projectionMatrix, player.getViewMatrix(), world, cameraPos);
        }
        java.util.List<DropRenderer.HeldDraw> held = heldDraws(player, remotePlayers);
        if (!held.isEmpty()) {
            dropRenderer.renderHeldItems(held, shaderProgram, projectionMatrix, player.getViewMatrix(), cameraPos);
        }
        if (entityRenderer != null) {
            entityRenderer.queueMeatRackItems(world, cameraPos);
            entityRenderer.queueCampfireFood(world, cameraPos);
            dropRenderer.renderSocketItems(entityRenderer.socketItems(), shaderProgram, projectionMatrix,
                    player.getViewMatrix(), cameraPos);
        }
    }

    /**
     * Render transparent block drops after the transparent water pass.
     */
    private void renderTransparentDrops(Player player) {
        com.stonebreak.mobs.entities.EntityManager entityManager = Game.getEntityManager();
        if (entityManager == null || dropRenderer == null) return;

        java.util.List<com.stonebreak.mobs.entities.Entity> drops = new java.util.ArrayList<>();
        collectDrops(drops, new java.util.ArrayList<>());

        World world = Game.getWorld();
        org.joml.Vector3d cameraPos = player.getCamera().getPosition();

        if (!drops.isEmpty()) {
            dropRenderer.renderTransparentDrops(drops, shaderProgram, projectionMatrix, player.getViewMatrix(), world, cameraPos);
        }
    }

    /**
     * Helper method to check if an entity is a drop entity.
     * This would need to be updated when actual drop entity classes are implemented.
     */
    private boolean isDropEntity(com.stonebreak.mobs.entities.Entity entity) {
        return entity instanceof com.stonebreak.mobs.entities.BlockDrop ||
               entity instanceof com.stonebreak.mobs.entities.ItemDrop;
    }

    /** Blocks whose model plays a clip (doors, torches, campfires): drawn per frame, like entities. */
    private void renderAnimatedBlocks(World world, Player player, float totalTime) {
        if (animatedBlockRenderer != null) {
            animatedBlockRenderer.render(world, player.getViewMatrix(), projectionMatrix,
                    player.getCamera().getPosition(), totalTime);
        }
    }

    /**
     * Render all entities using the entity sub-renderer.
     */
    private void renderEntities(Player player) {
        com.stonebreak.mobs.entities.EntityManager entityManager = Game.getEntityManager();
        // Socket items are drained by the drop pass; a frame that skips it must not let them pile up.
        if (entityRenderer != null) entityRenderer.socketItems().clear();

        if (entityManager != null && entityRenderer != null) {
            World world = Game.getWorld();
            // Get camera position (at eye level, not feet)
            org.joml.Vector3d cameraPos = player.getCamera().getPosition();

            // Get all entities and render them using the sub-renderer with underwater fog support
            for (com.stonebreak.mobs.entities.Entity entity : entityManager.getAllEntities()) {
                // Exclude drops (rendered separately) and fire bolts (rendered
                // after the transparent water pass so they draw over water).
                if (entity.isAlive() && !isDropEntity(entity)
                        && entity.getType() != com.stonebreak.mobs.entities.EntityType.FIRE_BOLT) {
                    entityRenderer.renderEntity(entity, player.getViewMatrix(), projectionMatrix, world, cameraPos);
                }
            }
        }

        // Draw fishing line from the held rod's tip to the active bobber. The
        // rod tip is computed from the rod's actual render transform so the line
        // stays physically attached to the rod.
        com.stonebreak.mobs.entities.FishingBobber bobber = player.getActiveBobber();
        if (bobber != null && bobber.isAlive()) {
            org.joml.Vector3f rodTip = bodyRodTip(player);
            if (rodTip != null) {
                org.joml.Vector3f bobberTop = new org.joml.Vector3f(bobber.getPosition())
                        .add(0, 0.1f + bobber.getBobOffset(), 0);
                fishingLineRenderer.render(rodTip, bobberTop, player.getViewMatrix());
            }
        }
    }
    
    /**
     * The rod's {@code tip} point on the body's grip socket (#458/#459) - in first person on the first-person hand
     * (#462) - or null before the body is posed.
     */
    private static org.joml.Vector3f bodyRodTip(Player player) {
        org.joml.Vector3d world = com.stonebreak.rendering.models.entities.HeldItemFrames.viewedPoint(player,
                com.stonebreak.rendering.models.entities.HeldItemFrames.TIP, new org.joml.Vector3d());
        return world == null ? null : new org.joml.Vector3f((float) world.x, (float) world.y, (float) world.z);
    }

    private static int debugRenderWorldCount = 0;

    /**
     * Checks for OpenGL errors and logs them with the pass they came from.
     */
    private void checkGLError(String pass) {
        int error = glGetError();
        if (error != GL_NO_ERROR) {
            String errorString = switch (error) {
                case 0x0500 -> "GL_INVALID_ENUM";
                case 0x0501 -> "GL_INVALID_VALUE";
                case 0x0502 -> "GL_INVALID_OPERATION";
                case 0x0503 -> "GL_STACK_OVERFLOW";
                case 0x0504 -> "GL_STACK_UNDERFLOW";
                case 0x0505 -> "GL_OUT_OF_MEMORY";
                case 0x0506 -> "GL_INVALID_FRAMEBUFFER_OPERATION";
                default -> "UNKNOWN_ERROR_" + Integer.toHexString(error);
            };
            
            System.err.println("WORLD RENDERER OPENGL ERROR: " + errorString + " (0x" + Integer.toHexString(error) + ") in pass: " + pass);
            
            // For critical errors, throw exception
            if (error == 0x0505) { // GL_OUT_OF_MEMORY
                throw new RuntimeException("OpenGL OUT OF MEMORY error in WorldRenderer, pass: " + pass);
            }
        }
    }
    
    /**
     * Clean up OpenGL resources used by the world renderer.
     */
    public void cleanup() {
        passes.close();
        battleRenderer.close();
        if (skyRenderer != null) {
            skyRenderer.cleanup();
        }
        precipitationFog.cleanup();
        atmosphereFog.cleanup();
        groundFog.cleanup();
        if (cloudRenderer != null) {
            cloudRenderer.cleanup();
        }
        if (precipitationRenderer != null) {
            precipitationRenderer.cleanup();
        }
        if (lightningRenderer != null) {
            lightningRenderer.cleanup();
        }
        torchShadowRenderer.close();
        torchIndirectLighting.close();
        if (shadowMapRenderer != null) {
            shadowMapRenderer.cleanup();
        }
        if (underwaterRenderer != null) {
            underwaterRenderer.cleanup();
        }
        if (waterRenderer != null) {
            waterRenderer.cleanup();
        }
        particlePass.close();
        proxyRenderer.cleanup();
        if (lodRegionBatcher != null) {
            lodRegionBatcher.cleanup();
        }
        octreeLodRenderer.cleanup();
        cloudShadowCache.cleanup();
    }
}
