package com.stonebreak.crafting;

import java.util.random.RandomGenerator;
import com.stonebreak.items.weapon.CombatRolls;

/**
 * Whether a craft works. Near a workbench it always does. By hand it is a check of 1d20 plus the
 * crafter's bonuses against the recipe's {@link CraftToughness}, and a failure uses up the parts.
 * The client shows the odds from here and the server rolls them from here.
 */
public final class CraftingRules {

    /** How far a workbench's aura reaches, in blocks. */
    public static final int WORKBENCH_RADIUS = 8;
    /** What tinkering tools add to a roll, before the wearer's Tinkering level. */
    public static final int TOOL_BONUS = 4;
    /** Most crafts one request may ask for. */
    public static final int MAX_BATCH = 64;

    /** A roll never does better or worse than this many faces of the d20: 5% to 95%. */
    private static final int MIN_FACES = 1, MAX_FACES = 19;

    private CraftingRules() {
    }

    /** Why a craft has the odds it has. */
    public enum Basis {
        /** Workbench in range: certain. */
        WORKBENCH,
        /** So simple nobody fails it. */
        SIMPLE,
        /** A trained tinkerer's tools make this material certain. */
        TOOLS,
        /** Decided by a roll. */
        ROLL,
        /** Cannot be made here: the material needs a workbench. */
        NEEDS_WORKBENCH
    }

    /**
     * The odds of one craft.
     *
     * @param faces             how many of the d20's faces succeed (20 = certain, 0 = impossible here)
     * @param intelligenceBonus what Intelligence contributed to the roll
     * @param toolBonus         what tinkering tools and training contributed
     */
    public record Odds(Basis basis, int faces, int intelligenceBonus, int toolBonus) {

        public boolean possible() {
            return faces > 0;
        }

        public boolean certain() {
            return faces == 20;
        }

        /** Success chance in whole percent. */
        public int percent() {
            return faces * 5;
        }
    }

    /** The odds of {@code crafter} making {@code recipe} once. */
    public static Odds odds(Recipe recipe, Crafter crafter) {
        CraftToughness toughness = recipe.getToughness();
        if (crafter.nearWorkbench()) return certain(Basis.WORKBENCH);
        if (recipe.alwaysSucceeds()) return certain(Basis.SIMPLE);
        if (toughness.needsWorkbench()) return new Odds(Basis.NEEDS_WORKBENCH, 0, 0, 0);
        if (crafter.usesTools() && toughness.compareTo(CraftToughness.WOOD) <= 0) return certain(Basis.TOOLS);
        int faces = 21 - toughness.difficulty() + crafter.intelligence() + crafter.toolBonus();
        return new Odds(Basis.ROLL, Math.clamp(faces, MIN_FACES, MAX_FACES),
                crafter.intelligence(), crafter.toolBonus());
    }

    private static Odds certain(Basis basis) {
        return new Odds(basis, 20, 0, 0);
    }

    /** Rolls one craft. */
    public static boolean roll(RandomGenerator random, Odds odds) {
        return odds.certain() || odds.possible() && CombatRolls.save(random, 21 - odds.faces(), 0);
    }
}
