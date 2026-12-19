package com.stonebreak.ui.settingsMenu.config;

/**
 * Enumeration for category-based settings menu navigation.
 * Defines the main categories and the settings available within each category.
 */
public enum CategoryState {
    // ===== CATEGORIES =====
    GENERAL(0, group("", SettingType.RESOLUTION, SettingType.UI_SCALE)),
    QUALITY(1,
        group("WORLD", SettingType.LEAF_TRANSPARENCY, SettingType.COSMETIC_SHAPES, SettingType.WATER_SHADER,
            SettingType.CLOUDS_ENABLED),
        group("LIGHTING", SettingType.SMOOTH_LIGHTING, SettingType.GOD_RAYS, SettingType.BLOOM),
        group("SHADOWS", SettingType.SHADOWS, SettingType.SHADOW_QUALITY, SettingType.SHADOW_DISTANCE)),
    PERFORMANCE(2,
        group("VIEW DISTANCE", SettingType.RENDER_DISTANCE, SettingType.VERTICAL_RENDER_DISTANCE),
        group("FRAME RATE", SettingType.VSYNC, SettingType.MAX_FPS)),
    ADVANCED(3,
        group("LEVEL OF DETAIL", SettingType.LOD_ENABLED, SettingType.LOD_DISTANCE, SettingType.LOD_QUALITY),
        group("PARTICLES", SettingType.PARTICLES, SettingType.PARTICLE_DENSITY),
        group("POST-PROCESSING", SettingType.AMBIENT_OCCLUSION, SettingType.ANTI_ALIASING,
            SettingType.TONE_MAPPING)),
    EXTRAS(4,
        group("CROSSHAIR", SettingType.CROSSHAIR_STYLE, SettingType.CROSSHAIR_SIZE),
        group("HUD", SettingType.PLAYER_NAME_TAGS, SettingType.HIDE_ARM_WITH_HUD),
        group("MENUS", SettingType.PAUSE_WORLD, SettingType.LIVE_MENU_BACKGROUND)),
    AUDIO(5, group("", SettingType.VOLUME, SettingType.MUSIC_VOLUME, SettingType.MUSIC_ENABLED));

    /** A run of related rows under one subheader; a blank {@code title} draws no subheader. */
    public record Group(String title, java.util.List<SettingType> settings) {
    }

    private static Group group(String title, SettingType... settings) {
        return new Group(title, java.util.List.of(settings));
    }

    private final int index;
    private final java.util.List<Group> groups;
    private final SettingType[] settings;

    CategoryState(int index, Group... groups) {
        this.index = index;
        this.groups = java.util.List.of(groups);
        this.settings = this.groups.stream().flatMap(g -> g.settings().stream()).toArray(SettingType[]::new);
    }

    /** The category's rows in order, grouped under their subheaders. */
    public java.util.List<Group> getGroups() {
        return groups;
    }

    /**
     * The subheader drawn above {@code type}'s row: its group's title when it is the group's first row
     * {@link #getSettings() showing}, else "".
     */
    public String groupHeading(SettingType type) {
        java.util.Set<SettingType> hidden = hiddenRows;
        for (Group g : groups) {
            for (SettingType t : g.settings()) {
                if (!hidden.contains(t)) {
                    if (t == type) {
                        return g.title();
                    }
                    break;
                }
            }
        }
        return "";
    }

    public int getIndex() {
        return index;
    }
    
    public SettingType[] getSettings() {
        java.util.Set<SettingType> hidden = hiddenRows;
        if (hidden.isEmpty()) {
            return settings;
        }
        return java.util.Arrays.stream(settings).filter(t -> !hidden.contains(t)).toArray(SettingType[]::new);
    }

    /** Rows {@link #getSettings()} leaves out (empty in the game); see {@link #hideRows}. */
    private static volatile java.util.Set<SettingType> hiddenRows = java.util.Set.of();

    /**
     * Test seam: rows to leave out of every category. The settings fidelity gate replays captures frozen
     * before some rows existed (a new setting is not a rendering change), so its fixture hides the rows
     * added since and restores {@code Set.of()} afterwards.
     */
    public static void hideRows(java.util.Set<SettingType> rows) {
        hiddenRows = rows == null ? java.util.Set.of() : java.util.Set.copyOf(rows);
    }

    /** The rows currently hidden by {@link #hideRows}. */
    public static java.util.Set<SettingType> hiddenRows() {
        return hiddenRows;
    }
    
    public String getDisplayName() {
        return name().substring(0, 1).toUpperCase() + name().substring(1).toLowerCase();
    }
    
    /**
     * Gets a CategoryState by its index value.
     * @param index the index to look up
     * @return the corresponding CategoryState, or null if not found
     */
    public static CategoryState fromIndex(int index) {
        for (CategoryState category : values()) {
            if (category.index == index) {
                return category;
            }
        }
        return null;
    }
    
    /**
     * Gets the maximum valid index for category selection.
     * @return the highest category index
     */
    public static int getMaxIndex() {
        return AUDIO.getIndex();
    }
    
    /**
     * Gets the minimum valid index for category selection.
     * @return the lowest category index (always 0)
     */
    public static int getMinIndex() {
        return GENERAL.getIndex();
    }
    
    /**
     * Enumeration for individual setting types within categories.
     */
    public enum SettingType {
        RESOLUTION(0),
        VOLUME(1),
        CROSSHAIR_STYLE(3),
        CROSSHAIR_SIZE(4),
        LEAF_TRANSPARENCY(5),
        WATER_SHADER(6),
        RENDER_DISTANCE(7),
        LOD_DISTANCE(8),
        LOD_ENABLED(9),
        VSYNC(10),
        APPLY(11),
        BACK(12),
        CLOUDS_ENABLED(13),
        UI_SCALE(14),
        GOD_RAYS(15),
        MAX_FPS(16),
        SHADOWS(17),
        SHADOW_QUALITY(18),
        SHADOW_DISTANCE(19),
        SMOOTH_LIGHTING(20),
        PLAYER_NAME_TAGS(21),
        MUSIC_VOLUME(22),
        MUSIC_ENABLED(23),
        LOD_QUALITY(24),
        PAUSE_WORLD(25),
        HIDE_ARM_WITH_HUD(26),
        LIVE_MENU_BACKGROUND(27),
        PARTICLES(28),
        PARTICLE_DENSITY(29),
        VERTICAL_RENDER_DISTANCE(30),
        COSMETIC_SHAPES(31),
        BLOOM(32),
        AMBIENT_OCCLUSION(33),
        ANTI_ALIASING(34),
        TONE_MAPPING(35);
        
        private final int index;
        
        SettingType(int index) {
            this.index = index;
        }
        
        public int getIndex() {
            return index;
        }
        
        /**
         * Gets a SettingType by its index value.
         * @param index the index to look up
         * @return the corresponding SettingType, or null if not found
         */
        public static SettingType fromIndex(int index) {
            for (SettingType setting : values()) {
                if (setting.index == index) {
                    return setting;
                }
            }
            return null;
        }
    }
}