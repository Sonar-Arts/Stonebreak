package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.atmosphere.SkyState;
import com.openmason.engine.diagnostics.GpuMemoryTracker;
import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.frame.FrameGraph;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.volume.VolumeFrame;
import com.openmason.engine.rendering.volume.VolumeSettings;
import com.openmason.engine.rendering.volume.VolumeSources;
import com.stonebreak.rendering.gameWorld.fog.AtmosphereFog;
import com.stonebreak.rendering.gameWorld.weather.PrecipitationFog;
import com.stonebreak.rendering.lighting.SkyLight;
import com.stonebreak.world.weather.ClientWeather;
import com.stonebreak.world.weather.NativeWeather;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL20;

import static org.lwjgl.opengl.GL11.*;

/**
 * Volumetric clouds after Andrew Schneider's "Real-Time Volumetric Cloudscapes" (GPU Pro 7): the weather library
 * ({@link NativeWeather}) says where they are, 3D noise carves them into flat-based, billowing shapes. Each frame:
 * <ol>
 *   <li>{@link #prepareFrame} patches the {@link CloudMaps} around the camera and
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
     * Clouds are gone this far out (horizontally), inside the map's half-width
     * so no wrapped cell shows, or sooner, at the terrain's horizon...
     */
    private static final float FADE_END = CloudMaps.PERIOD_BLOCKS * 0.45f;
    /** ...and thin out over this last share of that distance. */
    private static final float FADE_SHARE = 0.3f;
    /** Must match the {@code u_flashes} array length in clouds_module.glsl. */
    private static final String[] FLASH_UNIFORMS = {"u_flashes[0]", "u_flashes[1]", "u_flashes[2]", "u_flashes[3]"};
    private static final Vector4f NO_FLASH = new Vector4f();

    private final CloudMaps maps = new CloudMaps();
    private final CloudSiteCache siteCache = new CloudSiteCache();
    private final CloudUniforms uniforms = new CloudUniforms();
    /** The clouds' key light by height ({@link NativeWeather#sunlight}). */
    private final float[] sunlightTable = new float[3 * CloudMaps.SUNLIGHT_TEXELS];
    /** Units the engine pass binds the light volume's cascades on. */
    private static final int LIGHT_VOLUME_TEXTURE_UNIT = CloudUniforms.LIGHT_VOLUME_TEXTURE_UNIT;
    /** {@code -Dstonebreak.clouds.profile=true}: prints the engine pass's GPU stage times every few seconds. */
    private static final boolean PROFILE = Boolean.getBoolean("stonebreak.clouds.profile");
    private final double[] profileSum = new double[4];
    private int profileFrames, profileLayers;
    private CendaRender.Volume volume;
    private final ShaderProgram volumeMarch, volumeLight;
    /** What the pass is set to; null until the first frame. */
    private CloudQuality quality;
    private final VolumeFrame volumeFrame = new VolumeFrame();
    private long volumeBytes;
    private boolean volumeBakedLastFrame;
    /** The pass holds last frame's clouds: its history may be read. False after a frame without clouds. */
    private boolean historyValid;
    private boolean prepared;
    /** The maps are current this frame (weather exists), whether or not clouds draw. */
    private boolean mapsReady;
    private boolean drawnThisFrame;

    private final Vector3f sunColor = new Vector3f();
    private static final Vector3f DEFAULT_SUN = new Vector3f(0.7f, 0.1f, 0.5f).normalize();
    /** Daytime storm grey the deck's sky light dims toward (the old clouds' night tint). */
    private static final Vector3f STORM_TINT = new Vector3f(0.16f, 0.17f, 0.24f);
    /** Night sky light on the cloud as a share of the sky's colour behind it. */
    static final float NIGHT_SHARE = 0.9f;
    /** Moonlight on the deck relative to the key light it casts on the ground. */
    private static final float MOONLIT_CLOUD = 0.3f;
    /** The overhead sun's light on the cloud, before the march's own exposure curve. */
    private static final float SUN_ON_CLOUD = 0.85f;
    /** How far daylight pales the horizon. */
    private static final float PALE_HORIZON = 0.8f;
    private final Vector3f ambientColor = new Vector3f();
    private final Vector3f ambientClear = new Vector3f();
    private final Vector3f hazeColor = new Vector3f();

    public CloudRenderer() {
        volume = CendaRender.createVolume(new VolumeSources(
                load("/shaders/clouds/clouds_module.glsl"), load("/shaders/clouds/clouds_entry.glsl"),
                java.util.List.of(""), ""));
        volume.profile(PROFILE);
        uniforms.lightVolume(volume);
        volumeMarch = ShaderProgram.adopt(volume.marchProgram(0));
        volumeLight = ShaderProgram.adopt(volume.lightProgram());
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
     * Updates the maps and this frame's uniforms. Call before any shader that
     * receives cloud shadows is set up; with {@link CloudQuality#OFF}
     * receivers get unshadowed light and no cloud draws, but the maps stay
     * current for the rain, which falls either way.
     */
    public void prepareFrame(ClientWeather weather, org.joml.Vector3dc cameraWorldPos, Vector3f sunDirection,
                             CloudQuality quality) {
        drawnThisFrame = false;
        mapsReady = weather != null;
        prepared = quality != CloudQuality.OFF && mapsReady;
        if (prepared && quality != this.quality) {
            volume.settings(quality.applyTo(CendaRender.volumeDefaults()));
            this.quality = quality;
        }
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
        maps.update(weather, cameraWorldPos.x(), cameraWorldPos.z(), quality);
        uniforms.prepare(maps, weather.seconds(), RenderOrigin.blockX(), RenderOrigin.blockZ(), sunDirection, true);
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

    /** Hands the march, which fogs cloud as terrain is fogged, the frame's fog. */
    public void attachFog(AtmosphereFog fog) {
        fog.attach(volumeMarch);
    }

    /**
     * Draws the clouds over the bound framebuffer, which must hold this frame's
     * opaque scene depth (translucent passes draw after). No-op unless {@link #prepareFrame} enabled them.
     *
     * @param renderCameraPos camera position in render space
     * @param sky             this frame's sky (null outside a world: plain daylight)
     * @param skyColor        the sky colour as the weather tints it, sunset gold included
     * @param clearSkyColor   the same without the gold: the haze and sky light away from it,
     *                        which the march turns gold toward the sun per pixel
     * @param flashes         lightning flash points (render-space xyz, intensity w; 0 = unused),
     *                        each lighting only the cloud around it
     * @param fog             rain and snow fog, which hides the cloud behind it
     * @param reach           blocks to the terrain's horizon: no cloud hangs beyond it
     * @param lodQuality      the LOD quality preset, which also sets where far cloud is drawn cheaper ({@link CloudLod})
     */
    public void render(FrameGraph.Pass scene, Matrix4f projection, Matrix4f view, Vector3f renderCameraPos,
                       SkyState sky, Vector3f skyColor, Vector3f clearSkyColor, float ambientLight,
                       Vector4f[] flashes,
                       PrecipitationFog fog, float reach,
                       com.stonebreak.world.fastlod.FastLodQuality lodQuality) {
        if (!prepared) {
            scene.wrote(FrameGraph.NONE);
            return;
        }
        volume.scene(scene.sceneDepth());
        renderVolume(projection, view, renderCameraPos, sky, skyColor, clearSkyColor, ambientLight, flashes,
                fog, reach, lodQuality);
    }

    /**
     * The frame's clouds through the engine's volumetrics pass: resolves the columns, sets the cloud module's
     * uniforms on the pass's programs (the march, and the light bake, which runs the same module), then one
     * {@code cx_volume_render}.
     */
    private void renderVolume(Matrix4f projection, Matrix4f view, Vector3f renderCameraPos,
                              SkyState sky, Vector3f skyColor, Vector3f clearSkyColor, float ambientLight,
                              Vector4f[] flashes, PrecipitationFog fog, float reach,
                              com.stonebreak.world.fastlod.FastLodQuality lodQuality) {
        int previousProgram = glGetInteger(GL20.GL_CURRENT_PROGRAM);
        com.stonebreak.core.dev.Perf.begin("clouds.sites");
        siteCache.build(uniforms, renderCameraPos);
        com.stonebreak.core.dev.Perf.end("clouds.sites");

        // The key light: the sun for as long as it lights the highest cloud, which is a little after it has set on
        // the ground, and then the moon, which lines the clouds in silver, the same at every height.
        Vector3f sunTrue = sky != null ? sky.sunDir() : DEFAULT_SUN;
        float[] table = sunlightTable;
        boolean sunIsKey = NativeWeather.sunlight(sunTrue.y, sky != null ? sky.aerosol() : 1f, SUN_ON_CLOUD, table)
                || sky == null;
        Vector3f keyDirection = sunIsKey ? sunTrue : sky.keyDir();
        if (!sunIsKey) {
            Vector3f moon = sunColor.set(sky.keyLight()).mul(MOONLIT_CLOUD);
            for (int i = 0; i < table.length; i++) table[i] = moon.get(i % 3);
        }
        maps.sunlight(table);
        CloudUniforms.bindTexture(CloudUniforms.SUNLIGHT_TEXTURE_UNIT, maps.sunlightTexture());
        float fadeEnd = Math.min(FADE_END, reach);
        float fadeStart = fadeEnd * (1f - FADE_SHARE);

        // The module's density half, on the march and on the light bake.
        ShaderProgram march = volumeMarch;
        for (ShaderProgram program : new ShaderProgram[] {volumeLight, march}) {
            program.bind();
            uniforms.applyTo(program);
            uniforms.applyShapeTo(program);
            siteCache.applyTo(program);
            program.setVec3("u_sunDir", keyDirection);
        }
        // Its shading half, on the march alone (it is the bound program now).
        march.setInt("u_keyLightLut", CloudUniforms.SUNLIGHT_TEXTURE_UNIT);
        // The light the highest cloud gets, the last to lose the sun: the golden-hour fall-off reads
        // its warmth from it.
        int last = table.length - 3;
        march.setVec3("u_sunColor", sunColor.set(table[last], table[last + 1], table[last + 2]));
        march.setVec3("u_ambientColor", ambientColor(sky, skyColor, ambientLight, ambientColor));
        march.setVec3("u_ambientClear", ambientColor(sky, clearSkyColor, ambientLight, ambientClear));
        march.setVec3("u_hazeColor", hazeColor(sky, clearSkyColor, hazeColor));
        march.setFloat("u_fadeStart", fadeStart);
        march.setFloat("u_fadeEnd", fadeEnd);
        march.setBool("u_sunCone", quality.sunCone());
        march.setBool("u_cloudLodDebug", CloudLod.debug());
        for (int i = 0; i < FLASH_UNIFORMS.length; i++) {
            march.setVec4(FLASH_UNIFORMS[i], i < flashes.length ? flashes[i] : NO_FLASH);
        }
        GL20.glUseProgram(previousProgram);

        VolumeFrame f = volumeFrame;
        f.originX = RenderOrigin.blockX();
        f.originY = RenderOrigin.blockY();
        f.originZ = RenderOrigin.blockZ();
        f.projection.set(projection);
        f.view.set(view);
        f.camera.set(renderCameraPos);
        f.slabBottom = NativeWeather.LAYOUT.slabBottom();
        f.slabTop = NativeWeather.LAYOUT.highTop();
        f.fadeStart = fadeStart;
        f.fadeEnd = fadeEnd;
        f.lodMedium = CloudLod.medium(lodQuality);
        f.lodLow = CloudLod.low(lodQuality);
        f.lightDirection[0].set(keyDirection);
        f.lightCount = 1;
        f.variant = 0;
        f.flags = VolumeFrame.LIGHT | VolumeFrame.DRAW | (historyValid ? 0 : VolumeFrame.RESET_HISTORY);
        volume.render(f);
        // Receivers of cloud shadows read the volume from the next frame's world pass on.
        uniforms.lightVolumeBaked(true, keyDirection);
        volumeBakedLastFrame = true;
        historyValid = true;
        drawnThisFrame = true;

        siteCache.unbind();
        CloudUniforms.bindTexture(CloudUniforms.SUNLIGHT_TEXTURE_UNIT, 0);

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
     * The cloud buffer drawn this frame (alpha = transmittance),
     * for screen-space effects that should see clouds; 0 when none was drawn.
     */
    public int transmittanceTexture() {
        return drawnThisFrame ? volume.textures()[0] : 0;
    }

    /**
     * Each of its pixels' distance to the cloud it shows (R32F;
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
    static Vector3f ambientColor(SkyState sky, Vector3f skyTint, float ambient, Vector3f dest) {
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

    /**
     * What far cloud fades toward, into {@code dest}: the horizon as the sky draws it, which by day is paler than its
     * colour ({@code hazeColor} in sky.frag).
     */
    static Vector3f hazeColor(SkyState sky, Vector3f clearSkyColor, Vector3f dest) {
        float bright = Math.max(clearSkyColor.x, Math.max(clearSkyColor.y, clearSkyColor.z));
        return dest.set(clearSkyColor).lerp(new Vector3f(0.92f, 0.96f, 1f).mul(bright),
                PALE_HORIZON * (sky != null ? sky.daylight() : 1f));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    public void cleanup() {
        maps.cleanup();
        siteCache.cleanup();
        if (volume != null) {
            volume.close();
            volume = null;
            GpuMemoryTracker.getInstance().untrack(GpuMemoryTracker.Category.OTHER, volumeBytes);
            volumeBytes = 0;
        }
    }
}
