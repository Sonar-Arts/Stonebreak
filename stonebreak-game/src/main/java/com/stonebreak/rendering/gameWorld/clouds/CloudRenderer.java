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
     * Clouds are gone at the terrain's horizon, and never farther out (horizontally) than this: inside the maps'
     * half-width, so that no wrapped cell shows...
     */
    static final float MAX_REACH = 5000f;
    /** ...and thin out over this last share of that distance. */
    private static final float FADE_SHARE = 0.3f;
    /**
     * The clouds sink a little toward the horizon, as over a round world. All the way down to it, one with its base at
     * the first height would stand on the eye's own level this share of the way to where the last of them ends; they go
     * {@link #BEND} of that. The higher the eye the less they sink, and from among them they lie flat.
     */
    private static final float HORIZON_BASE = 190f;
    private static final float HORIZON_SHARE = 0.85f;
    /** How far down to the horizon they come: 0 = a level sky, 1 = all the way. Slight, by the user's choice. */
    static final float BEND = 0.2f;
    /** ...but never by more blocks than this there (an eye deep under ground), nor in less than this distance. */
    private static final float MAX_SINK = 130f, MIN_SINK_REACH = 500f;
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
    /** {@code -Dstonebreak.clouds.profile=true}: prints the engine pass's mean GPU stage times over and over. */
    private static final boolean PROFILE = Boolean.getBoolean("stonebreak.clouds.profile");
    private static final int PROFILE_FRAMES = 60;
    private final double[] profileSum = new double[4];
    private int profileFrames, profileLayers;
    /** Blocks out to which clouds are drawn this frame. */
    private float reach = MAX_REACH;
    private float curve;
    private CendaRender.Volume volume;
    private final ShaderProgram volumeMarch, volumeLight;
    /** What the pass is set to; null until the first frame. */
    private CloudQuality quality;
    private boolean supercell;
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
    /** What the sky light on the clouds dims toward as the evening goes: purple, under the last gold and red. */
    private static final Vector3f DUSK_TINT = new Vector3f(0.20f, 0.16f, 0.25f);
    /** By day a cloud's shade is blue with a touch of lavender. The palette's sky is nearly cyan, and would turn it teal. */
    static final Vector3f DAY_SHADE = new Vector3f(0.87f, 0.97f, 1.17f);
    /** How much of {@link #DAY_SHADE} rain cloud and storms do without. */
    private static final float GREY_RAIN = 0.8f;
    /** The sunset horizon's light on the undersides of the clouds: it comes up as the sun goes down, and then dies. */
    private static final float HORIZON_GLOW = 0.19f;
    /** The sun's y where that begins, is full, and is gone. */
    private static final float GLOW_FROM_Y = 0.14f, GLOW_FULL_Y = -0.02f, GLOW_GONE_Y = -0.12f;
    /** In the golden hour the sunlight on the clouds is this much deeper in colour (a power of its hue), and brighter. */
    private static final float GOLDEN_DEPTH = 1.35f, GOLDEN_GAIN = 1.7f;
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
    private final Vector3f ambientRain = new Vector3f();
    private final Vector3f glowColor = new Vector3f();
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
     *
     * @param horizon blocks to the edge of the drawn terrain: no cloud is drawn beyond it
     */
    public void prepareFrame(ClientWeather weather, org.joml.Vector3dc cameraWorldPos, Vector3f sunDirection,
                             CloudQuality quality, float horizon) {
        reach = Math.min(horizon, MAX_REACH);
        curve = curve(cameraWorldPos.y(), reach);
        drawnThisFrame = false;
        mapsReady = weather != null;
        prepared = quality != CloudQuality.OFF && mapsReady;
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
        uniforms.prepareStorms(weather, cameraWorldPos.x(), cameraWorldPos.z(), reach, RenderOrigin.blockX(), RenderOrigin.blockZ());
        if (prepared && (quality != this.quality || supercell != uniforms.supercell())) {
            this.quality = quality;
            supercell = uniforms.supercell();
            volume.settings(quality.applyTo(CendaRender.volumeDefaults(), supercell));
        }
        uniforms.prepare(maps, weather.seconds(), RenderOrigin.blockX(), RenderOrigin.blockZ(), sunDirection, true);
        if (!prepared) uniforms.disable();
    }

    /**
     * How fast the clouds sink toward the horizon this frame: one {@code d} blocks off over the ground is drawn
     * {@code curve * d * d} blocks lower than it is. Only what is seen sinks: rain, shadows and lightning are asked of
     * the level clouds, and whatever hangs from one in the picture is lowered by as much.
     */
    public float curve() {
        return curve;
    }

    static float curve(double eyeY, float reach) {
        float sink = Math.clamp(HORIZON_BASE - (float) eyeY, 0f, MAX_SINK);
        float at = HORIZON_SHARE * Math.max(reach, MIN_SINK_REACH);
        return BEND * sink / (at * at);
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
     * @param seenSkyColor    the sky's colour as the weather round the camera tints it, without the sunset's gold: far
     *                        cloud fades toward it. What lights the cloud is {@code sky}'s own: a cloud is not
     *                        greyer for the storm its viewer stands in
     * @param flashes         lightning flash points (render-space xyz, intensity w; 0 = unused),
     *                        each lighting only the cloud around it
     * @param fog             rain and snow fog, which hides the cloud behind it
     * @param lodQuality      the LOD quality preset, which also sets where far cloud is drawn cheaper ({@link CloudLod})
     */
    public void render(FrameGraph.Pass scene, Matrix4f projection, Matrix4f view, Vector3f renderCameraPos,
                       SkyState sky, Vector3f seenSkyColor,
                       Vector4f[] flashes,
                       PrecipitationFog fog,
                       com.stonebreak.world.fastlod.FastLodQuality lodQuality) {
        if (!prepared) {
            scene.wrote(FrameGraph.NONE);
            return;
        }
        volume.scene(scene.sceneDepth());
        renderVolume(projection, view, renderCameraPos, sky, seenSkyColor, flashes,
                fog, lodQuality);
    }

    /**
     * The frame's clouds through the engine's volumetrics pass: resolves the columns, sets the cloud module's
     * uniforms on the pass's programs (the march, and the light bake, which runs the same module), then one
     * {@code cx_volume_render}.
     */
    private void renderVolume(Matrix4f projection, Matrix4f view, Vector3f renderCameraPos,
                              SkyState sky, Vector3f seenSkyColor,
                              Vector4f[] flashes, PrecipitationFog fog,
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
        if (sunIsKey && sky != null) deepen(table, Math.min(sky.sunsetColor().x, 1f));
        maps.sunlight(table);
        CloudUniforms.bindTexture(CloudUniforms.SUNLIGHT_TEXTURE_UNIT, maps.sunlightTexture());
        float fadeStart = reach * (1f - FADE_SHARE);

        // The module's density half, on the march and on the light bake.
        ShaderProgram march = volumeMarch;
        for (ShaderProgram program : new ShaderProgram[] {volumeLight, march}) {
            program.bind();
            uniforms.applyTo(program);
            uniforms.applyShapeTo(program);
            uniforms.applyStormsTo(program);
            siteCache.applyTo(program);
            program.setVec3("u_sunDir", keyDirection);
        }
        // Its shading half, on the march alone (it is the bound program now).
        march.setInt("u_keyLightLut", CloudUniforms.SUNLIGHT_TEXTURE_UNIT);
        // The light the highest cloud gets, the last to lose the sun: the golden-hour fall-off reads
        // its warmth from it.
        int last = 3 * Math.round((table.length / 3 - 1) * (NativeWeather.LAYOUT.calmTop() - NativeWeather.LAYOUT.slabBottom())
                / (NativeWeather.LAYOUT.slabTop() - NativeWeather.LAYOUT.slabBottom()));
        march.setVec3("u_sunColor", sunColor.set(table[last], table[last + 1], table[last + 2]));
        float ambient = sky != null ? sky.ambient() : 1f;
        ambientColor(sky, sky != null ? sky.skyColor() : seenSkyColor, ambient, ambientColor);
        march.setVec3("u_ambientColor", ambientColor);
        march.setVec3("u_ambientClear", ambientColor(sky, sky != null ? sky.clearSkyColor() : seenSkyColor, ambient, ambientClear));
        march.setVec3("u_glowColor", sky == null ? glowColor.zero() : glowColor.set(sky.sunsetColor())
                .mul(HORIZON_GLOW * Math.clamp(Math.min((GLOW_FROM_Y - sunTrue.y) / (GLOW_FROM_Y - GLOW_FULL_Y),
                        (sunTrue.y - GLOW_GONE_Y) / (GLOW_FULL_Y - GLOW_GONE_Y)), 0f, 1f)));
        float grey = GREY_RAIN * ambient * (sky != null ? sky.daylight() : 1f);
        march.setVec3("u_ambientRain", ambientRain.set(
                lerp(1f, 1f / DAY_SHADE.x, grey), lerp(1f, 1f / DAY_SHADE.y, grey), lerp(1f, 1f / DAY_SHADE.z, grey)));
        march.setVec3("u_hazeColor", hazeColor(sky, seenSkyColor, hazeColor));
        march.setFloat("u_fadeStart", fadeStart);
        march.setFloat("u_fadeEnd", reach);
        march.setVec3("u_eye", renderCameraPos);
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
        boolean reslabbed = f.slabTop != uniforms.slabTop();
        f.slabTop = uniforms.slabTop();
        f.curve = curve;
        f.fadeStart = fadeStart;
        f.fadeEnd = reach;
        f.lodMedium = CloudLod.medium(lodQuality);
        f.lodLow = CloudLod.low(lodQuality);
        f.lightDirection[0].set(keyDirection);
        f.lightCount = 1;
        f.variant = 0;
        f.flags = VolumeFrame.LIGHT | VolumeFrame.DRAW | (historyValid ? 0 : VolumeFrame.RESET_HISTORY)
                | (reslabbed ? VolumeFrame.REBUILD_LIGHT : 0);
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
            if (++profileFrames == PROFILE_FRAMES) {
                System.out.printf(java.util.Locale.ROOT,
                        "[cloudprof] bake=%.3f march=%.3f temporal=%.3f composite=%.3f ms, %.2f layers/frame%n",
                        profileSum[0] / PROFILE_FRAMES, profileSum[1] / PROFILE_FRAMES, profileSum[2] / PROFILE_FRAMES,
                        profileSum[3] / PROFILE_FRAMES, (double) profileLayers / PROFILE_FRAMES);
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
     * The sky's light on the cloud, into {@code dest}. By day it is sky-tinted; no
     * weather greys it, for what darkens a storm is its own thickness. With the sun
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
        float fx = DUSK_TINT.x, fy = DUSK_TINT.y, fz = DUSK_TINT.z;
        if (sky != null) {
            fx = lerp(skyTint.x * NIGHT_SHARE, fx, day);
            fy = lerp(skyTint.y * NIGHT_SHARE, fy, day);
            fz = lerp(skyTint.z * NIGHT_SHARE, fz, day);
        }
        float t = a * day;
        if (sky != null) {
            // Through the evening the deck is lit as it was before the moon: the
            // sunset sky's tint, dimming toward the dusk's with the ambient.
            fx = lerp(fx, DUSK_TINT.x, sky.evening());
            fy = lerp(fy, DUSK_TINT.y, sky.evening());
            fz = lerp(fz, DUSK_TINT.z, sky.evening());
            t = lerp(t, a, sky.evening());
        }
        dest.set(
                lerp(fx, 0.85f * DAY_SHADE.x * (0.6f + 0.4f * skyTint.x), t),
                lerp(fy, 0.85f * DAY_SHADE.y * (0.6f + 0.4f * skyTint.y), t),
                lerp(fz, 0.85f * DAY_SHADE.z * (0.6f + 0.4f * skyTint.z), t));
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

    /** The golden hour's sunlight, {@code golden} 0..1 of the way into it: deeper gold and red. */
    private static void deepen(float[] rgb, float golden) {
        if (golden <= 0f) return;
        float power = lerp(1f, GOLDEN_DEPTH, golden), gain = lerp(1f, GOLDEN_GAIN, golden);
        for (int i = 0; i < rgb.length; i += 3) {
            float most = Math.max(rgb[i], Math.max(rgb[i + 1], rgb[i + 2]));
            if (most <= 0f) continue;
            for (int c = i; c < i + 3; c++) rgb[c] = gain * most * (float) Math.pow(rgb[c] / most, power);
        }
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
