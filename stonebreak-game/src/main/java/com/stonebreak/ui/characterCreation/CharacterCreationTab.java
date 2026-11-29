package com.stonebreak.ui.characterCreation;

public enum CharacterCreationTab {
    BACKGROUND,
    ABILITY_SCORE,
    TALENTS,
    LOOKS,
    /** The garment slots of the look (cosmetics.json {@code garment} slots): one cycling row each. */
    OUTFIT;

    /** Whether the tab edits the look (the only tabs shown while changing it in a world, #459). */
    public boolean editsLook() {
        return this == LOOKS || this == OUTFIT;
    }

    public String displayName() {
        return switch (this) {
            case BACKGROUND     -> "Background";
            case ABILITY_SCORE  -> "Ability Score";
            case TALENTS        -> "Talents";
            case LOOKS          -> "Looks";
            case OUTFIT         -> "Outfit";
        };
    }
}
