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
     * {@code damage} after the way it came, when Kinetic is among {@code elements}; {@code damage} itself otherwise.
     *
     * @param distance  blocks the hit travelled
     * @param fullRange blocks the spell step reaches; further hits count as the full range
     */
    public static float damage(List<RuneType> elements, float damage, double distance, double fullRange) {
        return elements.contains(RuneType.KINETIC) ? damage * multiplier(distance, fullRange) : damage;
    }

    static float multiplier(double distance, double fullRange) {
        float t = fullRange > 0.0 ? (float) Math.clamp(distance / fullRange, 0.0, 1.0) : 0f;
        return RUNE_KINETIC_NEAR_MULT + (RUNE_KINETIC_FAR_MULT - RUNE_KINETIC_NEAR_MULT) * t;
    }
}
