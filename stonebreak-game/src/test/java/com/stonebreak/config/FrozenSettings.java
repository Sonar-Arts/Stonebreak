package com.stonebreak.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The game's settings as they were before the engine's store (OpenMason #138), for {@link SettingsParityTest}: never
 * edited. (Only the class name differs.)
 */
public class FrozenSettings {
    private static final Logger logger = LoggerFactory.getLogger(FrozenSettings.class);

    private static FrozenSettings instance;
    private static final Path SETTINGS_FILE = Paths.get("settings.json");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** {@code -Dstonebreak.bloom=off}: the sun's glow off for this run only (see {@link #isBloomActive()}). */
    private static final boolean BLOOM_DEV_OFF = "off".equalsIgnoreCase(System.getProperty("stonebreak.bloom"));
    /** {@code -Dstonebreak.ao=on|off}: screen-space ambient occlusion forced for this run only (captures, A/B). */
    private static final String AO_DEV = System.getProperty("stonebreak.ao", "");
    /** {@code -Dstonebreak.aa=off|fxaa|smaa|taa} (on = fxaa): anti-aliasing forced for this run only (captures, A/B). */
    private static final String AA_DEV = System.getProperty("stonebreak.aa", "");
    /** {@code -Dstonebreak.tonemap=aces|agx}: the tone curve forced for this run only (captures, A/B). */
    private static final String TONEMAP_DEV = System.getProperty("stonebreak.tonemap", "");

    /** The anti-aliasing modes, in the settings button's order: off, FXAA, SMAA, TAA. */
    public static final String[] ANTI_ALIASING_MODES = {"off", "fxaa", "smaa", "taa"};
    /** The tone curves, in the settings button's order: ACES, AgX. */
    public static final String[] TONE_MAPPINGS = {"aces", "agx"};
    
    // Default settings
    private int windowWidth = 1280;
    private int windowHeight = 720;
    private float masterVolume = 1.0f;
    private float musicVolume = 0.6f;
    private boolean musicEnabled = true;

    /**
     * The look this machine's player prefers (#459): an omlook JSON record ({@code PlayerAppearance}), what character
     * creation starts from and what a new character on any server begins with; null = the catalog's defaults. The
     * authoritative copy of a player's look is the one the server saves with the player. Older files' three cosmetic
     * keys ({@code selectedHat}, {@code selectedHair}, {@code selectedAccessory}) are converted into it once.
     */
    private String preferredLook;

    // Crosshair settings
    private String crosshairStyle = "SIMPLE_CROSS";
    private float crosshairSize = 16.0f;
    private float crosshairThickness = 2.0f;
    private float crosshairGap = 4.0f;
    private float crosshairOpacity = 1.0f;
    private float crosshairColorR = 1.0f;
    private float crosshairColorG = 1.0f;
    private float crosshairColorB = 1.0f;
    private boolean crosshairOutline = true;

    // Quality settings
    private boolean leafTransparency = true;
    private boolean cosmeticShapes = false;
    private boolean waterShaderEnabled = true;
    private String cloudQuality = com.stonebreak.rendering.gameWorld.clouds.CloudQuality.DEFAULT.name();
    private boolean godRaysEnabled = true;
    /** The sun's glow: the painted sky's aureole round it (golden hour to blue hour), the land haze that matches it and the god-ray pass, and the post stack's bloom (OpenMason #127). */
    private boolean bloomEnabled = true;
    /** Screen-space ambient occlusion over the terrain's ambient light (engine post stack, OpenMason #127). Off by default. */
    private boolean ambientOcclusionEnabled = false;
    /** Anti-aliasing of the world image (FXAA, engine post stack, OpenMason #127). Off by default. */
    private String antiAliasing = "off";
    private String toneMapping = "aces";
    private boolean shadowsEnabled = true;

    // HUD / multiplayer — show floating username tags above remote players' heads.
    private boolean playerNameTagsEnabled = true;

    // Singleplayer only: freeze the world (both the client view and the integrated server) while
    // the pause menu is open. Off by default — the world keeps running, as it does in multiplayer.
    private boolean pauseSingleplayerWorld = false;

    // F1 (hide HUD) also hides the first-person arm and held item. Off by default — the arm stays.
    private boolean hideArmWithHud = false;

    // Particle FX (Stonebreak#436): on/off, and a density 0.25..1 every FX's "density" parameter starts at
    // (shipped FX bind it to their emission), so lower settings thin every effect.
    private boolean particlesEnabled = true;
    private float particleDensity = 1.0f;
    /** The main menu's live world backdrop (a quiet simulated world flown by a drone camera). */
    private boolean liveMenuBackground = true;

    // Lighting quality — shadow map tier ("LOW"/"MEDIUM"/"HIGH"), shadow reach in
    // blocks, and baked smooth lighting (per-vertex AO + soft sky gradients).
    // Shadow quality/distance are read live by the shadow pass each frame; smooth
    // lighting is pushed to the engine mesh sampler and needs a chunk rebuild.
    public static final int MIN_SHADOW_DISTANCE = 48;
    public static final int MAX_SHADOW_DISTANCE = 160;
    private String shadowQuality = "MEDIUM";
    private int shadowDistance = 100;
    private int maxLightSources = 80; // added since: a setting the replaced class never had
    private boolean smoothLightingEnabled = true;

    // Performance + advanced settings — defaults sourced from WorldConfiguration to avoid drift.
    private int renderDistance = com.stonebreak.world.operations.WorldConfiguration.DEFAULT_RENDER_DISTANCE;
    private int lodDistance = com.stonebreak.world.operations.WorldConfiguration.DEFAULT_LOD_RANGE;
    /**
     * "Vertical Render Distance": half-height in blocks of the streaming ellipsoid around the player (cubic
     * world, Y -384..640). The surface band always loads regardless; this is how far above/below the eye
     * caves and sky load. Stepped by whole cubes (32).
     */
    public static final int MIN_VERTICAL_RENDER_DISTANCE = 64;
    public static final int MAX_VERTICAL_RENDER_DISTANCE = 384;
    public static final int VERTICAL_RENDER_DISTANCE_STEP = 32;
    private int verticalRenderDistance =
        com.stonebreak.world.operations.WorldConfiguration.DEFAULT_VERTICAL_RENDER_DISTANCE;
    private boolean lodEnabled = com.stonebreak.world.operations.WorldConfiguration.DEFAULT_LOD_ENABLED;
    /** FastLOD fidelity preset name ({@link com.stonebreak.world.fastlod.FastLodQuality}). */
    private String lodQuality = com.stonebreak.world.fastlod.FastLodQuality.DEFAULT.name();

    // VSync — when true, GLFW caps to display refresh and the manual FPS
    // limiter is bypassed. Default ON: most users expect tear-free output and
    // ZGC keeps frame pacing stable.
    private boolean vsyncEnabled = true;

    // Max FPS — upper bound enforced by the manual frame limiter, independent of
    // VSync (the lowest active cap wins). A value of MAX_MAX_FPS means "Unlimited"
    // (no cap). Default 240 keeps high-refresh displays fast without running wild.
    public static final int MIN_MAX_FPS = 30;
    public static final int MAX_MAX_FPS = 260; // sentinel: this value means Unlimited
    private int maxFps = 240;

    // UI scaling factor applied to all HUD and menu elements.
    private float uiScale = 1.0f;

    // Accessibility and UI input (#288): honoured by every UI document (engine UiPreferences,
    // UiActionMap). Off/1.0/defaults keep today's behaviour.
    private boolean reducedMotion = false;
    private float uiTextScale = 1.0f;
    /** UI action bindings in UiActionMap wire form ("ui.submit" → ["key:257", "pad:0"]); empty = defaults. */
    private Map<String, List<String>> uiBindings = Map.of();

    // Multiplayer settings
    private int multiplayerPort = 25565;
    private String lastJoinHost = "localhost";
    private String multiplayerUsername = "Player";
    
    // Available resolutions (ordered smallest to largest by total pixels)
    private static final int[][] RESOLUTIONS = {
        {1024, 768},     // 786,432 pixels
        {1280, 720},     // 921,600 pixels  
        {1366, 768},     // 1,049,088 pixels
        {1600, 900},     // 1,440,000 pixels
        {1920, 1080},    // 2,073,600 pixels
        {2560, 1440},    // 3,686,400 pixels
        {3840, 2160}     // 8,294,400 pixels
    };
    /** The last size that is not a preset, kept while a preset is chosen so it can be picked again; null = none. */
    private int[] customResolution;
    
    /** Package-private so tests can build a defaults-only instance without touching disk. */
    FrozenSettings() {
    }

    /**
     * A fresh instance holding the built-in defaults, never loaded from or saved to disk by
     * itself: what a setting is before the player changes it (UI host declarations, fixtures).
     */
    public static FrozenSettings defaults() {
        return new FrozenSettings();
    }

    // No synchronization needed: getInstance() is always called from the main thread during startup,
    // before any background threads are spawned. Post-init access is read-only.
    public static FrozenSettings getInstance() {
        if (instance == null) {
            instance = new FrozenSettings();
            instance.loadSettingsInternal();
            // Masonry (engine) reads the player's UI scale through this seam, never FrozenSettings.
            com.openmason.engine.ui.masonry.MasonryEnvironment.installUiScale(instance::getUiScale);
        }
        return instance;
    }
    
    // ─── Persistence ──────────────────────────────────────────────────────────
    //
    // One declarative table drives both save and load, so adding a setting means
    // adding exactly one row. Reads route through the setters wherever one
    // exists, so a hand-edited file gets the same clamping, validation and side
    // effects as a change made through the settings menu.

    private record Field(String key,
                         BiConsumer<FrozenSettings, ObjectNode> write,
                         BiConsumer<FrozenSettings, JsonNode> read) {}

    private static final List<Field> PERSISTED = List.of(
            intField("windowWidth", s -> s.windowWidth, (s, v) -> s.windowWidth = v),
            intField("windowHeight", s -> s.windowHeight, (s, v) -> s.windowHeight = v),
            floatField("masterVolume", FrozenSettings::getMasterVolume, FrozenSettings::setMasterVolume),
            floatField("musicVolume", FrozenSettings::getMusicVolume, FrozenSettings::setMusicVolume),
            boolField("musicEnabled", FrozenSettings::getMusicEnabled, FrozenSettings::setMusicEnabled),
            stringField("preferredLook", FrozenSettings::getPreferredLook, FrozenSettings::setPreferredLook),
            stringField("crosshairStyle", FrozenSettings::getCrosshairStyle, FrozenSettings::setCrosshairStyle),
            floatField("crosshairSize", FrozenSettings::getCrosshairSize, FrozenSettings::setCrosshairSize),
            floatField("crosshairThickness", FrozenSettings::getCrosshairThickness, FrozenSettings::setCrosshairThickness),
            floatField("crosshairGap", FrozenSettings::getCrosshairGap, FrozenSettings::setCrosshairGap),
            floatField("crosshairOpacity", FrozenSettings::getCrosshairOpacity, FrozenSettings::setCrosshairOpacity),
            floatField("crosshairColorR", s -> s.crosshairColorR, (s, v) -> s.crosshairColorR = v),
            floatField("crosshairColorG", s -> s.crosshairColorG, (s, v) -> s.crosshairColorG = v),
            floatField("crosshairColorB", s -> s.crosshairColorB, (s, v) -> s.crosshairColorB = v),
            boolField("crosshairOutline", FrozenSettings::getCrosshairOutline, FrozenSettings::setCrosshairOutline),
            boolField("leafTransparency", FrozenSettings::getLeafTransparency, FrozenSettings::setLeafTransparency),
            // Persisted as "cosmeticShapes" since 2026-12-03 (renamed from Connected Shapes, off by default, only
            // cosmetic shapes): the old "connectedShapes" key, written true for everyone by the old default, is
            // ignored once instead of keeping every existing install on.
            boolField("cosmeticShapes", FrozenSettings::getCosmeticShapes, FrozenSettings::setCosmeticShapes),
            boolField("waterShaderEnabled", FrozenSettings::getWaterShaderEnabled, FrozenSettings::setWaterShaderEnabled),
            stringField("cloudQuality", FrozenSettings::getCloudQuality, FrozenSettings::setCloudQuality),
            boolField("godRaysEnabled", FrozenSettings::getGodRaysEnabled, FrozenSettings::setGodRaysEnabled),
            boolField("bloomEnabled", FrozenSettings::getBloomEnabled, FrozenSettings::setBloomEnabled),
            boolField("ambientOcclusionEnabled", FrozenSettings::getAmbientOcclusionEnabled,
                FrozenSettings::setAmbientOcclusionEnabled),
            stringField("antiAliasing", FrozenSettings::getAntiAliasing, FrozenSettings::setAntiAliasing),
            stringField("toneMapping", FrozenSettings::getToneMapping, FrozenSettings::setToneMapping),
            boolField("shadowsEnabled", FrozenSettings::getShadowsEnabled, FrozenSettings::setShadowsEnabled),
            boolField("playerNameTagsEnabled", FrozenSettings::getPlayerNameTagsEnabled, FrozenSettings::setPlayerNameTagsEnabled),
            boolField("pauseSingleplayerWorld", FrozenSettings::getPauseSingleplayerWorld, FrozenSettings::setPauseSingleplayerWorld),
            boolField("hideArmWithHud", FrozenSettings::getHideArmWithHud, FrozenSettings::setHideArmWithHud),
            boolField("particlesEnabled", FrozenSettings::getParticlesEnabled, FrozenSettings::setParticlesEnabled),
            floatField("particleDensity", FrozenSettings::getParticleDensity, FrozenSettings::setParticleDensity),
            boolField("liveMenuBackground", FrozenSettings::getLiveMenuBackground, FrozenSettings::setLiveMenuBackground),
            stringField("shadowQuality", FrozenSettings::getShadowQuality, FrozenSettings::setShadowQuality),
            intField("shadowDistance", FrozenSettings::getShadowDistance, FrozenSettings::setShadowDistance),
            intField("maxLightSources", FrozenSettings::getMaxLightSources, FrozenSettings::setMaxLightSources),
            boolField("smoothLightingEnabled", FrozenSettings::getSmoothLightingEnabled, FrozenSettings::setSmoothLightingEnabled),
            intField("renderDistance", FrozenSettings::getRenderDistance, FrozenSettings::setRenderDistance),
            intField("lodDistance", FrozenSettings::getLodDistance, FrozenSettings::setLodDistance),
            intField("verticalRenderDistance", FrozenSettings::getVerticalRenderDistance, FrozenSettings::setVerticalRenderDistance),
            boolField("lodEnabled", FrozenSettings::getLodEnabled, FrozenSettings::setLodEnabled),
            stringField("lodQuality", FrozenSettings::getLodQuality, FrozenSettings::setLodQuality),
            boolField("vsyncEnabled", FrozenSettings::isVsyncEnabled, FrozenSettings::setVsyncEnabled),
            intField("maxFps", FrozenSettings::getMaxFps, FrozenSettings::setMaxFps),
            intField("multiplayerPort", FrozenSettings::getMultiplayerPort, FrozenSettings::setMultiplayerPort),
            stringField("lastJoinHost", FrozenSettings::getLastJoinHost, FrozenSettings::setLastJoinHost),
            stringField("multiplayerUsername", FrozenSettings::getMultiplayerUsername, FrozenSettings::setMultiplayerUsername),
            floatField("uiScale", FrozenSettings::getUiScale, FrozenSettings::setUiScale),
            boolField("reducedMotion", FrozenSettings::isReducedMotion, FrozenSettings::setReducedMotion),
            floatField("uiTextScale", FrozenSettings::getUiTextScale, FrozenSettings::setUiTextScale),
            bindingsField("uiBindings"));

    /** {@code {"ui.submit": ["key:257", ...], ...}}; written only when the player remapped something. */
    private static Field bindingsField(String key) {
        return new Field(key, (s, node) -> {
            if (!s.uiBindings.isEmpty()) {
                ObjectNode o = node.putObject(key);
                s.uiBindings.forEach((action, list) -> {
                    var arr = o.putArray(action);
                    list.forEach(arr::add);
                });
            }
        }, (s, node) -> {
            if (!node.isObject()) {
                logger.warn("Ignoring invalid value for setting '{}': {}", key, node);
                return;
            }
            Map<String, List<String>> read = new java.util.LinkedHashMap<>();
            node.properties().forEach(e -> {
                if (e.getValue().isArray()) {
                    List<String> entries = new java.util.ArrayList<>();
                    e.getValue().forEach(v -> {
                        if (v.isTextual()) {
                            entries.add(v.textValue());
                        }
                    });
                    read.put(e.getKey(), entries);
                }
            });
            s.setUiBindings(read);
        });
    }

    private static Field intField(String key, Function<FrozenSettings, Integer> get, BiConsumer<FrozenSettings, Integer> set) {
        return new Field(key, (s, node) -> node.put(key, get.apply(s)),
                reader(key, n -> n.canConvertToInt() ? n.intValue() : null, set));
    }

    private static Field floatField(String key, Function<FrozenSettings, Float> get, BiConsumer<FrozenSettings, Float> set) {
        return new Field(key, (s, node) -> node.put(key, get.apply(s)),
                reader(key, n -> n.isNumber() ? n.floatValue() : null, set));
    }

    private static Field boolField(String key, Function<FrozenSettings, Boolean> get, BiConsumer<FrozenSettings, Boolean> set) {
        return new Field(key, (s, node) -> node.put(key, get.apply(s)),
                reader(key, n -> n.isBoolean() ? n.booleanValue() : null, set));
    }

    private static Field stringField(String key, Function<FrozenSettings, String> get, BiConsumer<FrozenSettings, String> set) {
        return new Field(key, (s, node) -> node.put(key, get.apply(s)),
                reader(key, n -> n.isTextual() ? n.textValue() : null, set));
    }

    /** Wraps a typed parse + setter pair, skipping (and reporting) values of the wrong JSON type. */
    private static <T> BiConsumer<FrozenSettings, JsonNode> reader(String key,
                                                             Function<JsonNode, T> parse,
                                                             BiConsumer<FrozenSettings, T> set) {
        return (settings, node) -> {
            T value = parse.apply(node);
            if (value == null) {
                logger.warn("Ignoring invalid value for setting '{}': {}", key, node);
            } else {
                set.accept(settings, value);
            }
        };
    }

    /** Serialises the current values — exactly what {@link #saveSettings()} writes to disk. */
    ObjectNode toJson() {
        ObjectNode root = MAPPER.createObjectNode();
        PERSISTED.forEach(field -> field.write().accept(this, root));
        return root;
    }

    /** Applies every recognised key present in {@code root}; absent and unknown keys are left alone. */
    void apply(JsonNode root) {
        if (root == null || !root.isObject()) {
            logger.warn("FrozenSettings file is not a JSON object; keeping defaults");
            return;
        }
        for (Field field : PERSISTED) {
            JsonNode node = root.get(field.key());
            if (node != null && !node.isNull()) {
                field.read().accept(this, node);
            }
        }
        if (preferredLook == null) migrateLegacyLook(root);
    }

    /**
     * Converts the pre-#459 cosmetic keys into {@link #preferredLook}, once (the old keys are not written again). Older
     * files also stored hair in the single hat slot; an explicit hair choice wins over that.
     */
    void migrateLegacyLook(JsonNode root) {
        String hat = root.path("selectedHat").isTextual() ? root.path("selectedHat").textValue() : null;
        String hair = root.path("selectedHair").isTextual() ? root.path("selectedHair").textValue() : null;
        String accessory = root.path("selectedAccessory").isTextual() ? root.path("selectedAccessory").textValue() : null;
        if (hat == null && hair == null && accessory == null) return;
        try {
            var catalog = com.stonebreak.player.appearance.CosmeticCatalog.get();
            var look = com.stonebreak.player.appearance.PlayerAppearance.defaults(catalog);
            var hatItem = catalog.item(hat);
            if (hatItem != null && hatItem.slot().equals("hair")) {
                if (hair == null) hair = hat;
                hat = null;
            }
            look = withLegacy(catalog, look, "hat", hat);
            look = withLegacy(catalog, look, "hair", hair);
            look = withLegacy(catalog, look, "accessory", accessory);
            preferredLook = look.toJson();
            logger.info("Converted the old cosmetic settings into the preferred look");
        } catch (RuntimeException | LinkageError e) {
            logger.warn("Could not convert the old cosmetic settings: {}", e.toString());
        }
    }

    private static com.stonebreak.player.appearance.PlayerAppearance withLegacy(
            com.stonebreak.player.appearance.CosmeticCatalog catalog,
            com.stonebreak.player.appearance.PlayerAppearance look, String slot, String id) {
        var item = catalog.item(id);
        return item != null && item.slot().equals(slot) ? look.withItem(slot, item.id()) : look;
    }

    public void saveSettings() {
        try {
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(SETTINGS_FILE.toFile(), toJson());
            logger.info("FrozenSettings saved to {}", SETTINGS_FILE);
        } catch (IOException e) {
            logger.error("Failed to save settings to {}", SETTINGS_FILE, e);
        }
        for (Runnable l : saveListeners) {
            l.run();
        }
    }

    private final List<Runnable> saveListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Called after every save, whichever screen saved: UI data sources re-read settings here (#289). */
    public void addSaveListener(Runnable listener) {
        saveListeners.add(listener);
    }

    public void loadSettings() {
        loadSettingsInternal();
    }

    private void loadSettingsInternal() {
        if (!Files.exists(SETTINGS_FILE)) {
            logger.info("FrozenSettings file not found, using defaults");
            return;
        }
        try {
            apply(MAPPER.readTree(SETTINGS_FILE.toFile()));
            logger.info("FrozenSettings loaded from {}", SETTINGS_FILE);
        } catch (IOException e) {
            logger.error("Failed to load settings from {}; keeping defaults", SETTINGS_FILE, e);
        }
    }

    // Getters
    public int getWindowWidth() { return windowWidth; }
    public int getWindowHeight() { return windowHeight; }
    public float getMasterVolume() { return masterVolume; }
    public float getMusicVolume() { return musicVolume; }
    public boolean getMusicEnabled() { return musicEnabled; }

    // Player model getters
    /** The preferred look's omlook JSON, or null = the catalog's defaults (#459). */
    public String getPreferredLook() { return preferredLook; }
    
    // Crosshair getters
    public String getCrosshairStyle() { return crosshairStyle; }
    public float getCrosshairSize() { return crosshairSize; }
    public float getCrosshairThickness() { return crosshairThickness; }
    public float getCrosshairGap() { return crosshairGap; }
    public float getCrosshairOpacity() { return crosshairOpacity; }
    public float getCrosshairColorR() { return crosshairColorR; }
    public float getCrosshairColorG() { return crosshairColorG; }
    public float getCrosshairColorB() { return crosshairColorB; }
    public boolean getCrosshairOutline() { return crosshairOutline; }

    // Quality getters
    public boolean getLeafTransparency() { return leafTransparency; }
    /**
     * Cube blocks take the cosmetic neighbour shape their SBO's multipart table gives them (rounded
     * leaves), drawn by the native mesher within the detail radius (cubes beyond it and in the LOD),
     * and the crack overlay follows it. Off by default. Never collision, which every client must
     * agree on; non-cube shapes (the spiked wall's joined arms) are the block's real form and are
     * always drawn.
     */
    public boolean getCosmeticShapes() { return cosmeticShapes; }
    public boolean getWaterShaderEnabled() { return waterShaderEnabled; }
    public String getCloudQuality() { return cloudQuality; }
    public boolean getGodRaysEnabled() { return godRaysEnabled; }
    public boolean getBloomEnabled() { return bloomEnabled; }

    /**
     * Whether the sun's glow is drawn this session: the saved {@link #getBloomEnabled()}, unless
     * {@code -Dstonebreak.bloom=off} switches it off for this run only (sky captures, A/B tests).
     * Never saved.
     */
    public boolean isBloomActive() {
        return bloomEnabled && !BLOOM_DEV_OFF;
    }

    public boolean getAmbientOcclusionEnabled() { return ambientOcclusionEnabled; }
    /** The saved anti-aliasing mode, one of {@link #ANTI_ALIASING_MODES}. */
    public String getAntiAliasing() { return antiAliasing; }
    /** The saved tone curve, one of {@link #TONE_MAPPINGS}. */
    public String getToneMapping() { return toneMapping; }

    /**
     * Whether screen-space ambient occlusion runs this session: the saved setting unless
     * {@code -Dstonebreak.ao=on|off} forces it for this run only. Never saved.
     */
    public boolean isAmbientOcclusionActive() {
        return devOverride(AO_DEV, ambientOcclusionEnabled);
    }

    /**
     * The anti-aliasing mode this session ({@link #ANTI_ALIASING_MODES}): the saved setting unless
     * {@code -Dstonebreak.aa=off|fxaa|smaa|taa} forces one for this run only ({@code on} = fxaa). Never saved.
     */
    public String antiAliasingMode() {
        String dev = AA_DEV.toLowerCase(java.util.Locale.ROOT);
        if ("on".equals(dev) || "true".equals(dev)) return "fxaa";
        if ("false".equals(dev)) return "off";
        return indexOf(ANTI_ALIASING_MODES, dev) >= 0 ? dev : antiAliasing;
    }

    /**
     * The tone curve this session ({@link #TONE_MAPPINGS}): the saved setting unless {@code -Dstonebreak.tonemap=
     * aces|agx} forces one for this run only. Never saved.
     */
    public String toneMappingMode() {
        String dev = TONEMAP_DEV.toLowerCase(java.util.Locale.ROOT);
        return indexOf(TONE_MAPPINGS, dev) >= 0 ? dev : toneMapping;
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(value)) return i;
        return -1;
    }

    private static boolean devOverride(String value, boolean saved) {
        if ("on".equalsIgnoreCase(value) || "true".equalsIgnoreCase(value)) return true;
        if ("off".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) return false;
        return saved;
    }

    public boolean getShadowsEnabled() { return shadowsEnabled; }
    public boolean getPlayerNameTagsEnabled() { return playerNameTagsEnabled; }
    public boolean getPauseSingleplayerWorld() { return pauseSingleplayerWorld; }
    public boolean getHideArmWithHud() { return hideArmWithHud; }
    public boolean getParticlesEnabled() { return particlesEnabled; }
    public float getParticleDensity() { return particleDensity; }
    public boolean getLiveMenuBackground() { return liveMenuBackground; }
    public String getShadowQuality() { return shadowQuality; }
    public int getShadowDistance() { return shadowDistance; }
    public int getMaxLightSources() { return maxLightSources; }
    public boolean getSmoothLightingEnabled() { return smoothLightingEnabled; }

    // Performance / advanced getters
    public int getRenderDistance() { return renderDistance; }
    public int getLodDistance() { return lodDistance; }
    /** Vertical render distance in blocks ({@link #MIN_VERTICAL_RENDER_DISTANCE}..{@link #MAX_VERTICAL_RENDER_DISTANCE}). */
    public int getVerticalRenderDistance() { return verticalRenderDistance; }
    public boolean getLodEnabled() { return lodEnabled; }
    public String getLodQuality() { return lodQuality; }
    public boolean isVsyncEnabled() { return vsyncEnabled; }

    // Multiplayer getters/setters
    public int getMultiplayerPort() { return multiplayerPort; }
    public void setMultiplayerPort(int port) { this.multiplayerPort = port; }
    public String getLastJoinHost() { return lastJoinHost; }
    public void setLastJoinHost(String host) { this.lastJoinHost = host == null ? "" : host; }
    public String getMultiplayerUsername() { return multiplayerUsername; }
    public void setMultiplayerUsername(String name) {
        this.multiplayerUsername = (name == null || name.isBlank()) ? "Player" : name;
    }
    
    // Setters
    public void setResolution(int width, int height) {
        this.windowWidth = width;
        this.windowHeight = height;
    }
    
    public void setMasterVolume(float volume) {
        this.masterVolume = Math.max(0.0f, Math.min(1.0f, volume));
    }

    public void setMusicVolume(float volume) {
        this.musicVolume = Math.max(0.0f, Math.min(1.0f, volume));
    }

    public void setMusicEnabled(boolean enabled) {
        this.musicEnabled = enabled;
    }

    public void setPreferredLook(String lookJson) {
        this.preferredLook = lookJson == null || lookJson.isBlank() ? null : lookJson;
    }

    // Crosshair setters
    public void setCrosshairStyle(String style) {
        this.crosshairStyle = style;
    }
    
    public void setCrosshairSize(float size) {
        this.crosshairSize = Math.max(4.0f, Math.min(64.0f, size));
    }
    
    public void setCrosshairThickness(float thickness) {
        this.crosshairThickness = Math.max(1.0f, Math.min(8.0f, thickness));
    }
    
    public void setCrosshairGap(float gap) {
        this.crosshairGap = Math.max(0.0f, Math.min(16.0f, gap));
    }
    
    public void setCrosshairOpacity(float opacity) {
        this.crosshairOpacity = Math.max(0.1f, Math.min(1.0f, opacity));
    }
    
    public void setCrosshairColor(float r, float g, float b) {
        this.crosshairColorR = Math.max(0.0f, Math.min(1.0f, r));
        this.crosshairColorG = Math.max(0.0f, Math.min(1.0f, g));
        this.crosshairColorB = Math.max(0.0f, Math.min(1.0f, b));
    }
    
    public void setCrosshairOutline(boolean outline) {
        this.crosshairOutline = outline;
    }

    // Quality setters
    public void setLeafTransparency(boolean leafTransparency) {
        this.leafTransparency = leafTransparency;
    }

    public void setCosmeticShapes(boolean cosmeticShapes) {
        this.cosmeticShapes = cosmeticShapes;
    }

    public void setWaterShaderEnabled(boolean waterShaderEnabled) {
        this.waterShaderEnabled = waterShaderEnabled;
    }

    public void setCloudQuality(String quality) {
        this.cloudQuality = com.stonebreak.rendering.gameWorld.clouds.CloudQuality.parse(quality).name();
    }

    public void setGodRaysEnabled(boolean godRaysEnabled) {
        this.godRaysEnabled = godRaysEnabled;
    }

    public void setBloomEnabled(boolean bloomEnabled) {
        this.bloomEnabled = bloomEnabled;
    }

    public void setAmbientOcclusionEnabled(boolean ambientOcclusionEnabled) {
        this.ambientOcclusionEnabled = ambientOcclusionEnabled;
    }

    /** Sets the anti-aliasing mode (one of {@link #ANTI_ALIASING_MODES}; anything else is off). Applies live. */
    public void setAntiAliasing(String mode) {
        String m = mode == null ? "" : mode.toLowerCase(java.util.Locale.ROOT);
        if (indexOf(ANTI_ALIASING_MODES, m) < 0) {
            logger.warn("Invalid anti-aliasing mode '{}'; defaulting to off", mode);
            m = "off";
        }
        this.antiAliasing = m;
    }

    /** Sets the tone curve (one of {@link #TONE_MAPPINGS}; anything else is ACES). Applies live. */
    public void setToneMapping(String curve) {
        String c = curve == null ? "" : curve.toLowerCase(java.util.Locale.ROOT);
        if (indexOf(TONE_MAPPINGS, c) < 0) {
            logger.warn("Invalid tone mapping '{}'; defaulting to aces", curve);
            c = "aces";
        }
        this.toneMapping = c;
    }

    public void setShadowsEnabled(boolean shadowsEnabled) {
        this.shadowsEnabled = shadowsEnabled;
    }

    public void setPlayerNameTagsEnabled(boolean playerNameTagsEnabled) {
        this.playerNameTagsEnabled = playerNameTagsEnabled;
    }

    public void setPauseSingleplayerWorld(boolean pauseSingleplayerWorld) {
        this.pauseSingleplayerWorld = pauseSingleplayerWorld;
    }

    public void setHideArmWithHud(boolean hideArmWithHud) {
        this.hideArmWithHud = hideArmWithHud;
    }

    public void setParticlesEnabled(boolean particlesEnabled) {
        this.particlesEnabled = particlesEnabled;
    }

    /** Particle density, clamped to 0.25..1 (non-finite values keep the current density). */
    public void setParticleDensity(float particleDensity) {
        if (Float.isFinite(particleDensity)) {
            this.particleDensity = Math.clamp(particleDensity, 0.25f, 1.0f);
        }
    }

    public void setLiveMenuBackground(boolean liveMenuBackground) {
        this.liveMenuBackground = liveMenuBackground;
    }

    /** Shadow map quality tier; invalid values fall back to MEDIUM. Read live by the shadow pass. */
    public void setShadowQuality(String quality) {
        if ("LOW".equals(quality) || "MEDIUM".equals(quality) || "HIGH".equals(quality)) {
            this.shadowQuality = quality;
        } else {
            logger.warn("Invalid shadow quality '{}'; defaulting to MEDIUM", quality);
            this.shadowQuality = "MEDIUM";
        }
    }

    public void setMaxLightSources(int value) {
        this.maxLightSources = Math.clamp(value, 4, 1024);
    }

    /** Shadow reach in blocks, clamped to [MIN_SHADOW_DISTANCE, MAX_SHADOW_DISTANCE]. Applies live. */
    public void setShadowDistance(int value) {
        this.shadowDistance = Math.max(MIN_SHADOW_DISTANCE, Math.min(MAX_SHADOW_DISTANCE, value));
    }

    /**
     * Toggles baked smooth lighting (per-vertex AO + soft sky gradients). Pushes the
     * flag to the engine mesh sampler immediately; already-built chunk meshes keep
     * their old lighting until rebuilt (the settings menu triggers that rebuild).
     */
    public void setSmoothLightingEnabled(boolean value) {
        this.smoothLightingEnabled = value;
    }

    public void setRenderDistance(int value) {
        this.renderDistance = Math.max(com.stonebreak.world.operations.WorldConfiguration.MIN_RENDER_DISTANCE,
                Math.min(com.stonebreak.world.operations.WorldConfiguration.MAX_RENDER_DISTANCE, value));
    }

    /** Clamped to {@link #MIN_VERTICAL_RENDER_DISTANCE}..{@link #MAX_VERTICAL_RENDER_DISTANCE}, snapped to whole cubes. */
    public void setVerticalRenderDistance(int blocks) {
        this.verticalRenderDistance = clampVerticalRenderDistance(blocks);
    }

    public static int clampVerticalRenderDistance(int blocks) {
        int clamped = Math.max(MIN_VERTICAL_RENDER_DISTANCE, Math.min(MAX_VERTICAL_RENDER_DISTANCE, blocks));
        int step = VERTICAL_RENDER_DISTANCE_STEP;
        return Math.max(MIN_VERTICAL_RENDER_DISTANCE, Math.round(clamped / (float) step) * step);
    }

    public void setLodDistance(int value) {
        this.lodDistance = Math.max(com.stonebreak.world.operations.WorldConfiguration.MIN_LOD_RANGE,
                Math.min(com.stonebreak.world.operations.WorldConfiguration.MAX_LOD_RANGE, value));
    }

    public void setLodEnabled(boolean value) {
        this.lodEnabled = value;
    }

    /** FastLOD fidelity preset; unknown names fall back to the default (MEDIUM). */
    public void setLodQuality(String quality) {
        this.lodQuality = com.stonebreak.world.fastlod.FastLodQuality.parse(quality).name();
    }

    /**
     * Enables or disables VSync. Takes effect on the next call to
     * {@link com.stonebreak.core.Main#applyVsyncSetting()} (i.e. live).
     */
    public void setVsyncEnabled(boolean value) {
        this.vsyncEnabled = value;
    }

    /** Max FPS cap. {@link #MAX_MAX_FPS} means Unlimited (no cap). */
    public int getMaxFps() { return maxFps; }

    /** True when the Max FPS setting is at its Unlimited sentinel value. */
    public boolean isMaxFpsUnlimited() { return maxFps >= MAX_MAX_FPS; }

    /**
     * Sets the Max FPS cap, clamped to [{@link #MIN_MAX_FPS}, {@link #MAX_MAX_FPS}].
     * The value {@link #MAX_MAX_FPS} is treated as Unlimited. The manual frame
     * limiter picks up the new value on the next frame, so this applies live.
     */
    public void setMaxFps(int value) {
        this.maxFps = Math.max(MIN_MAX_FPS, Math.min(MAX_MAX_FPS, value));
    }

    public float getUiScale() { return uiScale; }

    /** Steady caret, no decorative UI motion (#288). */
    public boolean isReducedMotion() { return reducedMotion; }

    public void setReducedMotion(boolean reducedMotion) { this.reducedMotion = reducedMotion; }

    /** Font-size multiplier on top of the UI scale, 0.5–3 (#288). */
    public float getUiTextScale() { return uiTextScale; }

    public void setUiTextScale(float scale) {
        this.uiTextScale = Float.isFinite(scale) ? Math.max(0.5f, Math.min(3.0f, scale)) : 1.0f;
    }

    /** Remapped UI bindings in {@code UiActionMap} wire form; empty means the defaults. */
    public Map<String, List<String>> getUiBindings() { return uiBindings; }

    public void setUiBindings(Map<String, List<String>> bindings) {
        Map<String, List<String>> copy = new java.util.LinkedHashMap<>();
        if (bindings != null) {
            bindings.forEach((k, v) -> copy.put(k, List.copyOf(v)));
        }
        this.uiBindings = java.util.Collections.unmodifiableMap(copy);
    }

    public void setUiScale(float scale) {
        this.uiScale = Math.max(0.5f, Math.min(2.0f, scale));
    }

    // Helper methods
    /** The presets, then the custom size (a window resized by hand) when there is one. */
    public int[][] getAvailableResolutions() {
        int[] custom = presetIndex() < 0 ? new int[] {windowWidth, windowHeight} : customResolution;
        if (custom == null) {
            return RESOLUTIONS;
        }
        int[][] all = java.util.Arrays.copyOf(RESOLUTIONS, RESOLUTIONS.length + 1);
        all[RESOLUTIONS.length] = custom;
        return all;
    }

    /** True when entry {@code index} of {@link #getAvailableResolutions()} is the custom size, not a preset. */
    public static boolean isCustomResolution(int index) {
        return index == RESOLUTIONS.length;
    }
    
    public String getCurrentResolutionString() {
        return windowWidth + "x" + windowHeight;
    }
    
    /** The current size's place in {@link #getAvailableResolutions()}. */
    public int getCurrentResolutionIndex() {
        int preset = presetIndex();
        return preset >= 0 ? preset : RESOLUTIONS.length;
    }

    /** The preset matching the current size, or -1 when the size is custom. */
    private int presetIndex() {
        for (int i = 0; i < RESOLUTIONS.length; i++) {
            if (RESOLUTIONS[i][0] == windowWidth && RESOLUTIONS[i][1] == windowHeight) {
                return i;
            }
        }
        return -1;
    }
    
    public void setResolutionByIndex(int index) {
        int[][] available = getAvailableResolutions();
        if (index >= 0 && index < available.length) {
            if (presetIndex() < 0) {
                customResolution = new int[] {windowWidth, windowHeight};
            }
            setResolution(available[index][0], available[index][1]);
        }
    }
}