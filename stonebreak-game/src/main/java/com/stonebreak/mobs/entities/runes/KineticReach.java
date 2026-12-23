package com.stonebreak.mobs.entities.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_KINETIC_FAR_MULT;
import static com.stonebreak.player.PlayerConstants.RUNE_KINETIC_NEAR_MULT;

import com.stonebreak.player.combat.magic.runes.RuneType;

import java.util.List;

/** Kinetic's identity: the hit gathers force on the way, weak up close and strong at the end of its range. Pure. */
public final class KineticReach {

    private KineticReach() {
    }

    /**
     * What a hit's damage is multiplied by for the way it came, when Kinetic is among {@code elements}; 1 otherwise.
     *
     * @param distance  blocks the hit travelled
     * @param fullRange blocks the spell step reaches; further hits count as the full range
     */
    public static float multiplier(List<RuneType> elements, double distance, double fullRange) {
        return elements.contains(RuneType.KINETIC) ? multiplier(distance, fullRange) : 1f;
    }

    static float multiplier(double distance, double fullRange) {
        float t = fullRange > 0.0 ? (float) Math.clamp(distance / fullRange, 0.0, 1.0) : 0f;
        return RUNE_KINETIC_NEAR_MULT + (RUNE_KINETIC_FAR_MULT - RUNE_KINETIC_NEAR_MULT) * t;
    }
}
