package com.stonebreak.player.combat.magic.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_CANTRIP_MANA_COST;

import java.util.EnumMap;
import java.util.Map;

/**
 * Cantrips: the Arcanist's rune-free spells. Each element has one, a weak single-target bolt
 * cast for mana alone, so an Arcanist whose slots are empty still has something to cast. The
 * player picks which element's cantrip the cast key fires; it is saved with the rune pouch.
 */
public final class Cantrip {

    /** The cantrip a new pouch (or a broken save) starts with. */
    public static final RuneType DEFAULT_ELEMENT = RuneType.FIRE;

    private static final Map<RuneType, String> NAMES = new EnumMap<>(RuneType.class);

    static {
        NAMES.put(RuneType.FIRE, "Ember");
        NAMES.put(RuneType.WATER, "Splash");
        NAMES.put(RuneType.ELECTRICITY, "Spark");
        NAMES.put(RuneType.WIND, "Gust");
        NAMES.put(RuneType.KINETIC, "Surge");
        NAMES.put(RuneType.LUMINOSITY, "Glint");
        NAMES.put(RuneType.BLIGHT, "Rot");
    }

    private Cantrip() {
    }

    /** True when {@code rune} is an element, the only kind of rune a cantrip can be. */
    public static boolean isElement(RuneType rune) {
        return rune != null && rune.isElement();
    }

    /** The cantrip's name, e.g. "Ember" for Fire; the element's own name when it has none yet. */
    public static String displayName(RuneType element) {
        return NAMES.getOrDefault(element, element == null ? "" : element.displayName());
    }

    /** Mana a cantrip adds before the INT discount; the same for every element. */
    public static float baseManaCost() {
        return RUNE_CANTRIP_MANA_COST;
    }
}
