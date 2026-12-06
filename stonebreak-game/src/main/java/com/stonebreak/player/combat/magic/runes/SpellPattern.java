package com.stonebreak.player.combat.magic.runes;

import java.util.List;
import java.util.stream.Collectors;

/**
 * A runic spelling: an ordered string of runes. The grammar (Runic Spelling) is fixed: the
 * element rune opens it, exactly one element per player spelling, modifiers follow in listed
 * order, repeats are legal and there is no length cap; the mana cost is the only limiter.
 */
public record SpellPattern(List<RuneType> runes) {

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
        for (int i = 1; i < runes.size(); i++) {
            if (runes.get(i).isElement()) return "A spelling carries exactly one element rune.";
        }
        return null;
    }

    public static SpellPattern of(RuneType... runes) {
        return new SpellPattern(List.of(runes));
    }

    public RuneType element() {
        return runes.get(0);
    }

    public int size() {
        return runes.size();
    }

    public RuneType get(int i) {
        return runes.get(i);
    }

    /** Copies of {@code type} in the spelling: modifiers scale linearly with this. */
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
