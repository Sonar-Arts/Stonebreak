package com.stonebreak.config;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.settings.SettingSpec;
import com.stonebreak.abi.OptionsAbi;
import com.stonebreak.abi.OptionsAbi.sbg_setting;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.openmason.engine.settings.Setting;
import com.openmason.engine.settings.SettingsStore;
import com.stonebreak.rendering.gameWorld.clouds.CloudQuality;
import com.stonebreak.world.operations.WorldConfiguration;

import static com.openmason.engine.settings.SettingSpec.bool;
import static com.openmason.engine.settings.SettingSpec.choice;
import static com.openmason.engine.settings.SettingSpec.integer;
import static com.openmason.engine.settings.SettingSpec.lists;
import static com.openmason.engine.settings.SettingSpec.number;
import static com.openmason.engine.settings.SettingSpec.optionalText;
import static com.openmason.engine.settings.SettingSpec.text;

/**
 * The player's settings: which there are, their defaults and what they mean to the game. Values, ranges, the file
 * ({@code settings.json}) and change notification are the engine's {@link SettingsStore} (OpenMason #138).
 */
public class Settings {
    private static final Logger logger = LoggerFactory.getLogger(Settings.class);

    private static Settings instance;
    private static final Path SETTINGS_FILE = Paths.get("settings.json");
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
    
    // ─── The settings, in the order the file lists them ──────────────────────────
    //
    // Adding one = one line in libstonebreak's options.cpp, which has its range, choices and default, and here its field, getter and setter.

    public static final int MIN_SHADOW_DISTANCE = OptionsAbi.SBG_MIN_SHADOW_DISTANCE;
    public static final int MAX_SHADOW_DISTANCE = OptionsAbi.SBG_MAX_SHADOW_DISTANCE;
    /** The shadow map tiers, in the settings button's order. */
    public static final List<String> SHADOW_QUALITIES = List.of("LOW", "MEDIUM", "HIGH");
    /**
     * "Max Light Sources": how many torches, campfires and other point lights are drawn at once, nearest first.
     * The most is what the engine's light block holds (its shadowed near lights and its plain far ones).
     */
    public static final int MIN_LIGHT_SOURCES = OptionsAbi.SBG_MIN_LIGHT_SOURCES;
    public static final int DEFAULT_LIGHT_SOURCES = OptionsAbi.SBG_DEFAULT_LIGHT_SOURCES;
    public static final int MAX_LIGHT_SOURCES = OptionsAbi.SBG_MAX_LIGHT_SOURCES;
    /**
     * "Vertical Render Distance": half-height in blocks of the streaming ellipsoid around the player (cubic
     * world, Y -384..640). The surface band always loads regardless; this is how far above/below the eye
     * caves and sky load. Stepped by whole cubes (32).
     */
    public static final int MIN_VERTICAL_RENDER_DISTANCE = OptionsAbi.SBG_MIN_VERTICAL_RENDER_DISTANCE;
    public static final int MAX_VERTICAL_RENDER_DISTANCE = OptionsAbi.SBG_MAX_VERTICAL_RENDER_DISTANCE;
    public static final int VERTICAL_RENDER_DISTANCE_STEP = OptionsAbi.SBG_VERTICAL_RENDER_DISTANCE_STEP;
    public static final int MIN_MAX_FPS = OptionsAbi.SBG_MIN_MAX_FPS;
    public static final int MAX_MAX_FPS = OptionsAbi.SBG_MAX_MAX_FPS; // sentinel: this value means Unlimited

    private final SettingsStore store = declareAll();

    /** Every setting libstonebreak declares ({@code options.cpp}), in its order, which is that of the file. */
    private static SettingsStore declareAll() {
        SettingsStore store = new SettingsStore();
        try (Arena once = Arena.ofConfined()) {
            MemorySegment at = once.allocate(ValueLayout.ADDRESS);
            int count = OptionsAbi.sbg_settings(at);
            MemorySegment all = at.get(ValueLayout.ADDRESS, 0).reinterpret(sbg_setting.BYTES * count);
            for (int i = 0; i < count; i++) store.add(spec(all, sbg_setting.BYTES * i));
        }
        return store;
    }

    private static SettingSpec<?> spec(MemorySegment s, long at) {
        String name = NativeApi.text(sbg_setting.get_name(s, at)), text = NativeApi.text(sbg_setting.get_text(s, at));
        double min = sbg_setting.get_min(s, at), max = sbg_setting.get_max(s, at), initial = sbg_setting.get_number(s, at);
        // -Dstonebreak.lod.maxRange lets a run look further than players may.
        if (name.equals("lodDistance")) max = WorldConfiguration.MAX_LOD_RANGE;
        int flags = sbg_setting.get_flags(s, at), choices = sbg_setting.get_choice_count(s, at);
        SettingSpec<?> spec = switch (SettingSpec.Type.values()[sbg_setting.get_type(s, at)]) {
            case BOOL -> bool(name, initial != 0);
            case INT -> integer(name, (int) initial).range(min, max).step(sbg_setting.get_step(s, at));
            case FLOAT -> number(name, (float) initial).range(min, max).step(sbg_setting.get_step(s, at));
            case LISTS -> lists(name);
            case TEXT -> {
                if (text == null) yield optionalText(name);
                if (choices == 0) yield text(name, text);
                MemorySegment all = sbg_setting.get_choices(s, at).reinterpret(ValueLayout.ADDRESS.byteSize() * choices);
                yield choice(name, text, IntStream.range(0, choices).mapToObj(i -> NativeApi.text(all.getAtIndex(ValueLayout.ADDRESS, i))).toList());
            }
        };
        return spec.withFlags(flags);
    }

    @SuppressWarnings("unchecked") // each field below names the type its declaration has
    private <T> Setting<T> declared(String name) {
        Setting<?> setting = store.setting(name);
        if (setting == null) throw new IllegalStateException("libstonebreak declares no setting " + name);
        return (Setting<T>) setting;
    }

    private final Setting<Integer> windowWidth = declared("windowWidth");
    private final Setting<Integer> windowHeight = declared("windowHeight");
    private final Setting<Float> masterVolume = declared("masterVolume");
    private final Setting<Float> musicVolume = declared("musicVolume");
    private final Setting<Boolean> musicEnabled = declared("musicEnabled");
    /**
     * The look this machine's player prefers (#459): an omlook JSON record ({@code PlayerAppearance}), what character
     * creation starts from and what a new character on any server begins with; null = the catalog's defaults. The
     * authoritative copy of a player's look is the one the server saves with the player. Older files' three cosmetic
     * keys ({@link #selectedHat} ...) are converted into it once.
     */
    private final Setting<String> preferredLook = declared("preferredLook");

    private final Setting<String> crosshairStyle = declared("crosshairStyle");
    private final Setting<Float> crosshairSize = declared("crosshairSize");
    private final Setting<Float> crosshairThickness = declared("crosshairThickness");
    private final Setting<Float> crosshairGap = declared("crosshairGap");
    private final Setting<Float> crosshairOpacity = declared("crosshairOpacity");
    private final Setting<Float> crosshairColorR = declared("crosshairColorR");
    private final Setting<Float> crosshairColorG = declared("crosshairColorG");
    private final Setting<Float> crosshairColorB = declared("crosshairColorB");
    private final Setting<Boolean> crosshairOutline = declared("crosshairOutline");

    private final Setting<Boolean> leafTransparency = declared("leafTransparency");
    // Persisted as "cosmeticShapes" since 2026-12-03 (renamed from Connected Shapes, off by default, only
    // cosmetic shapes): the old "connectedShapes" key, written true for everyone by the old default, is
    // ignored instead of keeping every existing install on.
    private final Setting<Boolean> cosmeticShapes = declared("cosmeticShapes");
    private final Setting<Boolean> waterShaderEnabled = declared("waterShaderEnabled");
    /** How finely the clouds are drawn, or not at all ({@link CloudQuality}). */
    private final Setting<String> cloudQuality = declared("cloudQuality");
    private final Setting<Boolean> godRaysEnabled = declared("godRaysEnabled");
    /** The sun's glow: the painted sky's aureole round it (golden hour to blue hour), the land haze that matches it and the god-ray pass, and the post stack's bloom (OpenMason #127). */
    private final Setting<Boolean> bloomEnabled = declared("bloomEnabled");
    /** Screen-space ambient occlusion over the terrain's ambient light (engine post stack, OpenMason #127). Off by default. */
    private final Setting<Boolean> ambientOcclusionEnabled = declared("ambientOcclusionEnabled");
    /** Anti-aliasing of the world image (engine post stack, OpenMason #127). Off by default. */
    private final Setting<String> antiAliasing = declared("antiAliasing");
    private final Setting<String> toneMapping = declared("toneMapping");
    private final Setting<Boolean> shadowsEnabled = declared("shadowsEnabled");

    // HUD / multiplayer — show floating username tags above remote players' heads.
    private final Setting<Boolean> playerNameTagsEnabled = declared("playerNameTagsEnabled");
    // Singleplayer only: freeze the world (both the client view and the integrated server) while
    // the pause menu is open. Off by default — the world keeps running, as it does in multiplayer.
    private final Setting<Boolean> pauseSingleplayerWorld = declared("pauseSingleplayerWorld");
    // F1 (hide HUD) also hides the first-person arm and held item. Off by default — the arm stays.
    private final Setting<Boolean> hideArmWithHud = declared("hideArmWithHud");
    // Particle FX (Stonebreak#436): on/off, and a density 0.25..1 every FX's "density" parameter starts at
    // (shipped FX bind it to their emission), so lower settings thin every effect.
    private final Setting<Boolean> particlesEnabled = declared("particlesEnabled");
    private final Setting<Float> particleDensity = declared("particleDensity");
    /** The main menu's live world backdrop (a quiet simulated world flown by a drone camera). */
    private final Setting<Boolean> liveMenuBackground = declared("liveMenuBackground");

    // Lighting quality — shadow map tier, shadow reach in blocks, and baked smooth lighting (per-vertex AO + soft
    // sky gradients). Shadow quality/distance are read live by the shadow pass each frame; smooth lighting is
    // pushed to the engine mesh sampler (getInstance) and needs a chunk rebuild.
    private final Setting<String> shadowQuality = declared("shadowQuality");
    private final Setting<Integer> shadowDistance = declared("shadowDistance");
    /** Point lights drawn at once; read live by the light selection each frame ({@code DynamicLights}). */
    private final Setting<Integer> maxLightSources = declared("maxLightSources");
    private final Setting<Boolean> smoothLightingEnabled = declared("smoothLightingEnabled");

    // Performance + advanced settings — defaults sourced from WorldConfiguration to avoid drift.
    private final Setting<Integer> renderDistance = declared("renderDistance");
    private final Setting<Integer> lodDistance = declared("lodDistance");
    private final Setting<Integer> verticalRenderDistance = declared("verticalRenderDistance");
    private final Setting<Boolean> lodEnabled = declared("lodEnabled");
    /** Far-terrain fidelity preset name ({@link com.stonebreak.world.fastlod.FastLodQuality}). */
    private final Setting<String> lodQuality = declared("lodQuality");

    // VSync — when true, GLFW caps to display refresh and the manual FPS
    // limiter is bypassed. Default ON: most users expect tear-free output and
    // ZGC keeps frame pacing stable.
    private final Setting<Boolean> vsyncEnabled = declared("vsyncEnabled");
    // Max FPS — upper bound enforced by the manual frame limiter, independent of
    // VSync (the lowest active cap wins). A value of MAX_MAX_FPS means "Unlimited"
    // (no cap). Default 240 keeps high-refresh displays fast without running wild.
    private final Setting<Integer> maxFps = declared("maxFps");

    private final Setting<Integer> multiplayerPort = declared("multiplayerPort");
    private final Setting<String> lastJoinHost = declared("lastJoinHost");
    private final Setting<String> multiplayerUsername = declared("multiplayerUsername");

    // UI scaling factor applied to all HUD and menu elements.
    private final Setting<Float> uiScale = declared("uiScale");
    // Accessibility and UI input (#288): honoured by every UI document (engine UiPreferences,
    // UiActionMap). Off/1.0/defaults keep today's behaviour.
    private final Setting<Boolean> reducedMotion = declared("reducedMotion");
    private final Setting<Float> uiTextScale = declared("uiTextScale");
    /** UI action bindings in UiActionMap wire form ("ui.submit" → ["key:257", "pad:0"]); empty = defaults, not written. */
    private final Setting<Map<String, List<String>>> uiBindings = declared("uiBindings");

    /** The clouds' switch before {@link #cloudQuality}; false becomes its OFF once ({@link #load}). */
    private final Setting<Boolean> cloudsEnabled = declared("cloudsEnabled");
    // The pre-#459 cosmetic keys, read once to make the preferred look and not written again.
    private final Setting<String> selectedHat = declared("selectedHat");
    private final Setting<String> selectedHair = declared("selectedHair");
    private final Setting<String> selectedAccessory = declared("selectedAccessory");

    /** The sizes to choose from, smallest first. */
    private static final int[][] RESOLUTIONS = resolutions();

    private static int[][] resolutions() {
        try (Arena once = Arena.ofConfined()) {
            MemorySegment at = once.allocate(ValueLayout.ADDRESS);
            int[][] sizes = new int[OptionsAbi.sbg_resolutions(at)][];
            MemorySegment all = at.get(ValueLayout.ADDRESS, 0).reinterpret(8L * sizes.length);
            for (int i = 0; i < sizes.length; i++) sizes[i] = all.asSlice(8L * i, 8).toArray(ValueLayout.JAVA_INT);
            return sizes;
        }
    }

    /** The last size that is not a preset, kept while a preset is chosen so it can be picked again; null = none. */
    private int[] customResolution;
    
    /** Package-private so tests can build a defaults-only instance without touching disk. */
    Settings() {
    }

    /**
     * A fresh instance holding the built-in defaults, never loaded from or saved to disk by
     * itself: what a setting is before the player changes it (UI host declarations, fixtures).
     */
    public static Settings defaults() {
        return new Settings();
    }

    // No synchronization needed: getInstance() is first called from the main thread during startup,
    // before any background threads are spawned.
    public static Settings getInstance() {
        if (instance == null) {
            instance = new Settings();
            instance.load(SETTINGS_FILE);
            // Masonry (engine) reads the player's UI scale through this seam, never Settings.
            com.openmason.engine.ui.masonry.MasonryEnvironment.installUiScale(instance::getUiScale);
        }
        return instance;
    }

    /** The engine's store behind this class: every setting by its name, and what may be written to it. */
    public SettingsStore store() {
        return store;
    }

    /** Takes what the file says; no file, or an unreadable one, keeps the defaults. */
    void load(Path file) {
        try {
            if (!store.load(file)) {
                logger.info("Settings file not found, using defaults");
                return;
            }
            logger.info("Settings loaded from {}", file);
        } catch (IOException e) {
            logger.error("Failed to load the settings; keeping defaults", e);
            return;
        }
        if (!cloudsEnabled.get()) {
            setCloudQuality(CloudQuality.OFF.name());
            cloudsEnabled.set(true);
        }
        if (getPreferredLook() == null) migrateLegacyLook();
    }

    /**
     * Converts the pre-#459 cosmetic keys into {@link #preferredLook}, once (the old keys are not written again). Older
     * files also stored hair in the single hat slot; an explicit hair choice wins over that.
     */
    private void migrateLegacyLook() {
        String hat = selectedHat.get();
        String hair = selectedHair.get();
        String accessory = selectedAccessory.get();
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
            setPreferredLook(look.toJson());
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
            store.save(SETTINGS_FILE);
            logger.info("Settings saved to {}", SETTINGS_FILE);
        } catch (IOException e) {
            logger.error("Failed to save the settings", e);
        }
    }

    /** Called after every save, whichever screen saved: UI data sources re-read settings here (#289). */
    public void addSaveListener(Runnable listener) {
        store.onSave(listener);
    }

    // Getters
    public int getWindowWidth() { return windowWidth.get(); }
    public int getWindowHeight() { return windowHeight.get(); }
    public float getMasterVolume() { return masterVolume.get(); }
    public float getMusicVolume() { return musicVolume.get(); }
    public boolean getMusicEnabled() { return musicEnabled.get(); }

    // Player model getters
    /** The preferred look's omlook JSON, or null = the catalog's defaults (#459). */
    public String getPreferredLook() { return preferredLook.get(); }
    
    // Crosshair getters
    public String getCrosshairStyle() { return crosshairStyle.get(); }
    public float getCrosshairSize() { return crosshairSize.get(); }
    public float getCrosshairThickness() { return crosshairThickness.get(); }
    public float getCrosshairGap() { return crosshairGap.get(); }
    public float getCrosshairOpacity() { return crosshairOpacity.get(); }
    public float getCrosshairColorR() { return crosshairColorR.get(); }
    public float getCrosshairColorG() { return crosshairColorG.get(); }
    public float getCrosshairColorB() { return crosshairColorB.get(); }
    public boolean getCrosshairOutline() { return crosshairOutline.get(); }

    // Quality getters
    public boolean getLeafTransparency() { return leafTransparency.get(); }
    /**
     * Cube blocks take the cosmetic neighbour shape their SBO's multipart table gives them (rounded
     * leaves), drawn by the native mesher within the detail radius (cubes beyond it and in the LOD),
     * and the crack overlay follows it. Off by default. Never collision, which every client must
     * agree on; non-cube shapes (the spiked wall's joined arms) are the block's real form and are
     * always drawn.
     */
    public boolean getCosmeticShapes() { return cosmeticShapes.get(); }
    public boolean getWaterShaderEnabled() { return waterShaderEnabled.get(); }
    public String getCloudQuality() { return cloudQuality.get(); }
    public boolean getGodRaysEnabled() { return godRaysEnabled.get(); }
    public boolean getBloomEnabled() { return bloomEnabled.get(); }

    /**
     * Whether the sun's glow is drawn this session: the saved {@link #getBloomEnabled()}, unless
     * {@code -Dstonebreak.bloom=off} switches it off for this run only (sky captures, A/B tests).
     * Never saved.
     */
    public boolean isBloomActive() {
        return getBloomEnabled() && !BLOOM_DEV_OFF;
    }

    public boolean getAmbientOcclusionEnabled() { return ambientOcclusionEnabled.get(); }
    /** The saved anti-aliasing mode, one of {@link #ANTI_ALIASING_MODES}. */
    public String getAntiAliasing() { return antiAliasing.get(); }
    /** The saved tone curve, one of {@link #TONE_MAPPINGS}. */
    public String getToneMapping() { return toneMapping.get(); }

    /**
     * Whether screen-space ambient occlusion runs this session: the saved setting unless
     * {@code -Dstonebreak.ao=on|off} forces it for this run only. Never saved.
     */
    public boolean isAmbientOcclusionActive() {
        return devOverride(AO_DEV, getAmbientOcclusionEnabled());
    }

    /**
     * The anti-aliasing mode this session ({@link #ANTI_ALIASING_MODES}): the saved setting unless
     * {@code -Dstonebreak.aa=off|fxaa|smaa|taa} forces one for this run only ({@code on} = fxaa). Never saved.
     */
    public String antiAliasingMode() {
        String dev = AA_DEV.toLowerCase(java.util.Locale.ROOT);
        if ("on".equals(dev) || "true".equals(dev)) return "fxaa";
        if ("false".equals(dev)) return "off";
        return indexOf(ANTI_ALIASING_MODES, dev) >= 0 ? dev : getAntiAliasing();
    }

    /**
     * The tone curve this session ({@link #TONE_MAPPINGS}): the saved setting unless {@code -Dstonebreak.tonemap=
     * aces|agx} forces one for this run only. Never saved.
     */
    public String toneMappingMode() {
        String dev = TONEMAP_DEV.toLowerCase(java.util.Locale.ROOT);
        return indexOf(TONE_MAPPINGS, dev) >= 0 ? dev : getToneMapping();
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

    public boolean getShadowsEnabled() { return shadowsEnabled.get(); }
    public boolean getPlayerNameTagsEnabled() { return playerNameTagsEnabled.get(); }
    public boolean getPauseSingleplayerWorld() { return pauseSingleplayerWorld.get(); }
    public boolean getHideArmWithHud() { return hideArmWithHud.get(); }
    public boolean getParticlesEnabled() { return particlesEnabled.get(); }
    public float getParticleDensity() { return particleDensity.get(); }
    public boolean getLiveMenuBackground() { return liveMenuBackground.get(); }
    public String getShadowQuality() { return shadowQuality.get(); }
    public int getShadowDistance() { return shadowDistance.get(); }
    public int getMaxLightSources() { return maxLightSources.get(); }
    public boolean getSmoothLightingEnabled() { return smoothLightingEnabled.get(); }

    // Performance / advanced getters
    public int getRenderDistance() { return renderDistance.get(); }
    public int getLodDistance() { return lodDistance.get(); }
    /** Vertical render distance in blocks ({@link #MIN_VERTICAL_RENDER_DISTANCE}..{@link #MAX_VERTICAL_RENDER_DISTANCE}). */
    public int getVerticalRenderDistance() { return verticalRenderDistance.get(); }
    public boolean getLodEnabled() { return lodEnabled.get(); }
    public String getLodQuality() { return lodQuality.get(); }
    public boolean isVsyncEnabled() { return vsyncEnabled.get(); }

    // Multiplayer getters/setters
    public int getMultiplayerPort() { return multiplayerPort.get(); }
    public void setMultiplayerPort(int port) { multiplayerPort.set(port); }
    public String getLastJoinHost() { return lastJoinHost.get(); }
    public void setLastJoinHost(String host) { lastJoinHost.set(host); }
    public String getMultiplayerUsername() { return multiplayerUsername.get(); }
    public void setMultiplayerUsername(String name) {
        multiplayerUsername.set(name);
    }
    
    // Setters
    public void setResolution(int width, int height) {
        windowWidth.set(width);
        windowHeight.set(height);
    }
    
    public void setMasterVolume(float volume) {
        masterVolume.set(volume);
    }

    public void setMusicVolume(float volume) {
        musicVolume.set(volume);
    }

    public void setMusicEnabled(boolean enabled) {
        musicEnabled.set(enabled);
    }

    public void setPreferredLook(String lookJson) {
        preferredLook.set(lookJson);
    }

    // Crosshair setters
    public void setCrosshairStyle(String style) {
        crosshairStyle.set(style);
    }
    
    public void setCrosshairSize(float size) {
        crosshairSize.set(size);
    }
    
    public void setCrosshairThickness(float thickness) {
        crosshairThickness.set(thickness);
    }
    
    public void setCrosshairGap(float gap) {
        crosshairGap.set(gap);
    }
    
    public void setCrosshairOpacity(float opacity) {
        crosshairOpacity.set(opacity);
    }
    
    public void setCrosshairColor(float r, float g, float b) {
        crosshairColorR.set(r);
        crosshairColorG.set(g);
        crosshairColorB.set(b);
    }
    
    public void setCrosshairOutline(boolean outline) {
        crosshairOutline.set(outline);
    }

    // Quality setters
    public void setLeafTransparency(boolean leafTransparency) {
        this.leafTransparency.set(leafTransparency);
    }

    public void setCosmeticShapes(boolean cosmeticShapes) {
        this.cosmeticShapes.set(cosmeticShapes);
    }

    public void setWaterShaderEnabled(boolean waterShaderEnabled) {
        this.waterShaderEnabled.set(waterShaderEnabled);
    }

    public void setCloudQuality(String quality) {
        cloudQuality.set(quality);
    }

    public void setGodRaysEnabled(boolean godRaysEnabled) {
        this.godRaysEnabled.set(godRaysEnabled);
    }

    public void setBloomEnabled(boolean bloomEnabled) {
        this.bloomEnabled.set(bloomEnabled);
    }

    public void setAmbientOcclusionEnabled(boolean ambientOcclusionEnabled) {
        this.ambientOcclusionEnabled.set(ambientOcclusionEnabled);
    }

    /** Sets the anti-aliasing mode (one of {@link #ANTI_ALIASING_MODES}; anything else is off). Applies live. */
    public void setAntiAliasing(String mode) {
        antiAliasing.set(mode);
    }

    /** Sets the tone curve (one of {@link #TONE_MAPPINGS}; anything else is ACES). Applies live. */
    public void setToneMapping(String curve) {
        toneMapping.set(curve);
    }

    public void setShadowsEnabled(boolean shadowsEnabled) {
        this.shadowsEnabled.set(shadowsEnabled);
    }

    public void setPlayerNameTagsEnabled(boolean playerNameTagsEnabled) {
        this.playerNameTagsEnabled.set(playerNameTagsEnabled);
    }

    public void setPauseSingleplayerWorld(boolean pauseSingleplayerWorld) {
        this.pauseSingleplayerWorld.set(pauseSingleplayerWorld);
    }

    public void setHideArmWithHud(boolean hideArmWithHud) {
        this.hideArmWithHud.set(hideArmWithHud);
    }

    public void setParticlesEnabled(boolean particlesEnabled) {
        this.particlesEnabled.set(particlesEnabled);
    }

    /** Particle density, clamped to 0.25..1 (non-finite values keep the current density). */
    public void setParticleDensity(float particleDensity) {
        this.particleDensity.set(particleDensity);
    }

    public void setLiveMenuBackground(boolean liveMenuBackground) {
        this.liveMenuBackground.set(liveMenuBackground);
    }

    /** Shadow map quality tier; invalid values fall back to MEDIUM. Read live by the shadow pass. */
    public void setShadowQuality(String quality) {
        shadowQuality.set(quality);
    }

    /** Shadow reach in blocks, clamped to [MIN_SHADOW_DISTANCE, MAX_SHADOW_DISTANCE]. Applies live. */
    public void setShadowDistance(int value) {
        shadowDistance.set(value);
    }

    /** Point lights drawn at once, clamped to [MIN_LIGHT_SOURCES, MAX_LIGHT_SOURCES]. Applies live. */
    public void setMaxLightSources(int value) {
        maxLightSources.set(value);
    }

    /**
     * Toggles baked smooth lighting (per-vertex AO + soft sky gradients). The engine's mesh
     * sampler follows at once ({@link #getInstance}); already-built chunk meshes keep
     * their old lighting until rebuilt (the settings menu triggers that rebuild).
     */
    public void setSmoothLightingEnabled(boolean value) {
        smoothLightingEnabled.set(value);
    }

    public void setRenderDistance(int value) {
        renderDistance.set(value);
    }

    /** Clamped to {@link #MIN_VERTICAL_RENDER_DISTANCE}..{@link #MAX_VERTICAL_RENDER_DISTANCE}, snapped to whole cubes. */
    public void setVerticalRenderDistance(int blocks) {
        verticalRenderDistance.set(blocks);
    }

    public void setLodDistance(int value) {
        lodDistance.set(value);
    }

    public void setLodEnabled(boolean value) {
        lodEnabled.set(value);
    }

    /** Far-terrain fidelity preset; unknown names fall back to the default (MEDIUM). */
    public void setLodQuality(String quality) {
        lodQuality.set(quality);
    }

    /**
     * Enables or disables VSync. Takes effect on the next call to
     * {@link com.stonebreak.core.Main#applyVsyncSetting()} (i.e. live).
     */
    public void setVsyncEnabled(boolean value) {
        vsyncEnabled.set(value);
    }

    /** Max FPS cap. {@link #MAX_MAX_FPS} means Unlimited (no cap). */
    public int getMaxFps() { return maxFps.get(); }

    /** True when the Max FPS setting is at its Unlimited sentinel value. */
    public boolean isMaxFpsUnlimited() { return getMaxFps() >= MAX_MAX_FPS; }

    /**
     * Sets the Max FPS cap, clamped to [{@link #MIN_MAX_FPS}, {@link #MAX_MAX_FPS}].
     * The value {@link #MAX_MAX_FPS} is treated as Unlimited. The manual frame
     * limiter picks up the new value on the next frame, so this applies live.
     */
    public void setMaxFps(int value) {
        maxFps.set(value);
    }

    public float getUiScale() { return uiScale.get(); }

    /** Steady caret, no decorative UI motion (#288). */
    public boolean isReducedMotion() { return reducedMotion.get(); }

    public void setReducedMotion(boolean reducedMotion) { this.reducedMotion.set(reducedMotion); }

    /** Font-size multiplier on top of the UI scale, 0.5–3 (#288). */
    public float getUiTextScale() { return uiTextScale.get(); }

    public void setUiTextScale(float scale) {
        uiTextScale.set(scale);
    }

    /** Remapped UI bindings in {@code UiActionMap} wire form; empty means the defaults. */
    public Map<String, List<String>> getUiBindings() { return uiBindings.get(); }

    public void setUiBindings(Map<String, List<String>> bindings) {
        uiBindings.set(bindings);
    }

    public void setUiScale(float scale) {
        uiScale.set(scale);
    }

    // Helper methods
    /** The presets, then the custom size (a window resized by hand) when there is one. */
    public int[][] getAvailableResolutions() {
        int[] custom = presetIndex() < 0 ? currentResolution() : customResolution;
        if (custom == null) {
            return RESOLUTIONS;
        }
        int[][] all = Arrays.copyOf(RESOLUTIONS, RESOLUTIONS.length + 1);
        all[RESOLUTIONS.length] = custom;
        return all;
    }

    /** True when entry {@code index} of {@link #getAvailableResolutions()} is the custom size, not a preset. */
    public static boolean isCustomResolution(int index) {
        return index == RESOLUTIONS.length;
    }
    
    public String getCurrentResolutionString() {
        return getWindowWidth() + "x" + getWindowHeight();
    }
    
    /** The current size's place in {@link #getAvailableResolutions()}. */
    public int getCurrentResolutionIndex() {
        int preset = presetIndex();
        return preset >= 0 ? preset : RESOLUTIONS.length;
    }

    private int[] currentResolution() {
        return new int[] {getWindowWidth(), getWindowHeight()};
    }

    /** The preset matching the current size, or -1 when the size is custom. */
    private int presetIndex() {
        return OptionsAbi.sbg_resolution_index(getWindowWidth(), getWindowHeight());
    }
    
    public void setResolutionByIndex(int index) {
        int[][] available = getAvailableResolutions();
        if (index >= 0 && index < available.length) {
            if (presetIndex() < 0) {
                customResolution = currentResolution();
            }
            setResolution(available[index][0], available[index][1]);
        }
    }
}