package com.stonebreak.crafting;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.weapon.FixedRolls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.stonebreak.crafting.CraftingRules.Basis.NEEDS_WORKBENCH;
import static com.stonebreak.crafting.CraftingRules.Basis.ROLL;
import static com.stonebreak.crafting.CraftingRules.Basis.SIMPLE;
import static com.stonebreak.crafting.CraftingRules.Basis.TOOLS;
import static com.stonebreak.crafting.CraftingRules.Basis.WORKBENCH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The odds of crafting by hand, and what a workbench and tinkering tools change about them. */
class CraftingRulesTest {

    private static final Item[] BY_TOUGHNESS = {ItemType.getByObjectId("stonebreak:leather"), BlockType.WOOD_PLANKS,
            BlockType.SAND, BlockType.COBBLESTONE};

    @AfterEach
    void restoreDice() {
        FixedRolls.restore();
    }

    private static Recipe needing(Item... items) {
        return new Recipe("r", java.util.Arrays.stream(items)
                .map(i -> new Recipe.Part(new Ingredient.Single(i), 1)).toList(), new ItemStack(BlockType.DIRT, 1));
    }

    private static Crafter crafter(int intelligence, int tinkering, boolean tools, boolean bench) {
        return new Crafter(intelligence, tinkering, tools, bench);
    }

    private static CraftingRules.Odds odds(Item item, Crafter crafter) {
        return CraftingRules.odds(needing(item), crafter);
    }

    private static void assertChances(Crafter crafter, int... percents) {
        for (int i = 0; i < percents.length; i++) {
            assertEquals(percents[i], odds(BY_TOUGHNESS[i], crafter).percent(), BY_TOUGHNESS[i].getName());
        }
    }

    /** The table the design was agreed on: soft, wood, earth, stone. */
    @Test
    void theChanceTable() {
        assertChances(crafter(-1, 0, false, false), 85, 75, 65, 35);
        assertChances(crafter(0, 0, false, false), 90, 80, 70, 40);
        assertChances(crafter(3, 0, false, false), 95, 95, 85, 55);
        assertChances(crafter(0, 1, true, false), 100, 100, 95, 65);
    }

    @Test
    void theToughestIngredientDecides() {
        assertEquals(CraftToughness.STONE, needing(ItemType.STICK, BlockType.COBBLESTONE).getToughness());
        assertEquals(CraftToughness.METAL,
                needing(ItemType.getByObjectId("stonebreak:iron_chunk"), ItemType.STICK).getToughness());
    }

    @Test
    void metalIsWorkedAtAWorkbenchOnly() {
        Item iron = ItemType.getByObjectId("stonebreak:iron_chunk");
        CraftingRules.Odds byHand = odds(iron, crafter(20, 10, true, false));
        assertEquals(NEEDS_WORKBENCH, byHand.basis());
        assertFalse(byHand.possible());
        assertFalse(CraftingRules.roll(new java.util.Random(1), byHand));
        assertEquals(WORKBENCH, odds(iron, crafter(-5, 0, false, true)).basis());
        assertTrue(odds(iron, crafter(-5, 0, false, true)).certain());
    }

    @Test
    void toolsDoNothingForTheUntrained() {
        for (Item item : BY_TOUGHNESS) {
            assertEquals(odds(item, crafter(1, 0, false, false)), odds(item, crafter(1, 0, true, false)));
        }
        assertEquals(odds(BlockType.COBBLESTONE, crafter(1, 0, false, false)),
                odds(BlockType.COBBLESTONE, crafter(1, 3, false, false)), "nor does training without the tools");
    }

    @Test
    void toolsMakeWoodCertainAndHelpWithTheRestByLevel() {
        assertEquals(TOOLS, odds(BlockType.WOOD_PLANKS, crafter(-5, 1, true, false)).basis());
        CraftingRules.Odds stone = odds(BlockType.COBBLESTONE, crafter(0, 3, true, false));
        assertEquals(ROLL, stone.basis());
        assertEquals(CraftingRules.TOOL_BONUS + 3, stone.toolBonus());
        assertEquals(75, stone.percent());
    }

    @Test
    void aRollIsNeverHopelessNorCertain() {
        assertEquals(5, odds(BlockType.COBBLESTONE, crafter(-30, 0, false, false)).percent());
        assertEquals(95, odds(BlockType.COBBLESTONE, crafter(30, 0, false, false)).percent());
    }

    @Test
    void simpleRecipesNeverFail() {
        Recipe r = new Recipe("r", needing(BlockType.WOOD).getParts(), new ItemStack(ItemType.STICK, 1), true);
        assertEquals(SIMPLE, CraftingRules.odds(r, crafter(-5, 0, false, false)).basis());
        assertTrue(CraftingRules.odds(r, crafter(-5, 0, false, false)).certain());
    }

    /** The percentage shown is the share of d20 faces that really succeed. */
    @Test
    void theDiceMatchTheShownPercentage() {
        for (int intelligence : new int[]{-30, -1, 0, 3, 30}) {
            CraftingRules.Odds odds = odds(BlockType.COBBLESTONE, crafter(intelligence, 0, false, false));
            int wins = 0;
            for (int face = 1; face <= 20; face++) {
                FixedRolls.install(face, false);
                if (CraftingRules.roll(new java.util.Random(1), odds)) wins++;
            }
            assertEquals(odds.percent(), wins * 5, "INT " + intelligence);
        }
    }
}
