package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.diagnostics.GpuMemoryTracker;
import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.frame.FrameGraph;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.volume.VolumeFrame;
import com.openmason.engine.rendering.volume.VolumeSettings;
import com.openmason.engine.rendering.volume.VolumeSources;
import com.stonebreak.rendering.gameWorld.fog.SunsetFog;
import com.stonebreak.rendering.gameWorld.fog.GroundFog;
import com.stonebreak.rendering.gameWorld.weather.PrecipitationFog;
import com.stonebreak.rendering.lighting.SkyLight;
import com.stonebreak.world.weather.ClientWeather;
import com.stonebreak.world.weather.CloudField;
import com.stonebreak.world.weather.CloudType;
import com.stonebreak.world.weather.MidDeck;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import static org.lwjgl.opengl.GL11.*;

/**
 * Volumetric clouds, sculpted from the {@link CloudField} with 3D noise
 * ({@link CloudNoise}) into flat-based, billowing shapes. Each frame:
 * <ol>
 *   <li>{@link #prepareFrame} patches the {@link CloudMap} around the camera and
 *       resolves this frame's {@link CloudUniforms} — before the world draws,
 *       because terrain and water read cloud shadows from them;</li>
 *   <li>{@link #render} (after the opaque world, before glass, ice and water)
 *       resolves the columns ({@link CloudSiteCache}) and runs the engine's
 *       volumetrics pass ({@link CendaRender.Volume}, Open Mason #112) over
 *       them: it bakes a few layers of the light volume the clouds are lit
 *       from, marches the clouds at half resolution, blends that into the
 *       reprojected history of earlier frames (the march's dither changes every
 *       frame, so its grain averages away), then composites the result over
 *       the scene.</li>
 * </ol>
 * What the clouds ARE is this game's: {@code clouds_module.glsl}, the module the
 * pass is built from, and the uniforms this class sets on its programs. The
 * march, the light volume, the accumulation and the GL state are the engine's.
 * Opacity follows Beer-Lambert like water: thin cloud lets the sky and sun
 * through, thick cloud hides them. There is no other draw path: without the
 * engine's native pass this class fails to construct.
 */
public final class CloudRenderer {

    /** The five units the engine pass binds its 2D textures on while it runs; their bindings are restored. */
    private static final int[] PASS_TEXTURE_UNITS = {11, 14, 19, 21, 22};

    /**
     * How fast the shape and detail noise rise through the clouds, blocks per
     * second of weather time: billows slowly boil up and dissolve, the detail
     * faster than the body, as in a time-lapse of real cumulus.
     */
    private static final double SHAPE_RISE_SPEED = 0.05;
    private static final double DETAIL_RISE_SPEED = 0.3;

    /**
     * Clouds are gone this far out (horizontally), inside the map's half-width
     * so no wrapped cell shows, or sooner, at the terrain's horizon...
     */
    private static final float FADE_END = CloudMap.PERIOD_BLOCKS * 0.45f;
    /** ...and thin out over this last share of that distance. */
    private static final float FADE_SHARE = 0.3f;
    /** The same two distances for the mid deck, which reaches past the terrain (see {@link MidDeck#FADE_END}). */
    private static final Vector2f MID_DECK_FADE = new Vector2f(MidDeck.FADE_END * (1f - FADE_SHARE), MidDeck.FADE_END);

    /** Must match the {@code u_flashes} array length in clouds_module.glsl. */
    private static final String[] FLASH_UNIFORMS = {"u_flashes[0]", "u_flashes[1]", "u_flashes[2]", "u_flashes[3]"};
    private static final Vector4f NO_FLASH = new Vector4f();

    private final CloudMap map = new CloudMap();
    private final WeatherMapTexture weatherMap = new WeatherMapTexture();
    private final TerrainMap terrainMap = new TerrainMap();
    private final CloudCellsTexture cells = new CloudCellsTexture();
    private final CloudNoiseTextures noise = new CloudNoiseTextures();
    private final CloudSiteCache siteCache = new CloudSiteCache();
    private final CloudUniforms uniforms = new CloudUniforms();
    private final CloudSunlightTexture sunlight = new CloudSunlightTexture();
    /**
     * The march variants of the engine pass, in the order it is built with (clouds_module.glsl's header): skies
     * with no inversion deck, with one, and with one while the sun crosses the horizon.
     */
    private static final int VARIANT_PLAIN = 0, VARIANT_DECK = 1, VARIANT_DECK_FLIP = 2;
    /**
     * How many of the half-resolution cloud pixels are marched a frame: 1 = all, 2 = one of every 2x2 block in
     * rotation, the rest carried by the reprojected history ({@code -Dstonebreak.clouds.interleave}).
     */
    private static final int INTERLEAVE = Integer.getInteger("stonebreak.clouds.interleave", 2);
    /** {@code -Dstonebreak.clouds.variant=<0|1|2>}: draws with that march variant whatever the sky (dev, timing). */
    private static final int FORCED_VARIANT = Integer.getInteger("stonebreak.clouds.variant", -1);
    /** Units the engine pass binds the light volume's cascades on. */
    private static final int LIGHT_VOLUME_TEXTURE_UNIT = CloudUniforms.LIGHT_VOLUME_TEXTURE_UNIT;
    /**
     * Blocks over which a cloud's shadow on other cloud fades (the light volume's reach). The march this replaced
     * reached about 130 blocks; the volume has no step limit, so a taller figure also lengthens the shadows.
     */
    private static final float LIGHT_REACH = Float.parseFloat(System.getProperty("stonebreak.clouds.lightReach", "160"));
    /** Blocks of cloud overhead that hide the sky from a sample (the old probes read 15 blocks up). */
    private static final float SKY_REACH = 15f;
    /** {@code -Dstonebreak.clouds.profile=true}: prints the engine pass's GPU stage times every few seconds. */
    private static final boolean PROFILE = Boolean.getBoolean("stonebreak.clouds.profile");
    private final double[] profileSum = new double[4];
    private int profileFrames, profileLayers;
    private CendaRender.Volume volume;
    private final ShaderProgram[] volumeMarch;
    private final ShaderProgram volumeLight, volumeTemporal, volumeComposite;
    private final VolumeFrame volumeFrame = new VolumeFrame();
    private long volumeBytes;
    private final Vector3f mirroredKey = new Vector3f();
    private boolean volumeBakedLastFrame;
    /** Sine of the sun's elevation within which the deck cross-fades its light (clouds_module.glsl MID_DECK_FLIP). */
    private static final float DECK_FLIP = 0.02f;
    /** The weather has an inversion deck somewhere on the map this frame. */
    private boolean deck;
    /** The pass holds last frame's clouds: its history may be read. False after a frame without clouds. */
    private boolean historyValid;
    private boolean prepared;
    /** The maps are current this frame (weather exists), whether or not clouds draw. */
    private boolean mapsReady;
    private boolean drawnThisFrame;

    private final Vector3f sunColor = new Vector3f();
    private final Vector3f tau = new Vector3f();
    private static final Vector3f DEFAULT_SUN = new Vector3f(0.7f, 0.1f, 0.5f).normalize();
    /** Daytime storm grey the deck's sky light dims toward (the old clouds' night tint). */
    private static final Vector3f STORM_TINT = new Vector3f(0.16f, 0.17f, 0.24f);
    /** Night sky light on the cloud as a share of the sky's colour behind it. */
    static final float NIGHT_SHARE = 0.9f;
    /** Moonlight on the deck relative to the key light it casts on the ground. */
    private static final float MOONLIT_CLOUD = 0.3f;
    /** The overhead sun's light on the cloud, before the march's own exposure curve. */
    private static final float SUN_ON_CLOUD = 0.85f;
    private final Vector3f ambientColor = new Vector3f();
    private final Vector3f ambientClear = new Vector3f();

    public CloudRenderer() {
        volume = CendaRender.createVolume(new VolumeSources(
                load("/shaders/clouds/clouds_module.glsl"), load("/shaders/clouds/clouds_entry.glsl"),
                java.util.List.of("#define NO_INVERSION", "", "#define DECK_FLIP"), ""));
        VolumeSettings settings = volume.settings();
        settings.lightReach = LIGHT_REACH;
        settings.skyReach = SKY_REACH;
        settings.interleave = INTERLEAVE;
        settings.bakeBudget = Integer.getInteger("stonebreak.clouds.bakeBudget", settings.bakeBudget);
        settings.localLightStep = Float.parseFloat(System.getProperty("stonebreak.clouds.localLight",
                Float.toString(settings.localLightStep)));
        volume.settings(settings);
        volume.profile(PROFILE);
        uniforms.lightVolume(volume);
        volumeMarch = new ShaderProgram[volume.variants()];
        for (int i = 0; i < volumeMarch.length; i++) volumeMarch[i] = ShaderProgram.adopt(volume.marchProgram(i));
        volumeLight = ShaderProgram.adopt(volume.lightProgram());
        volumeTemporal = ShaderProgram.adopt(volume.temporalProgram());
        volumeComposite = ShaderProgram.adopt(volume.compositeProgram());
        System.arraycopy(PASS_TEXTURE_UNITS, 0, volumeFrame.units2d, 0, PASS_TEXTURE_UNITS.length);
        volumeFrame.units3d[0] = LIGHT_VOLUME_TEXTURE_UNIT;
        volumeFrame.units3d[1] = LIGHT_VOLUME_TEXTURE_UNIT + 1;
    }

    /** Lambda (not a method reference) so the caller-sensitive lookup happens in this module. */
    @SuppressWarnings("Convert2MethodRef")
    private static String load(String path) {
        return ShaderResourceLoader.load(path, p -> CloudRenderer.class.getResourceAsStream(p));
    }

    /** A frame without a sky (a scene world): nothing drawn this frame may composite behind the last one's clouds. */
    public void skipFrame() {
        drawnThisFrame = false;
        historyValid = false;
    }

    /**
     * Updates the map and this frame's uniforms. Call before any shader that
     * receives cloud shadows is set up; with {@code enabled} false (setting
     * off) receivers get unshadowed light and no cloud draws, but the maps stay
     * current for the rain, which falls from the cloud field either way.
     */
    public void prepareFrame(ClientWeather weather, org.joml.Vector3dc cameraWorldPos, Vector3f sunDirection,
                             boolean enabled) {
        drawnThisFrame = false;
        mapsReady = weather != null;
        prepared = enabled && mapsReady;
        if (!prepared) historyValid = false; // stale by the time clouds return
        // The light volume holds last frame's clouds only if they were drawn then (not with clouds
        // off, nor under water, where the pass does not run): otherwise receivers of cloud shadows
        // go back to the cloud field's columns.
        if (!prepared || !volumeBakedLastFrame) uniforms.lightVolumeBaked(false, sunDirection);
        volumeBakedLastFrame = false;
        if (!mapsReady) {
            uniforms.disable();
            return;
        }
        double s = weather.seconds();
        // Wrapped to a tile in double precision, so float precision never runs out.
        uniforms.prepareShape(noise.shape(), noise.detail(), noise.curl(),
                (float) (s * SHAPE_RISE_SPEED % CloudNoiseTextures.SHAPE_TILE_BLOCKS),
                (float) (s * DETAIL_RISE_SPEED % CloudNoiseTextures.DETAIL_TILE_BLOCKS));
        int previousUnit = glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + CloudUniforms.CLOUD_MAP_TEXTURE_UNIT);
        map.update(weather.field(), CloudField.cellX(cameraWorldPos.x(), s), CloudField.cellZ(cameraWorldPos.z(), s));
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + CloudUniforms.WEATHER_MAP_TEXTURE_UNIT);
        weatherMap.update(weather.map());
        deck = weather.map().hasDeck();
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + CloudUniforms.TERRAIN_MAP_TEXTURE_UNIT);
        terrainMap.update(weather.relief(), cameraWorldPos.x(), cameraWorldPos.z());
        GL13.glActiveTexture(previousUnit);
        // cloud = world - drift = render + origin - drift
        uniforms.prepare(map.texture(), weatherMap.texture(), terrainMap.heightTexture(), terrainMap.flowTexture(),
                cells.texture(),
                RenderOrigin.blockX() - CloudField.driftX(s),
                RenderOrigin.blockZ() - CloudField.driftZ(s),
                RenderOrigin.blockX(), RenderOrigin.blockZ(),
                sunDirection, true);
        if (!prepared) uniforms.disable();
    }

    /** Whether {@link #uniforms} hold this frame's cloud field (for the rain). */
    public boolean mapsReady() {
        return mapsReady;
    }

    /** The uniforms receivers apply (cloud shadows); valid after {@link #prepareFrame}. */
    public CloudUniforms uniforms() {
        return uniforms;
    }

    /**
     * Draws the clouds over the bound framebuffer, which must hold this frame's
     * opaque scene depth (translucent passes draw after). No-op unless {@link #prepareFrame} enabled them.
     *
     * @param renderCameraPos camera position in render space
     * @param sky             this frame's sky (null outside a world: plain daylight)
     * @param skyColor        the sky colour as the weather tints it, sunset gold included
     * @param clearSkyColor   the same without the gold: the haze and sky light away from it,
     *                        which {@link SunsetFog} turns gold toward the sun per pixel
     * @param flashes         lightning flash points (render-space xyz, intensity w; 0 = unused),
     *                        each lighting only the cloud around it
     * @param fog             rain and snow fog, which hides the cloud behind it
     * @param groundFog       the Shade's ground fog, which does the same
     * @param reach           blocks to the terrain's horizon: no cloud hangs beyond it
     * @param lodQuality      the LOD quality preset, which also sets where far cloud is drawn cheaper ({@link CloudLod})
     */
    public void render(FrameGraph.Pass scene, Matrix4f projection, Matrix4f view, Vector3f renderCameraPos,
                       SkyLight sky, Vector3f skyColor, Vector3f clearSkyColor, float ambientLight,
                       Vector4f[] flashes,
                       PrecipitationFog fog, GroundFog groundFog, float reach,
                       com.stonebreak.world.fastlod.FastLodQuality lodQuality) {
        if (!prepared) {
            scene.wrote(FrameGraph.NONE);
            return;
        }
        volume.scene(scene.sceneDepth());
        renderVolume(projection, view, renderCameraPos, sky, skyColor, clearSkyColor, ambientLight, flashes,
                fog, groundFog, reach, lodQuality);
    }

    /**
     * The frame's clouds through the engine's volumetrics pass: resolves the columns, sets the cloud module's
     * uniforms on the pass's programs (the march variant this sky needs and the light bake, which runs the same
     * module; the temporal and composite stages take only the layers), then one {@code cx_volume_render}.
     */
    private void renderVolume(Matrix4f projection, Matrix4f view, Vector3f renderCameraPos,
                              SkyLight sky, Vector3f skyColor, Vector3f clearSkyColor, float ambientLight,
                              Vector4f[] flashes, PrecipitationFog fog, GroundFog groundFog, float reach,
                              com.stonebreak.world.fastlod.FastLodQuality lodQuality) {
        var bench = com.stonebreak.rendering.gameWorld.weather.PrecipitationBench.get();
        if (bench != null) bench.begin(com.stonebreak.rendering.gameWorld.weather.PrecipitationBench.Section.CLOUD_SITE);
        siteCache.build(uniforms, renderCameraPos);
        if (bench != null) bench.end(com.stonebreak.rendering.gameWorld.weather.PrecipitationBench.Section.CLOUD_SITE);

        int previousProgram = glGetInteger(GL20.GL_CURRENT_PROGRAM);

        // The key light: the sun for as long as it lights the highest cloud, which is a
        // little after it has set on the ground (CloudSunlight), and then the moon, which
        // lines the deck in silver. Each sample takes the light at its own height.
        Vector3f sunTrue = sky != null ? sky.sunDir() : DEFAULT_SUN;
        boolean sunIsKey = sky == null || CloudSunlight.sunLightsHighestCloud(sunTrue.y);
        Vector3f keyDirection = sunIsKey ? sunTrue : sky.keyDir();
        int variant = !deck ? VARIANT_PLAIN
                : Math.abs(keyDirection.y) < DECK_FLIP ? VARIANT_DECK_FLIP : VARIANT_DECK;
        if (FORCED_VARIANT >= 0) variant = Math.min(FORCED_VARIANT, volumeMarch.length - 1);
        float fadeEnd = Math.min(FADE_END, reach);
        float fadeStart = fadeEnd * (1f - FADE_SHARE);

        float[] table = sunlight.table();
        if (sunIsKey) {
            Vector3f tau = sky != null ? CloudSunlight.tau(sky.aerosol(), this.tau) : CloudSunlight.TAU;
            CloudSunlight.bake(sunTrue.y, tau, SUN_ON_CLOUD, table);
        } else {
            CloudSunlight.fill(sunColor.set(sky.keyLight()).mul(MOONLIT_CLOUD), table);
        }
        sunlight.upload();
        int previousSunlight = sunlight.bind();

        // The module's density half, on the march and on the light bake.
        ShaderProgram march = volumeMarch[variant];
        for (ShaderProgram program : new ShaderProgram[] {volumeLight, march}) {
            program.bind();
            uniforms.applyTo(program);
            uniforms.applyShapeTo(program);
            siteCache.applyTo(program);
            CloudUniforms.applyLayersTo(program);
            CloudUniforms.applyMidDeckTo(program);
            program.setVec3("u_sunDir", keyDirection);
            program.setFloat("u_detailMean", noise.detailMean());
        }
        // Its shading half, on the march alone (it is the bound program now).
        march.setInt("u_keyLightLut", CloudSunlightTexture.TEXTURE_UNIT);
        march.setFloat("u_keyLutBottom", CloudSunlight.tableBottom());
        march.setFloat("u_keyLutTop", CloudSunlight.tableTop());
        // The light the cirrus gets, the last to lose the sun: the golden-hour fall-off reads
        // its warmth from it.
        int last = 3 * (CloudSunlight.TEXELS - 1);
        march.setVec3("u_sunColor", sunColor.set(table[last], table[last + 1], table[last + 2]));
        march.setVec3("u_ambientColor", ambientColor(sky, skyColor, ambientLight, ambientColor));
        march.setVec3("u_ambientClear", ambientColor(sky, clearSkyColor, ambientLight, ambientClear));
        march.setVec3("u_hazeColor", clearSkyColor);
        groundFog.applyTo(march);
        march.setFloat("u_fadeStart", fadeStart);
        march.setFloat("u_fadeEnd", fadeEnd);
        march.setVec2("u_midDeckFade", MID_DECK_FADE);
        march.setBool("u_cloudLodDebug", CloudLod.debug());
        for (int i = 0; i < FLASH_UNIFORMS.length; i++) {
            march.setVec4(FLASH_UNIFORMS[i], i < flashes.length ? flashes[i] : NO_FLASH);
        }
        volumeTemporal.bind();
        CloudUniforms.applyLayersTo(volumeTemporal);
        volumeComposite.bind();
        CloudUniforms.applyLayersTo(volumeComposite);
        GL20.glUseProgram(previousProgram);

        VolumeFrame f = volumeFrame;
        f.originX = RenderOrigin.blockX();
        f.originY = RenderOrigin.blockY();
        f.originZ = RenderOrigin.blockZ();
        f.projection.set(projection);
        f.view.set(view);
        f.camera.set(renderCameraPos);
        f.slabBottom = CloudType.slabBottom();
        f.slabTop = CloudType.slabTop();
        f.fadeStart = fadeStart;
        f.fadeEnd = fadeEnd;
        f.lodMedium = CloudLod.medium(lodQuality);
        f.lodLow = CloudLod.low(lodQuality);
        f.lightDirection[0].set(keyDirection);
        if (variant == VARIANT_DECK_FLIP) {
            // The deck's sunset cross-fade lights it from both faces: the key light's mirror image below.
            f.lightCount = 2;
            f.lightDirection[1].set(mirroredKey.set(keyDirection.x, -keyDirection.y, keyDirection.z));
        } else {
            f.lightCount = 1;
        }
        f.variant = variant;
        f.flags = VolumeFrame.LIGHT | VolumeFrame.DRAW | (historyValid ? 0 : VolumeFrame.RESET_HISTORY);
        volume.render(f);
        // Receivers of cloud shadows read the volume from the next frame's world pass on.
        uniforms.lightVolumeBaked(true, keyDirection);
        volumeBakedLastFrame = true;
        historyValid = true;
        drawnThisFrame = true;

        siteCache.unbind();
        sunlight.unbind(previousSunlight);

        if (PROFILE) {
            float[] ms = volume.timings();
            for (int i = 0; i < 4; i++) profileSum[i] += ms[i];
            profileLayers += volume.lastBake();
            if (++profileFrames == 600) {
                System.out.printf(java.util.Locale.ROOT,
                        "[cloudprof] bake=%.3f march=%.3f temporal=%.3f composite=%.3f ms, %.2f layers/frame%n",
                        profileSum[0] / 600, profileSum[1] / 600, profileSum[2] / 600, profileSum[3] / 600,
                        profileLayers / 600.0);
                java.util.Arrays.fill(profileSum, 0.0);
                profileFrames = 0;
                profileLayers = 0;
            }
        }

        long bytes = volume.gpuBytes();
        if (bytes != volumeBytes) {
            GpuMemoryTracker tracker = GpuMemoryTracker.getInstance();
            tracker.untrack(GpuMemoryTracker.Category.OTHER, volumeBytes);
            tracker.track(GpuMemoryTracker.Category.OTHER, bytes);
            volumeBytes = bytes;
        }
    }

    /**
     * The half-resolution cloud buffer drawn this frame (alpha = transmittance),
     * for screen-space effects that should see clouds; 0 when none was drawn.
     */
    public int transmittanceTexture() {
        return drawnThisFrame ? volume.textures()[0] : 0;
    }

    /**
     * Each half-resolution pixel's distance to the cloud it shows (R32F;
     * negative where the ray met none), drawn with {@link #transmittanceTexture}
     * this frame; 0 when no cloud was drawn.
     */
    public int distanceTexture() {
        return drawnThisFrame ? volume.textures()[1] : 0;
    }

    /**
     * The sky's light on the cloud, into {@code dest}. By day it is sky-tinted and
     * dims toward a storm grey as the weather darkens the ambient. With the sun
     * down it is the sky's own colour behind the deck ({@code skyTint}: gold toward
     * the sun's afterglow, blue elsewhere, as the march picks per direction), a
     * little under it, and never above the horizon's brightness, so the deck never
     * glows brighter than the sky it hangs in: indigo under a full moon, near
     * black under a new one. (It took the horizon's colour everywhere, which in
     * twilight is half gold, and tinted the whole deck salmon long after the sun
     * had left it.)
     */
    static Vector3f ambientColor(SkyLight sky, Vector3f skyTint, float ambient, Vector3f dest) {
        float a = Math.clamp(ambient, 0f, 1f);
        float day = sky != null ? sky.daylight() : 1f;
        float fx = STORM_TINT.x, fy = STORM_TINT.y, fz = STORM_TINT.z;
        if (sky != null) {
            fx = lerp(skyTint.x * NIGHT_SHARE, fx, day);
            fy = lerp(skyTint.y * NIGHT_SHARE, fy, day);
            fz = lerp(skyTint.z * NIGHT_SHARE, fz, day);
        }
        float t = a * day;
        if (sky != null) {
            // Through the evening the deck is lit as it was before the moon: the
            // sunset sky's tint, dimming toward the storm grey with the ambient.
            fx = lerp(fx, STORM_TINT.x, sky.evening());
            fy = lerp(fy, STORM_TINT.y, sky.evening());
            fz = lerp(fz, STORM_TINT.z, sky.evening());
            t = lerp(t, a, sky.evening());
        }
        dest.set(
                lerp(fx, 0.85f * (0.6f + 0.4f * skyTint.x), t),
                lerp(fy, 0.85f * (0.6f + 0.4f * skyTint.y), t),
                lerp(fz, 0.85f * (0.6f + 0.4f * skyTint.z), t));
        if (sky != null && day <= 0f) {
            // With the sun down, never brighter than the horizon behind the deck.
            float cap = SkyLight.luminance(sky.horizon());
            float lum = SkyLight.luminance(dest);
            if (lum > cap) {
                dest.mul(cap / lum);
            }
        }
        return dest;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    public void cleanup() {
        map.cleanup();
        weatherMap.cleanup();
        terrainMap.cleanup();
        cells.cleanup();
        noise.cleanup();
        siteCache.cleanup();
        sunlight.cleanup();
        if (volume != null) {
            volume.close();
            volume = null;
            GpuMemoryTracker.getInstance().untrack(GpuMemoryTracker.Category.OTHER, volumeBytes);
            volumeBytes = 0;
        }
    }
}
