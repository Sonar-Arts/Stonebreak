package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.world.weather.CloudCells;
import com.stonebreak.world.weather.CloudColumn;
import com.stonebreak.world.weather.CloudField;
import com.stonebreak.world.weather.CloudType;
import com.stonebreak.world.weather.Inversion;
import com.stonebreak.world.weather.MidDeck;
import com.stonebreak.world.weather.TerrainFlow;
import com.stonebreak.world.weather.WeatherMap;
import com.stonebreak.world.weather.WeatherBias;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11.glBindTexture;

/**
 * This frame's cloud field state as shader uniforms: everything
 * {@code cloud_field.glsl} and {@code cloud_shadow.glsl} declare. Prepared once
 * per frame by {@link CloudRenderer}, then applied to the cloud passes and to
 * every shader that receives cloud shadows (world, water), the way
 * {@code ShadowMapRenderer.applyToShader} hands out the sun shadow map.
 *
 * <p>Uses the tolerant auto-registering setters, so a shader that declares the
 * uniforms but optimises some away doesn't fail.</p>
 */
public final class CloudUniforms {

    /**
     * Texture unit of the cloud map. Clear of every unit the world and water
     * shaders already sample (5 sun shadows, 6 torch shadows, 7 MMS quads,
     * 8 torch indirect, 9 water scene depth).
     */
    public static final int CLOUD_MAP_TEXTURE_UNIT = 10;
    /** Units of the local weather and the terrain relief (two textures); clear of the cloud passes' 11-14 too. */
    public static final int WEATHER_MAP_TEXTURE_UNIT = 15;
    public static final int TERRAIN_MAP_TEXTURE_UNIT = 16;
    public static final int TERRAIN_FLOW_TEXTURE_UNIT = 17;
    /** Units of the shape and detail noise volumes ({@link #applyShapeTo}): the cloud passes' own. */
    static final int SHAPE_NOISE_TEXTURE_UNIT = 12;
    static final int DETAIL_NOISE_TEXTURE_UNIT = 13;
    /** Units of the curl noise and the site cache's three textures ({@link CloudSiteCache}): clear of 5-25. */
    static final int CURL_NOISE_TEXTURE_UNIT = 26;
    static final int SITE_CACHE_A_TEXTURE_UNIT = 27;
    static final int SITE_CACHE_B_TEXTURE_UNIT = 28;
    static final int SITE_CACHE_C_TEXTURE_UNIT = 29;
    /**
     * Units of the stratocumulus cells and the site cache's deck. 5-30 are taken, and 30-39
     * are the engine's model shaders' (palette, skin influences, morphs, normal rings), so
     * these sit above both: a model shader that ever reads the clouds keeps its samplers
     * apart. GL guarantees at least 48 units in all, however few a single stage may use.
     */
    static final int CLOUD_CELLS_TEXTURE_UNIT = 40;
    /** Unit the march reads the key light by height on while the clouds draw ({@link CloudMaps#sunlight(float[])}). */
    static final int SUNLIGHT_TEXTURE_UNIT = 30;
    static final int SITE_CACHE_D_TEXTURE_UNIT = 41;
    /** Unit of the cloud map's second texture (42 is the water's scene colour, 43 and 44 the light volume). */
    static final int CLOUD_MAP_LIFE_TEXTURE_UNIT = 45;
    /** Blocks per wrap of {@code u_cloudOffset} (and of the cloud map). */
    public static final int MAP_PERIOD_BLOCKS = CloudMaps.PERIOD_BLOCKS;

    /** Altitude the shadow lookup projects sun rays to: the heart of the cumulus layer. */
    private static final float SHADOW_Y = CloudType.CUMULUS.baseY + 16f;

    private static final Vector4f TYPE_BASE = new Vector4f();
    private static final Vector4f TYPE_HEIGHT = new Vector4f();
    private static final Vector4f TYPE_SIGMA = new Vector4f();
    private static final Vector4f TYPE_ALBEDO = new Vector4f();
    private static final Vector4f TYPE_RAIN = new Vector4f();
    private static final Vector2f FLOW_COVER = new Vector2f(TerrainFlow.CONVERGE, TerrainFlow.PILEUP_COVERAGE);
    private static final Vector2f FLOW_PASS = new Vector2f(TerrainFlow.PASS_MASS_LO, TerrainFlow.PASS_MASS_HI);
    private static final Vector4f ORGANISED = new Vector4f(CloudField.ORGANISED_WEIGHT,
            CloudField.ORGANISED_LO, CloudField.ORGANISED_HI, CloudField.FAIR_ORGANISATION);
    private static final Vector4f MID_DECK_OPTICS = new Vector4f(MidDeck.ALTOSTRATUS_SIGMA,
            MidDeck.ALTOCUMULUS_SIGMA, MidDeck.ALBEDO, MidDeck.MIN_THICKNESS);
    private static final Vector3f MID_DECK_COVER = new Vector3f(MidDeck.COVER_THRESHOLD,
            MidDeck.COVER_BIAS_SPAN, MidDeck.COVER_EDGE);
    private static final Vector4f MID_DECK_TILES = new Vector4f(MidDeck.COVER_TILE, MidDeck.PATCH_TILE,
            MidDeck.CELL_TILE, MidDeck.ROLL_TILE);
    private static final Vector2f MID_DECK_SLICE = new Vector2f(MidDeck.SLICE_TILE_ALONG, MidDeck.SLICE_TILE_ACROSS);
    private static final Vector3f WIND_FRAME = new Vector3f(MidDeck.WIND_AXIS_X, MidDeck.WIND_AXIS_Z,
            MidDeck.windFrameScale());
    private static final Vector4f VIRGA = new Vector4f(MidDeck.VIRGA_MIN_LENGTH, MidDeck.VIRGA_MAX_LENGTH,
            MidDeck.VIRGA_SIGMA, MidDeck.VIRGA_ALBEDO);
    private static final Vector2f VIRGA_WET = new Vector2f(MidDeck.VIRGA_MIN_WETNESS, MidDeck.VIRGA_RAIN_MARGIN);
    private static final Vector4f INVERSION = new Vector4f(Inversion.ONSET, Inversion.FULL,
            Inversion.DRY, Inversion.BROKEN);
    private static final Vector4f INVERSION_SHAPE = new Vector4f(Inversion.CAP_Y, Inversion.RELIEF,
            Inversion.DECK_THRESHOLD, Inversion.EDGE_RISE);
    private static final Vector4f INVERSION_OPEN = new Vector4f(Inversion.CLOSED_LO, Inversion.CLOSED_HI,
            Inversion.OPEN_COVERAGE_LO, Inversion.OPEN_COVERAGE_HI);
    private static final Vector2f INVERSION_HOLE = new Vector2f(Inversion.HOLE_LO, Inversion.HOLE_HI);
    private static final Vector2f LEAN = new Vector2f(CloudField.windDirX() * CloudField.SHEAR,
            CloudField.windDirZ() * CloudField.SHEAR);
    private static final Vector2f WIND_DIR = new Vector2f(CloudField.windDirX(), CloudField.windDirZ());
    private static final Vector2f ORGANISED_LIFT = new Vector2f(CloudField.ORGANISED_COVERAGE_LIFT,
            CloudField.ORGANISED_WETNESS_LIFT);
    /** The weather is applied on the GPU; the threshold uniform is the unbiased one. */
    private static final WeatherBias NO_BIAS = new WeatherBias(0f, 0f, 0f);
    private static final Vector3f WET_SPLITS = new Vector3f(
            CloudType.STRATUS_MAX_WETNESS,
            CloudType.NIMBOSTRATUS_MIN_WETNESS,
            CloudType.CUMULONIMBUS_MIN_WETNESS);

    static {
        CloudType[] types = CloudType.values();
        if (types.length > 4) {
            throw new IllegalStateException("cloud_field.glsl packs cloud types into vec4s; got " + types.length);
        }
        for (CloudType t : types) {
            TYPE_BASE.setComponent(t.ordinal(), t.baseY);
            TYPE_HEIGHT.setComponent(t.ordinal(), t.maxHeight);
            TYPE_SIGMA.setComponent(t.ordinal(), t.sigma);
            TYPE_ALBEDO.setComponent(t.ordinal(), t.albedo);
            TYPE_RAIN.setComponent(t.ordinal(), t.rain);
        }
    }

    private static final Vector4f LIFT = new Vector4f(CloudField.LIFT_MIN, CloudField.LIFT_MAX,
            CloudField.LIFT_INSTABILITY, CloudField.LIFT_WETNESS);
    private static final Vector2f STATURE = new Vector2f(CloudField.STABLE_HEIGHT, CloudField.UNSTABLE_HEIGHT);
    private static final Vector2f BUILD_RAMP = new Vector2f(CloudField.STABLE_BUILD_RAMP,
            CloudField.UNSTABLE_BUILD_RAMP);
    private static final Vector3f[] SIZES = new Vector3f[3];

    static {
        for (int day = 0; day < SIZES.length; day++) SIZES[day] = new Vector3f(CloudField.sizes(day));
    }

    private int mapLifeTexture;
    private final Vector4f life = new Vector4f();
    private final Vector2f lifePuff = new Vector2f();
    private final Vector2f offset = new Vector2f();
    private final Vector2f worldOffset = new Vector2f();
    private final Vector3f sunDir = new Vector3f(0f, 1f, 0f);
    private boolean shadowsEnabled;
    private int mapTexture;
    private int weatherTexture;
    private int terrainTexture;
    private int terrainFlowTexture;
    private int cellsTexture;
    private int shapeNoise;
    private int detailNoise;
    private int curlNoise;
    private float shapeRise;
    private float detailRise;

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

    void prepare(CloudMaps maps, double renderToCloudX, double renderToCloudZ, double renderToWorldX, double renderToWorldZ,
                 Vector3f sunDirection, boolean shadowsEnabled) {
        this.mapTexture = maps.cloudTexture();
        this.weatherTexture = maps.weatherTexture();
        this.terrainTexture = maps.terrainHeightTexture();
        this.terrainFlowTexture = maps.terrainFlowTexture();
        this.cellsTexture = maps.cellsTexture();
        // Reduced modulo the map period in double precision; the shader's cell
        // lookups wrap at the same period, so nothing it sees changes. The
        // weather and terrain maps wrap at that period too.
        offset.set((float) wrap(renderToCloudX), (float) wrap(renderToCloudZ));
        worldOffset.set((float) wrap(renderToWorldX), (float) wrap(renderToWorldZ));
        this.sunDir.set(sunDirection).normalize();
        this.shadowsEnabled = shadowsEnabled;
    }

    /** How far the clouds' life has turned this frame ({@link CloudField.Life}), and the map it turns. */
    void prepareLife(int mapLifeTexture, double weatherSeconds) {
        this.mapLifeTexture = mapLifeTexture;
        CloudField.Life l = CloudField.Life.at(weatherSeconds);
        life.set(l.heapCos(), l.heapSin(), l.cloudCos(), l.cloudSin());
        lifePuff.set(l.puffCos(), l.puffSin());
    }

    /** The noise that carves the cloud's body this frame, and how far each has risen. */
    void prepareShape(int shapeNoise, int detailNoise, int curlNoise, float shapeRise, float detailRise) {
        this.shapeNoise = shapeNoise;
        this.detailNoise = detailNoise;
        this.curlNoise = curlNoise;
        this.shapeRise = shapeRise;
        this.detailRise = detailRise;
    }

    private static void bind(int unit, int texture) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        glBindTexture(GL_TEXTURE_2D, texture);
    }

    /** Binds a 2D texture on a unit, leaving the active unit as it was. */
    static void bindTexture(int unit, int texture) {
        int previous = org.lwjgl.opengl.GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        bind(unit, texture);
        GL13.glActiveTexture(previous);
    }

    private static double wrap(double blocks) {
        return blocks - Math.floor(blocks / CloudMaps.PERIOD_BLOCKS) * CloudMaps.PERIOD_BLOCKS;
    }

    /** Whether receivers get cloud shadows this frame ({@code u_cloudShadowsEnabled}). */
    boolean shadowsActive() {
        return shadowsEnabled && mapTexture != 0;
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

    /** Applies the uniforms to a BOUND shader and binds the map on its unit. */
    public void applyTo(ShaderProgram shader) {
        int previous = org.lwjgl.opengl.GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        bind(CLOUD_MAP_TEXTURE_UNIT, mapTexture);
        bind(CLOUD_MAP_LIFE_TEXTURE_UNIT, mapLifeTexture);
        bind(WEATHER_MAP_TEXTURE_UNIT, weatherTexture);
        bind(TERRAIN_MAP_TEXTURE_UNIT, terrainTexture);
        bind(TERRAIN_FLOW_TEXTURE_UNIT, terrainFlowTexture);
        bind(CLOUD_CELLS_TEXTURE_UNIT, cellsTexture);
        GL13.glActiveTexture(previous);

        shader.setInt("u_cloudMap", CLOUD_MAP_TEXTURE_UNIT);
        shader.setInt("u_cloudMapLife", CLOUD_MAP_LIFE_TEXTURE_UNIT);
        shader.setVec4("u_cloudLife", life);
        shader.setVec2("u_cloudLifePuff", lifePuff);
        shader.setVec3("u_cloudSizesStable", SIZES[0]);
        shader.setVec3("u_cloudSizesOrdinary", SIZES[1]);
        shader.setVec3("u_cloudSizesUnstable", SIZES[2]);
        shader.setFloat("u_cloudSizeSpread", CloudField.sizeSpread());
        shader.setVec2("u_cloudStature", STATURE);
        shader.setVec4("u_cloudLift", LIFT);
        shader.setFloat("u_cloudLiftFairWetness", CloudField.LIFT_FAIR_WETNESS);
        shader.setFloat("u_cloudCeiling", CloudType.slabTop());
        shader.setVec2("u_cloudOffset", offset);
        shader.setInt("u_weatherMap", WEATHER_MAP_TEXTURE_UNIT);
        shader.setFloat("u_weatherTexel", WeatherMap.TEXEL_BLOCKS);
        shader.setVec2("u_worldOffset", worldOffset);
        shader.setInt("u_terrainMap", TERRAIN_MAP_TEXTURE_UNIT);
        shader.setInt("u_terrainFlowMap", TERRAIN_FLOW_TEXTURE_UNIT);
        shader.setFloat("u_flowClipSink", TerrainFlow.CLIP_SINK);
        shader.setVec2("u_flowCover", FLOW_COVER);
        shader.setVec2("u_flowPass", FLOW_PASS);
        shader.setFloat("u_cloudCell", CloudField.CELL);
        shader.setFloat("u_cloudVoxel", CloudField.VOXEL);
        shader.setFloat("u_cloudThreshold", CloudField.coverageThreshold(NO_BIAS));
        shader.setFloat("u_cloudBiasSpan", CloudField.COVERAGE_BIAS_SPAN);
        shader.setFloat("u_cloudEdge", CloudField.COVERAGE_EDGE);
        shader.setFloat("u_cloudDomeRamp", CloudField.DOME_RAMP);
        shader.setVec2("u_cloudBuildRamp", BUILD_RAMP);
        shader.setFloat("u_cloudOrganisation", CloudField.ORGANISATION_WEIGHT);
        shader.setVec4("u_cloudOrganised", ORGANISED);
        shader.setVec2("u_cloudOrganisedLift", ORGANISED_LIFT);
        shader.setFloat("u_cloudCellWetness", CloudField.WETNESS_CELL_WEIGHT);
        shader.setFloat("u_cloudTowerRamp", CloudField.TOWER_RAMP);
        shader.setVec3("u_cloudWetSplits", WET_SPLITS);
        shader.setVec4("u_cloudTypeBase", TYPE_BASE);
        shader.setVec4("u_cloudTypeHeight", TYPE_HEIGHT);
        shader.setVec4("u_cloudTypeSigma", TYPE_SIGMA);
        shader.setVec4("u_cloudTypeAlbedo", TYPE_ALBEDO);
        shader.setVec4("u_cloudTypeRain", TYPE_RAIN);
        shader.setInt("u_cloudCells", CLOUD_CELLS_TEXTURE_UNIT);
        shader.setFloat("u_cloudCellsTile", CloudCells.TILE_BLOCKS);
        shader.setVec4("u_inversion", INVERSION);
        shader.setVec4("u_inversionShape", INVERSION_SHAPE);
        shader.setVec4("u_inversionOpen", INVERSION_OPEN);
        shader.setVec2("u_inversionHole", INVERSION_HOLE);
        shader.setFloat("u_cloudTypeBlend", CloudType.TYPE_BLEND);
        shader.setFloat("u_cloudSmallRain", CloudColumn.SMALL_CLOUD_RAIN);
        shader.setBool("u_cloudShadowsEnabled", shadowsEnabled && mapTexture != 0);
        shader.setVec3("u_cloudSunDir", sunDir);
        shader.setFloat("u_cloudShadowY", SHADOW_Y);
        shader.setVec2("u_cloudLean", LEAN);
        shader.setFloat("u_cloudLeanPivot", CloudField.SHEAR_PIVOT_Y);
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
     * Applies the {@code cloud_layers.glsl} uniforms (the altitudes of the cloud layers)
     * to a BOUND shader. Every pass that sorts a surface against the clouds takes them
     * from here, so they all agree on where the layers are.
     */
    public static void applyLayersTo(ShaderProgram shader) {
        shader.setFloat("u_slabBottom", CloudType.slabBottom());
        shader.setFloat("u_slabTop", CloudType.slabTop());
        shader.setBool("u_midDeckOn", MidDeck.ENABLED);
        shader.setFloat("u_midDeckBottom", MidDeck.BOTTOM_Y);
        shader.setFloat("u_midDeckTop", MidDeck.TOP_Y);
        shader.setFloat("u_virgaBottom", MidDeck.VIRGA_BOTTOM_Y);
    }

    /**
     * Applies the {@code mid_deck.glsl} uniforms to a BOUND shader that {@link #applyTo},
     * {@link #applyShapeTo} and {@link #applyLayersTo} also set up: it reads their weather
     * map, noise and layer altitudes.
     */
    static void applyMidDeckTo(ShaderProgram shader) {
        shader.setVec4("u_midDeckOptics", MID_DECK_OPTICS);
        shader.setVec3("u_midDeckCover", MID_DECK_COVER);
        shader.setVec4("u_midDeckTiles", MID_DECK_TILES);
        shader.setVec2("u_midDeckSlice", MID_DECK_SLICE);
        shader.setFloat("u_midDeckShadow", MidDeck.MAX_SHADOW_DEPTH);
        shader.setVec4("u_virga", VIRGA);
        shader.setVec2("u_virgaWet", VIRGA_WET);
        shader.setFloat("u_virgaHook", MidDeck.VIRGA_HOOK);
    }

    /**
     * Applies the {@code cloud_shape.glsl} uniforms (the cloud's body, not just
     * its columns) to a BOUND shader that {@link #applyTo} also set up, and
     * binds the noise volumes on their units.
     */
    public void applyShapeTo(ShaderProgram shader) {
        int previous = org.lwjgl.opengl.GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + SHAPE_NOISE_TEXTURE_UNIT);
        glBindTexture(GL12.GL_TEXTURE_3D, shapeNoise);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + DETAIL_NOISE_TEXTURE_UNIT);
        glBindTexture(GL12.GL_TEXTURE_3D, detailNoise);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + CURL_NOISE_TEXTURE_UNIT);
        glBindTexture(GL_TEXTURE_2D, curlNoise);
        GL13.glActiveTexture(previous);

        shader.setInt("u_shapeNoise", SHAPE_NOISE_TEXTURE_UNIT);
        shader.setInt("u_detailNoise", DETAIL_NOISE_TEXTURE_UNIT);
        shader.setFloat("u_shapeTile", CloudMaps.SHAPE_TILE_BLOCKS);
        shader.setFloat("u_detailTile", CloudMaps.DETAIL_TILE_BLOCKS);
        shader.setFloat("u_shapeRise", shapeRise);
        shader.setFloat("u_detailRise", detailRise);
        shader.setInt("u_curlNoise", CURL_NOISE_TEXTURE_UNIT);
        shader.setFloat("u_curlTile", CloudMaps.CURL_TILE_BLOCKS);
        shader.setVec2("u_cloudWindDir", WIND_DIR);
        shader.setVec3("u_windFrame", WIND_FRAME);
        // The site cache is off unless CloudSiteCache.applyTo turns it on (the march); its samplers still get
        // their own units so they never alias another sampler type on unit 0.
        shader.setBool("u_siteCacheOn", false);
        shader.setInt("u_siteCacheA", SITE_CACHE_A_TEXTURE_UNIT);
        shader.setInt("u_siteCacheB", SITE_CACHE_B_TEXTURE_UNIT);
        shader.setInt("u_siteCacheC", SITE_CACHE_C_TEXTURE_UNIT);
        shader.setInt("u_siteCacheD", SITE_CACHE_D_TEXTURE_UNIT);
    }
}
