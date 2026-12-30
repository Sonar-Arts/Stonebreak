package com.stonebreak.openmason.assets.mcp;

import com.openmason.main.systems.menus.dialogs.validation.NumericIdValidator;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.gameplay.MultipartData;
import com.stonebreak.gameplay.SboGameplay;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Stonebreak's game data in an SBO draft: the form it is saved in and what stops a save. The records of
 * {@link SboGameplay} refuse the rest themselves (a weapon without a group, a drop table with a tool listed twice, ...),
 * so a draft cannot hold it.
 */
final class DraftGameData {

    private DraftGameData() {
    }

    /**
     * {@code doc} with its game data in the {@code stonebreak:gameplay} extension, wherever it was read from, with a
     * category always named and lists that hold nothing left out.
     */
    static SBOFormat.Document tidy(SBOFormat.Document doc) {
        SboGameplay g = SboGameplay.of(doc);
        SboGameplay.RecipeData recipes = g.recipes();
        SboGameplay.SmeltingRecipeData smelting = g.smeltingRecipes();
        SboGameplay.FuelTableData fuelTable = g.fuelTable();
        return g.withGameProperties(tidy(g.gameProperties()))
                .withRecipes(recipes == null || recipes.assembly().isEmpty() ? null : recipes)
                .withSmeltingRecipes(smelting == null || smelting.recipes().isEmpty() ? null : smelting)
                .withFuelTable(fuelTable == null || fuelTable.entries().isEmpty() ? null : fuelTable)
                .withDrops(tidy(g.drops()))
                .withMultipart(g.multipart())
                .applyTo(doc);
    }

    private static SboGameplay.GameProperties tidy(SboGameplay.GameProperties p) {
        return p == null ? null : new SboGameplay.GameProperties(p.numericId(), p.hardness(), p.solid(), p.breakable(),
                p.atlasX(), p.atlasY(), p.flower(), p.stackable(), p.maxStackSize(), p.categoryOrDefault().trim(),
                p.placeable(), p.material(), p.requiredTier(), p.facing());
    }

    private static SboGameplay.DropData tidy(SboGameplay.DropData drops) {
        if (drops == null) return null;
        List<SboGameplay.ToolDropOverride> tools = new ArrayList<>();
        for (SboGameplay.ToolDropOverride t : drops.toolOverrides()) {
            tools.add(new SboGameplay.ToolDropOverride(t.toolObjectId(), tidy(t.drops())));
        }
        return new SboGameplay.DropData(tidy(drops.drops()), tools);
    }

    /** Chances go through percent, as the editors have it: what one of them saves, the other saves the same. */
    private static List<SboGameplay.DropEntry> tidy(List<SboGameplay.DropEntry> entries) {
        List<SboGameplay.DropEntry> out = new ArrayList<>();
        for (SboGameplay.DropEntry e : entries) {
            float percent = Math.max(0f, Math.min(100f, e.chance() * 100f));
            out.add(new SboGameplay.DropEntry(e.objectId(), e.minCount(), e.maxCount(), percent / 100f));
        }
        return out;
    }

    /** Null when the game data can be saved, else the first reason why not (a number that is taken comes last). */
    static String problem(SBOFormat.Document doc) {
        SboGameplay g = SboGameplay.of(doc);
        String problem = shapeProblem(g.multipart(), doc.states());
        if (problem != null) return problem;
        if (g.tool() != null && g.tool().materials().isEmpty()) {
            return "Tool: add at least one material it is effective on";
        }
        return numberTaken(g.gameProperties(), doc);
    }

    private static String shapeProblem(MultipartData shape, List<SBOFormat.StateEntry> states) {
        if (shape == null) return null;
        Set<String> known = new HashSet<>();
        states.forEach(s -> known.add(s.name()));
        Set<String> tests = new HashSet<>();
        for (int i = 0; i < shape.parts().size(); i++) {
            MultipartData.Part part = shape.parts().get(i);
            if (!known.contains(part.state())) {
                return "Part " + (i + 1) + " names state '" + part.state() + "', which this SBO lacks.";
            }
            // A test and its opposite are one bit of a cell's shape.
            part.when().forEach((side, c) -> tests.add(side + ":" + c.test() + ":" + c.tag()));
        }
        return tests.size() <= MultipartData.MAX_ATOMS ? null
                : tests.size() + " different neighbour tests; at most " + MultipartData.MAX_ATOMS + " are allowed.";
    }

    private static String numberTaken(SboGameplay.GameProperties p, SBOFormat.Document doc) {
        if (p == null) return null;
        NumericIdValidator.Domain domain = NumericIdValidator.domainFor(doc.objectType());
        return NumericIdValidator.validate(domain, p.numericId(), doc.objectId())
                instanceof NumericIdValidator.Result.Conflict c
                ? "numeric_id_conflict: " + c.numericId() + " is taken by " + c.existingObjectId()
                        + "; change gameProperties.numericId"
                : null;
    }
}
