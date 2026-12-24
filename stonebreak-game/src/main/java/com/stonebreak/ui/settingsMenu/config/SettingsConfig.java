package com.stonebreak.ui.settingsMenu.config;

/**
 * Configuration constants and static data for the settings menu.
 * Contains all UI dimensions, setting options, and configuration values.
 */
public final class SettingsConfig {
    
    // Prevent instantiation
    private SettingsConfig() {}
    
    // ===== CROSSHAIR CONFIGURATION =====
    public static final String[] CROSSHAIR_STYLES = {
        "SIMPLE_CROSS", "DOT", "CIRCLE", "SQUARE", "T_SHAPE", "PLUS_DOT"
    };
    
    public static final String[] CROSSHAIR_STYLE_NAMES = {
        "Simple Cross", "Dot", "Circle", "Square", "T-Shape", "Plus + Dot"
    };
    
    public static final float MIN_CROSSHAIR_SIZE = 4.0f;
    public static final float MAX_CROSSHAIR_SIZE = 64.0f;
    public static final float CROSSHAIR_SIZE_STEP = 2.0f;

    // ===== LIGHTING CONFIGURATION =====
    public static final String[] SHADOW_QUALITY_VALUES =
        com.stonebreak.config.Settings.SHADOW_QUALITIES.toArray(String[]::new);

    public static final String[] SHADOW_QUALITY_NAMES = {
        "Low (1024px)", "Medium (2048px)", "High (4096px)"
    };

    // Mirrors Settings bounds so UI and shadow pass agree on valid ranges.
    public static final float MIN_SHADOW_DISTANCE = com.stonebreak.config.Settings.MIN_SHADOW_DISTANCE;
    public static final float MAX_SHADOW_DISTANCE = com.stonebreak.config.Settings.MAX_SHADOW_DISTANCE;
    public static final float SHADOW_DISTANCE_STEP = 16.0f;

    // Particle density in percent (Settings stores 0.25..1).
    public static final float MIN_PARTICLE_DENSITY = 25.0f;
    public static final float MAX_PARTICLE_DENSITY = 100.0f;
    public static final float PARTICLE_DENSITY_STEP = 25.0f;
    
    // ===== UI DIMENSIONS =====
    public static final float BUTTON_WIDTH = 400;
    public static final float BUTTON_HEIGHT = 40;
    public static final float SLIDER_WIDTH = 300;
    public static final float SLIDER_HEIGHT = 20;
    public static final float DROPDOWN_ITEM_HEIGHT = 30;
    
    // ===== CATEGORY PANEL DIMENSIONS =====
    public static final float CATEGORY_BUTTON_WIDTH = 150;
    public static final float CATEGORY_BUTTON_HEIGHT = 35;
    public static final float CATEGORY_PANEL_WIDTH = 180;
    public static final float SETTINGS_PANEL_WIDTH = 450;
    
    // ===== UI SCALE CONFIGURATION =====
    public static final float MIN_UI_SCALE = 0.5f;
    public static final float MAX_UI_SCALE = 2.0f;
    public static final float UI_SCALE_STEP = 0.1f;

    // ===== FRAME RATE CONFIGURATION =====
    // Mirrors Settings bounds; the max value is the "Unlimited" sentinel.
    public static final float MIN_MAX_FPS = com.stonebreak.config.Settings.MIN_MAX_FPS;
    public static final float MAX_MAX_FPS = com.stonebreak.config.Settings.MAX_MAX_FPS;
    public static final float MAX_FPS_STEP = 5.0f;

    // ===== AUDIO CONFIGURATION =====
    public static final float VOLUME_STEP = 0.1f;
    public static final float MIN_VOLUME = 0.0f;
    public static final float MAX_VOLUME = 1.0f;

    // ===== WORLD DISTANCE CONFIGURATION =====
    // Mirrors WorldConfiguration bounds so UI and engine agree on valid ranges.
    public static final float MIN_RENDER_DISTANCE = com.stonebreak.world.operations.WorldConfiguration.MIN_RENDER_DISTANCE;
    public static final float MAX_RENDER_DISTANCE = com.stonebreak.world.operations.WorldConfiguration.MAX_RENDER_DISTANCE;
    /** Vertical render distance slider, blocks (stepped by whole cubes). */
    public static final float MIN_VERTICAL_RENDER_DISTANCE = com.stonebreak.config.Settings.MIN_VERTICAL_RENDER_DISTANCE;
    public static final float MAX_VERTICAL_RENDER_DISTANCE = com.stonebreak.config.Settings.MAX_VERTICAL_RENDER_DISTANCE;
    public static final float VERTICAL_RENDER_DISTANCE_STEP = com.stonebreak.config.Settings.VERTICAL_RENDER_DISTANCE_STEP;
    public static final float MIN_LOD_DISTANCE = com.stonebreak.world.operations.WorldConfiguration.MIN_LOD_RANGE;
    public static final float MAX_LOD_DISTANCE = com.stonebreak.world.operations.WorldConfiguration.MAX_LOD_RANGE;

    /** Anti-aliasing modes as the dropdown shows them, in {@code Settings.ANTI_ALIASING_MODES} order. */
    public static final String[] ANTI_ALIASING_NAMES = {"Off", "FXAA", "SMAA", "TAA"};
    /** Tone curves as the dropdown shows them, in {@code Settings.TONE_MAPPINGS} order. */
    public static final String[] TONE_MAPPING_NAMES = {"ACES", "AgX"};

    /** The index of {@code value} in {@code values}, 0 when absent. */
    public static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(value)) return i;
        return 0;
    }

    /** Distant-terrain fidelity presets, in {@link com.stonebreak.world.fastlod.FastLodQuality} order. */
    public static final String[] LOD_QUALITY_VALUES;
    public static final String[] LOD_QUALITY_NAMES;
    static {
        com.stonebreak.world.fastlod.FastLodQuality[] q = com.stonebreak.world.fastlod.FastLodQuality.values();
        LOD_QUALITY_VALUES = new String[q.length];
        LOD_QUALITY_NAMES = new String[q.length];
        for (int i = 0; i < q.length; i++) {
            LOD_QUALITY_VALUES[i] = q[i].name();
            LOD_QUALITY_NAMES[i] = q[i].label();
        }
    }
    
    // ===== TWO-PANEL LAYOUT POSITIONING =====
    
    // Category panel positioning (left side)
    public static final float CATEGORY_PANEL_X_OFFSET = -320; // Left of center
    public static final float CATEGORY_BUTTON_SPACING = 40;
    public static final float CATEGORY_BUTTONS_START_Y_OFFSET = -120;
    
    // Settings panel positioning (right side)
    public static final float SETTINGS_PANEL_X_OFFSET = 100; // Right of center
    
    // ===== BUTTON POSITIONING OFFSETS (Updated for settings panel) =====
    public static final float RESOLUTION_BUTTON_Y_OFFSET = -120;
    public static final float CROSSHAIR_STYLE_BUTTON_Y_OFFSET = -40;
    public static final float APPLY_BUTTON_Y_OFFSET = 100;
    public static final float BACK_BUTTON_Y_OFFSET = 150;
    
    // ===== SLIDER POSITIONING OFFSETS (Updated for settings panel) =====
    public static final float VOLUME_SLIDER_Y_OFFSET = -80;
    public static final float CROSSHAIR_SIZE_SLIDER_Y_OFFSET = 0;
    
    // ===== SEPARATOR POSITIONING OFFSETS (Updated for new layout) =====
    public static final float PANEL_SEPARATOR_X_OFFSET = -10; // Separator between panels
    public static final float PANEL_SEPARATOR_HEIGHT = 300;
    public static final float SEPARATOR_WIDTH_FACTOR = 0.8f;
    
    // ===== SCROLLABLE CONTAINER CONFIGURATION =====
    public static final float SCROLL_TOP_MARGIN = 100; // Space for SETTINGS title + padding
    public static final float SCROLL_BOTTOM_MARGIN = 120; // Space for Apply/Back buttons + padding
    public static final float SCROLL_ITEM_SPACING = 80; // Space between settings items
    public static final float SCROLL_CONTENT_PADDING = 20; // Padding within scroll container
    public static final float SCROLLBAR_WIDTH = 12; // Width of the scrollbar
    
    // ===== SCROLL BEHAVIOR SETTINGS =====
    public static final float SCROLL_WHEEL_SENSITIVITY = 30; // Pixels per scroll wheel tick
    public static final float SCROLL_VELOCITY_FACTOR = 0.8f; // Multiplier for scroll velocity
    public static final float SCROLL_VELOCITY_DECAY = 0.85f; // Velocity decay rate per frame
    public static final float SCROLL_LERP_SPEED = 8.0f; // Smoothness of scroll interpolation
    
    // ===== SCALED GETTERS (apply current uiScale) =====

    private static float s() { return com.stonebreak.config.Settings.getInstance().getUiScale(); }

    public static float getScaledButtonWidth()           { return BUTTON_WIDTH           * s(); }
    public static float getScaledButtonHeight()          { return BUTTON_HEIGHT          * s(); }
    public static float getScaledSliderWidth()           { return SLIDER_WIDTH           * s(); }
    public static float getScaledSliderHeight()          { return SLIDER_HEIGHT          * s(); }
    public static float getScaledDropdownItemHeight()    { return DROPDOWN_ITEM_HEIGHT   * s(); }
    public static float getScaledCategoryButtonWidth()   { return CATEGORY_BUTTON_WIDTH  * s(); }
    public static float getScaledCategoryButtonHeight()  { return CATEGORY_BUTTON_HEIGHT * s(); }
    public static float getScaledCategoryPanelXOffset()  { return CATEGORY_PANEL_X_OFFSET        * s(); }
    public static float getScaledCategoryButtonSpacing() { return CATEGORY_BUTTON_SPACING        * s(); }
    public static float getScaledCategoryButtonsStartY() { return CATEGORY_BUTTONS_START_Y_OFFSET * s(); }
    public static float getScaledSettingsPanelXOffset()  { return SETTINGS_PANEL_X_OFFSET        * s(); }
    public static float getScaledSettingsPanelWidth()    { return SETTINGS_PANEL_WIDTH           * s(); }
    public static float getScaledScrollTopMargin()       { return SCROLL_TOP_MARGIN              * s(); }
    public static float getScaledScrollBottomMargin()    { return SCROLL_BOTTOM_MARGIN           * s(); }
    public static float getScaledScrollItemSpacing()     { return SCROLL_ITEM_SPACING            * s(); }
    public static float getScaledScrollContentPadding()  { return SCROLL_CONTENT_PADDING         * s(); }

    /**
     * Gets the shadow quality index for the specified tier.
     * @param currentQuality the shadow quality value to find
     * @return the index, or 1 (Medium) if not found
     */
    public static int findLodQualityIndex(String currentQuality) {
        return com.stonebreak.world.fastlod.FastLodQuality.parse(currentQuality).ordinal();
    }

    public static int findShadowQualityIndex(String currentQuality) {
        for (int i = 0; i < SHADOW_QUALITY_VALUES.length; i++) {
            if (SHADOW_QUALITY_VALUES[i].equals(currentQuality)) {
                return i;
            }
        }
        return 1; // Default to Medium if not found
    }

    /**
     * Gets the crosshair style index for the specified style.
     * @param currentStyle the crosshair style to find
     * @return the index, or 0 if not found
     */
    public static int findCrosshairStyleIndex(String currentStyle) {
        for (int i = 0; i < CROSSHAIR_STYLES.length; i++) {
            if (CROSSHAIR_STYLES[i].equals(currentStyle)) {
                return i;
            }
        }
        return 0; // Default to first style if not found
    }
}