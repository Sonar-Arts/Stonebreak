package com.stonebreak.player.combat.magic.runes;

import java.util.List;
import java.util.stream.Collectors;

/**
 * A runic spelling: an ordered string of runes, read left to right ({@link SpellGrammar}). It opens with an element;
 * more elements may follow, fusing with or chaining onto the one before. Repeats are legal and mana is the only real
 * limiter; {@link #MAX_RUNES} only bounds what travels over the network.
 */
public record SpellPattern(List<RuneType> runes) {

    /** The longest spelling that can be written, far past any mana pool. */
    public static final int MAX_RUNES = 64;

    public SpellPattern {
        String error = validate(runes);
        if (error != null) throw new IllegalArgumentException(error);
        runes = List.copyOf(runes);
    }

    /** Why {@code runes} is not a valid spelling, or null when it is. */
    public static String validate(List<RuneType> runes) {
        if (runes == null || runes.isEmpty()) return "A spelling needs an element rune.";
        // not runes.contains(null): immutable lists (List.of) throw on a null query
        for (RuneType r : runes) {
            if (r == null) return "A spelling has an unknown rune.";
        }
        if (!runes.get(0).isElement()) return "A spelling opens with its element rune.";
        if (runes.size() > MAX_RUNES) return "A spelling holds at most " + MAX_RUNES + " runes.";
        return null;
    }

    public static SpellPattern of(RuneType... runes) {
        return new SpellPattern(List.of(runes));
    }

    /** The element it opens with: the one Resonance reads. */
    public RuneType element() {
        return runes.get(0);
    }

    public int size() {
        return runes.size();
    }

    public RuneType get(int i) {
        return runes.get(i);
    }

    /** Copies of {@code type} in the spelling: see {@link SpellGrammar} for what each does. */
    public int count(RuneType type) {
        int n = 0;
        for (RuneType t : runes) if (t == type) n++;
        return n;
    }

    /** The runes this spelling needs, as counts. */
    public RuneCounts needs() {
        return RuneCounts.of(runes.toArray(RuneType[]::new));
    }

    /** The sum of every rune's mana cost; no hidden casting fee. */
    public float baseManaCost() {
        float sum = 0f;
        for (RuneType t : runes) sum += t.manaCost();
        return sum;
    }

    /** e.g. "Fire + Projectile + Radius". */
    public String displayName() {
        return runes.stream().map(RuneType::displayName).collect(Collectors.joining(" + "));
    }
}
