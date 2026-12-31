package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.world.weather.NativeWeather;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11.glBindTexture;

/**
 * This frame's clouds as shader uniforms: everything {@code cloud_field.glsl}, {@code cloud_shape.glsl} and
 * {@code cloud_shadow.glsl} declare. Prepared once per frame by {@link CloudRenderer}, then applied to the cloud passes
 * and to every shader that receives cloud shadows (world, water), the way {@code ShadowMapRenderer.applyToShader} hands
 * out the sun shadow map. The clouds' tuning is not here: the shaders and the weather library compile it from one file,
 * {@code cloud_column.glsl}.
 *
 * <p>Uses the tolerant auto-registering setters, so a shader that declares the
 * uniforms but optimises some away doesn't fail.</p>
 */
public final class CloudUniforms {

    /**
     * Texture units, clear of every one the world and water shaders sample (5 sun shadows, 6 torch shadows, 7 MMS quads,
     * 8 torch indirect, 9 water scene depth) and of the cloud pass's own; 30-39 are the engine's model shaders'.
     */
    private static final int PATTERN_TEXTURE_UNIT = 10;
    private static final int PATTERN_ODD_TEXTURE_UNIT = 45;
    private static final int WEATHER_MAP_TEXTURE_UNIT = 15;
    private static final int WEATHER_MAP_HIGH_TEXTURE_UNIT = 46;
    private static final int TERRAIN_MAP_TEXTURE_UNIT = 16;
    private static final int SHAPE_NOISE_TEXTURE_UNIT = 12;
    private static final int DETAIL_NOISE_TEXTURE_UNIT = 13;
    private static final int CURL_NOISE_TEXTURE_UNIT = 26;
    static final int SITE_CACHE_A_TEXTURE_UNIT = 27;
    static final int SITE_CACHE_B_TEXTURE_UNIT = 28;
    /** Unit the march reads the key light by height on while the clouds draw. */
    static final int SUNLIGHT_TEXTURE_UNIT = 30;
    /** Blocks per wrap of {@code u_cloudOffset} (and of the cloud map). */
    public static final int MAP_PERIOD_BLOCKS = CloudMaps.PERIOD_BLOCKS;

    /** Altitude the shadow lookup projects sun rays to: the heart of the cumulus layer. */
    private static final float SHADOW_Y = 200f;
    private static final Vector2f LEAN = new Vector2f(NativeWeather.LAYOUT.leanX(), NativeWeather.LAYOUT.leanZ());

    /**
     * How fast the billows drift along the wind through the pattern of the clouds, and rise, blocks a second of weather
     * time: a cloud slowly boils, and never meets the same billows twice. The detail rises faster than the body.
     */
    private static final double SHAPE_DRIFT_SPEED = 0.30, SHAPE_RISE_SPEED = 0.25, DETAIL_RISE_SPEED = 0.6;
    /** Blocks after which each noise repeats upward (cloud_shape.glsl's tiles). */
    private static final double SHAPE_RISE_TILE = 1536, DETAIL_RISE_TILE = 384;

    private final Vector2f epoch = new Vector2f();
    private final Vector2f offset = new Vector2f();
    private final Vector2f worldOffset = new Vector2f();
    private final Vector3f sunDir = new Vector3f(0f, 1f, 0f);
    private final Vector2f shapeDrift = new Vector2f();
    private float detailRise;
    private float detailMean;
    private boolean shadowsEnabled;
    private int patternTexture, patternOddTexture, weatherTexture, weatherHighTexture, terrainTexture;
    private final Vector2f lowCloudSpan = new Vector2f();
    private final CloudStorms storms = new CloudStorms();
    private int shapeNoise, detailNoise, curlNoise;

    /** Unit the clouds' light volume is bound on for every receiver (its second cascade takes the next). */
    public static final int LIGHT_VOLUME_TEXTURE_UNIT = 43;
    /** {@code -Dstonebreak.clouds.volumeShadows=false}: receivers take cloud shadows from the cloud field's columns. */
    private static final boolean VOLUME_SHADOWS =
            !"false".equalsIgnoreCase(System.getProperty("stonebreak.clouds.volumeShadows"));
    /** The engine pass whose light volume receivers read cloud shadows from; null without one. */
    private com.openmason.engine.rendering.CendaRender.Volume lightVolume;
    /** The light the volume was last baked toward. */
    private final Vector3f lightVolumeKey = new Vector3f();
    private boolean lightVolumeBaked;

    /** The engine pass that owns the clouds' light volume ({@link CloudRenderer} hands it over once built). */
    void lightVolume(com.openmason.engine.rendering.CendaRender.Volume volume) {
        this.lightVolume = volume;
        this.lightVolumeBaked = false;
    }

    /** The volume was baked this frame toward {@code key}; false = it holds nothing usable (clouds off). */
    void lightVolumeBaked(boolean baked, Vector3f key) {
        this.lightVolumeBaked = baked;
        if (baked) lightVolumeKey.set(key).normalize();
    }

    /**
     * Whether receivers read cloud shadows from the light volume this frame: it is baked, and toward the light
     * the shadows are cast by (the march's key light and the world's differ for a few minutes around sunset).
     */
    public boolean volumeShadows() {
        return VOLUME_SHADOWS && lightVolume != null && lightVolumeBaked && shadowsEnabled
                && lightVolumeKey.dot(sunDir) > 0.9998f;
    }

    /** Takes this frame's maps and clock. {@code renderToWorld} = the render origin, blocks. */
    void prepare(CloudMaps maps, double weatherSeconds, double renderToWorldX, double renderToWorldZ,
                 Vector3f sunDirection, boolean shadowsEnabled) {
        NativeWeather.Layout layout = NativeWeather.LAYOUT;
        patternTexture = maps.patternTexture(0);
        patternOddTexture = maps.patternTexture(1);
        weatherTexture = maps.weatherTexture(0);
        weatherHighTexture = maps.weatherTexture(1);
        lowCloudSpan.set(maps.lowCloudSpan()[0], maps.lowCloudSpan()[1]);
        terrainTexture = maps.terrainTexture();
        // A quarter turn from the field of one epoch into the next one's (Epoch in cloud_field.hpp).
        double turns = weatherSeconds / layout.epochSeconds();
        double angle = (turns - Math.floor(turns)) * Math.PI / 2;
        boolean even = ((long) Math.floor(turns) & 1) == 0;
        float going = (float) Math.cos(angle), coming = (float) Math.sin(angle);
        epoch.set(even ? going : coming, even ? coming : going);
        // Reduced in double precision, so float precision never runs out.
        offset.set(wrap(renderToWorldX - layout.windX() * weatherSeconds, MAP_PERIOD_BLOCKS),
                wrap(renderToWorldZ - layout.windZ() * weatherSeconds, MAP_PERIOD_BLOCKS));
        worldOffset.set(wrap(renderToWorldX, MAP_PERIOD_BLOCKS), wrap(renderToWorldZ, MAP_PERIOD_BLOCKS));
        shapeDrift.set(wrap(weatherSeconds * SHAPE_DRIFT_SPEED, MAP_PERIOD_BLOCKS),
                wrap(weatherSeconds * SHAPE_RISE_SPEED, SHAPE_RISE_TILE));
        detailRise = wrap(weatherSeconds * DETAIL_RISE_SPEED, DETAIL_RISE_TILE);
        shapeNoise = maps.noise().shape();
        detailNoise = maps.noise().detail();
        curlNoise = maps.noise().curl();
        detailMean = maps.noise().detailMean();
        this.sunDir.set(sunDirection).normalize();
        this.shadowsEnabled = shadowsEnabled;
    }

    /** Takes the storms round the camera, before {@link #prepare}. */
    void prepareStorms(com.stonebreak.world.weather.ClientWeather weather, double cameraX, double cameraZ, float reach, double originX, double originZ) {
        storms.prepare(weather, cameraX, cameraZ, reach, originX, originZ);
    }

    /** The highest there may be cloud this frame. */
    float slabTop() {
        return storms.slabTop();
    }

    /** Whether a supercell is about ({@link CloudStorms#supercell}). */
    boolean supercell() {
        return storms.supercell();
    }

    /** Applies the storms' bodies to a BOUND shader that {@link #applyShapeTo} set up: the clouds' own. */
    void applyStormsTo(ShaderProgram shader) {
        storms.applyTo(shader);
    }

    static float wrap(double v, double period) {
        return (float) (v - Math.floor(v / period) * period);
    }

    private static void bind(int unit, int target, int texture) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        glBindTexture(target, texture);
    }

    /** Binds a 2D texture on a unit, leaving the active unit as it was. */
    static void bindTexture(int unit, int texture) {
        int previous = org.lwjgl.opengl.GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        bind(unit, GL_TEXTURE_2D, texture);
        GL13.glActiveTexture(previous);
    }

    /** Whether receivers get cloud shadows this frame ({@code u_cloudShadowsEnabled}). */
    boolean shadowsActive() {
        return shadowsEnabled && patternTexture != 0;
    }

    /** The normalized direction toward the sun this frame ({@code u_cloudSunDir}). */
    Vector3f sunDirection() {
        return sunDir;
    }

    /** Altitude the shadow lookup projects sun rays to ({@code u_cloudShadowY}). */
    static float shadowY() {
        return SHADOW_Y;
    }

    /** Render-space XZ + this = cloud-space XZ, wrapped to the map period ({@code u_cloudOffset}). */
    public Vector2f cloudOffset() {
        return offset;
    }

    /** No clouds this frame: receivers skip the shadow lookup. */
    void disable() {
        this.shadowsEnabled = false;
    }

    /** Applies the clouds' columns and shadows to a BOUND shader and binds the maps on their units. */
    public void applyTo(ShaderProgram shader) {
        int previous = org.lwjgl.opengl.GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        bind(PATTERN_TEXTURE_UNIT, GL_TEXTURE_2D, patternTexture);
        bind(PATTERN_ODD_TEXTURE_UNIT, GL_TEXTURE_2D, patternOddTexture);
        bind(WEATHER_MAP_TEXTURE_UNIT, GL_TEXTURE_2D, weatherTexture);
        bind(WEATHER_MAP_HIGH_TEXTURE_UNIT, GL_TEXTURE_2D, weatherHighTexture);
        bind(TERRAIN_MAP_TEXTURE_UNIT, GL_TEXTURE_2D, terrainTexture);
        GL13.glActiveTexture(previous);

        shader.setInt("u_cloudMap", PATTERN_TEXTURE_UNIT);
        shader.setInt("u_cloudMapOdd", PATTERN_ODD_TEXTURE_UNIT);
        shader.setVec2("u_cloudEpoch", epoch);
        shader.setVec2("u_cloudOffset", offset);
        shader.setInt("u_weatherMap", WEATHER_MAP_TEXTURE_UNIT);
        shader.setInt("u_weatherMapHigh", WEATHER_MAP_HIGH_TEXTURE_UNIT);
        shader.setVec2("u_worldOffset", worldOffset);
        shader.setInt("u_terrainMap", TERRAIN_MAP_TEXTURE_UNIT);
        shader.setVec2("u_cloudLean", LEAN);
        shader.setBool("u_cloudShadowsEnabled", shadowsActive());
        shader.setVec3("u_cloudSunDir", sunDir);
        shader.setFloat("u_cloudShadowY", SHADOW_Y);
        // cloud_shadow.glsl's light volume: its 3D samplers always get their own units, so they never alias a
        // 2D sampler on unit 0, and the volume itself when it holds this frame's shadows.
        boolean volume = volumeShadows();
        shader.setBool("u_cloudVolumeShadows", volume);
        if (lightVolume != null) {
            lightVolume.bindLight(shader.getProgramId(), LIGHT_VOLUME_TEXTURE_UNIT);
        } else {
            shader.setInt("uVolLight0", LIGHT_VOLUME_TEXTURE_UNIT);
            shader.setInt("uVolLight1", LIGHT_VOLUME_TEXTURE_UNIT + 1);
            shader.setInt("uVolLightCascades", 0);
        }
    }

    /**
     * Applies {@code cloud_shape.glsl} (the clouds' bodies, not just their columns) to a BOUND shader that
     * {@link #applyTo} also set up, and binds the noise on its units.
     */
    public void applyShapeTo(ShaderProgram shader) {
        int previous = org.lwjgl.opengl.GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        bind(SHAPE_NOISE_TEXTURE_UNIT, GL12.GL_TEXTURE_3D, shapeNoise);
        bind(DETAIL_NOISE_TEXTURE_UNIT, GL12.GL_TEXTURE_3D, detailNoise);
        bind(CURL_NOISE_TEXTURE_UNIT, GL_TEXTURE_2D, curlNoise);
        GL13.glActiveTexture(previous);

        shader.setInt("u_shapeNoise", SHAPE_NOISE_TEXTURE_UNIT);
        shader.setInt("u_detailNoise", DETAIL_NOISE_TEXTURE_UNIT);
        shader.setInt("u_curlNoise", CURL_NOISE_TEXTURE_UNIT);
        shader.setVec2("u_shapeDrift", shapeDrift);
        shader.setFloat("u_detailRise", detailRise);
        shader.setFloat("u_detailMean", detailMean);
        shader.setVec2("u_cloudSpan", lowCloudSpan);
        // The site cache is off unless CloudSiteCache.applyTo turns it on (the march); its samplers still get
        // their own units so they never alias another sampler type on unit 0.
        shader.setBool("u_siteCacheOn", false);
        shader.setInt("u_siteCacheA", SITE_CACHE_A_TEXTURE_UNIT);
        shader.setInt("u_siteCacheB", SITE_CACHE_B_TEXTURE_UNIT);
    }
}
