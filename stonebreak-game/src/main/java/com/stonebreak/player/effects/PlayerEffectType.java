package com.stonebreak.player.effects;

/**
 * Kinds of timed effect the local player can carry ({@link PlayerEffects}). Mobs have their own
 * replicated set ({@link com.stonebreak.mobs.entities.status.StatusEffectType}); a player's effects
 * act on the player's own client, which owns its movement.
 */
public enum PlayerEffectType {

    /** Moves faster. {@code magnitude} is the fractional speed bonus (0.3 = 30% faster). */
    SPEED("Speed"),

    /**
     * Marked for all to see: breaks stealth and keeps the player out of it while it lasts. {@code magnitude} is unused.
     * The player's twin of a mob's {@link com.stonebreak.mobs.entities.status.StatusEffectType#REVEALED}. Nothing puts
     * it on a player yet: rune spells do not strike players.
     */
    REVEALED("Revealed");

    private final String displayName;

    PlayerEffectType(String displayName) {
        this.displayName = displayName;
    }

    /** The name the HUD shows, e.g. "Speed". */
    public String displayName() {
        return displayName;
    }
}
