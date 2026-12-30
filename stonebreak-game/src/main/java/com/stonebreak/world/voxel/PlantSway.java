package com.stonebreak.world.voxel;

/**
 * Marks the models of plants that sway, for {@code world.vert} to bend. The chunk vertex has no spare field, but its
 * texture coordinates repeat, so a whole number added to {@code u} changes nothing that is drawn: a swaying model's u is
 * shifted by {@link #MARK} + 2 x its {@link Bend}, which the shader reads and takes off again. The drawings themselves
 * stay as authored.
 */
final class PlantSway {

    /** {@code SWAY_MARK} in world.vert: far beyond any texture coordinate a model uses. */
    static final float MARK = 64f;

    /** How far the lower and upper edge of a piece move; pieces that meet move alike, so a tall plant never tears. */
    enum Bend {
        /** Fixed in the ground, free above. */
        ROOTED,
        /** Between two others. */
        MIDDLE,
        /** The end of a taller plant: moves furthest. */
        END,
        /** Wheat: fixed in the ground and leaning before the gusts that cross the field, not with the water. */
        WIND
    }

    private PlantSway() {
    }

    /** The bend of a state of the seaweed or kelp SBO; null for one that does not sway. */
    static Bend ofWaterPlant(String state) {
        return switch (state) {
            case "Tip", "Sprout", "Base" -> Bend.ROOTED;
            case "Stem" -> Bend.MIDDLE;
            case "Upper_Tip" -> Bend.END;
            default -> null;
        };
    }

    /** What marks a model with {@code bend} (null: it does not sway). */
    static float shift(Bend bend) {
        return bend == null ? 0f : MARK + 2f * bend.ordinal();
    }
}
