package com.stonebreak.player.combat.magic.runes;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Says in plain words what a spelling does, for the Runes screen. Pure. */
public final class SpellDescriber {

    private SpellDescriber() {
    }

    /** e.g. "Fire bolt, then electricity area (held, steered)." */
    public static String describe(SpellPattern pattern) {
        List<String> parts = new ArrayList<>();
        for (SpellStep s : SpellGrammar.parse(pattern)) parts.add(describe(s, parts.isEmpty()));
        String text = String.join(", then ", parts);
        return text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1) + ".";
    }

    private static String describe(SpellStep s, boolean opening) {
        String element = s.elements().stream().map(e -> e.displayName().toLowerCase(Locale.ROOT))
                .collect(Collectors.joining("-"));
        String what = switch (s.form()) {
            case BURST -> "burst";
            case STREAM -> opening ? "stream" : "area";
            case BOLT -> s.bolts() > 1 ? "bolts x" + s.bolts() : "bolt";
            case BLAST -> "area";
            case RING -> "bolts in every direction";
        };
        List<String> traits = new ArrayList<>();
        if (s.held()) traits.add(what.equals("area") ? "held, steered" : "held");
        if (s.hold() > 1) traits.add("faster");
        if (s.power() > 0) traits.add("stronger");
        if (s.range() > 0) traits.add("flies further");
        if (s.pierce() > 0) traits.add("pierces");
        if (s.form() == SpellStep.Form.BOLT && s.radius() > 0) traits.add("explodes");
        if (s.linger() > 0) traits.add("lingers");
        if (s.force() > 0) traits.add("throws back");
        return element + " " + what + (traits.isEmpty() ? "" : " (" + String.join(", ", traits) + ")");
    }
}
