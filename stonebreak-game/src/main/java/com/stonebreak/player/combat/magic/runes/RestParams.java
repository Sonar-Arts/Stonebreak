package com.stonebreak.player.combat.magic.runes;

import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.PlayerConstants;

/**
 * The levers a rest runs on. Rate and capacity are separate instruments (Rules of Runes, flaw 5):
 * the rate bounds conversions on one rest, capacity bounds stabilized runes held in total.
 *
 * @param batchSize fresh runes generated per rest
 * @param rate      conversions into the permanent pool per rest (stabilizations and swaps)
 * @param capacity  ceiling on stabilized runes held
 */
public record RestParams(int batchSize, int rate, int capacity) {

    public static final RestParams BASE = new RestParams(
            PlayerConstants.RUNE_DAILY_BATCH_SIZE,
            PlayerConstants.RUNE_STABILIZE_RATE_BASE,
            PlayerConstants.RUNE_STABLE_CAPACITY_BASE);

    /**
     * The levers for this character. All three are levelling levers; today every character has
     * the base values, and this is the one place feats or levels will raise them.
     */
    public static RestParams forCharacter(CharacterStats stats) {
        return BASE;
    }
}
