package com.stonebreak.ui.inventoryScreen.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.runtime.UiElement;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.crafting.Crafter;
import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.Ingredient;
import com.stonebreak.crafting.Recipe;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.packet.player.CraftResultS2C;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import com.stonebreak.ui.runtime.GameUiDocuments;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * The crafting box above the backpack, in the shipped inventory document: which recipes it lists, what
 * picking one shows and lights up, what its buttons ask for, and how a result plays. The player holds 12 wood
 * (hot0), 7 stone (main4), 32 cobblestone (main26), 1 sand and 5 gravel; recipes list in item order.
 */
class CraftingBoxTest {

    private DocumentInventoryCapture.Stage doc;

    @BeforeEach
    void open() throws Exception {
        assumeTrue(MasonPaint.isAvailable(), "the native UI library is not built");
        doc = new DocumentInventoryCapture.Stage(GameUiDocuments.readScreen(InventoryScreen.DOCUMENT_ID),
            1920, 1080, 1f, InventoryFixtures.player("stocked"));
    }

    @AfterEach
    void close() {
        if (doc != null) {
            doc.close();
        }
    }

    private void press(UiElement el) {
        doc.click(el.rect().x() + el.rect().width() / 2f, el.rect().y() + el.rect().height() / 2f, 0, 0);
    }

    /** The recipes in the host's order: {@link InventoryFixtures#recipes} by output item id. */
    private UiElement recipe(String id) {
        List<String> order = doc.crafting.recipes().stream().map(r -> r.getId()).toList();
        return doc.view.instance().qAll("#recipe-list .recipe-cell").get(order.indexOf(id));
    }

    private List<String> listed() {
        return doc.crafting.recipes().stream().map(r -> r.getId())
            .filter(id -> recipe(id).rect().width() > 0).sorted().toList();
    }

    private UiElement cell(String name) {
        return doc.element(name).parent();
    }

    private String text(String id) {
        return doc.q(id).text("text");
    }

    /** Lets {@code seconds} of the document's clock pass. */
    private void wait(double seconds) {
        for (int i = 0; i < Math.ceil(seconds / 0.064); i++) {
            doc.settle();
        }
    }

    @Test
    void onlyWhatCanBeMadeIsListedUntilShowAll() {
        assertEquals(List.of("cobble", "planks", "stone"), listed());
        press(doc.q("#show-all"));
        assertEquals(List.of("cobble", "furnace", "ice", "planks", "stone"), listed());
        press(doc.q("#show-all"));
        doc.player.inventory().setHotbarSlot(0, new ItemStack(BlockType.AIR.getId(), 0));
        doc.settle();
        assertEquals(List.of("cobble", "stone"), listed(), "the last wood is gone");
    }

    @Test
    void pickingARecipeLightsItsMaterialsAndTheButtonsAskForIt() {
        press(recipe("cobble"));
        assertTrue(cell("main4").hasClass("need"), "the stone it takes");
        assertFalse(cell("main26").hasClass("need"), "not what it makes");
        assertEquals("50%", text("#chance"));
        press(doc.q("#craft-one"));
        press(doc.q("#craft-five")); // 7 stone make 3
        press(doc.q("#craft-max"));
        assertEquals(List.of("craft:cobble x1", "craft:cobble x3"), doc.requests);
    }

    /** Sticks and the wooden tools have no object id: they are told apart by their item number. */
    @Test
    void onlyTheMaterialLightsAmongItemsWithoutAnObjectId() throws Exception {
        doc.close();
        CraftingManager recipes = new CraftingManager();
        recipes.registerRecipe(new Recipe("ladder", List.of(new Recipe.Part(new Ingredient.Single(ItemType.STICK), 2)),
            new ItemStack(BlockType.WOOD_PLANKS, 1)));
        InventoryFixtures.Player3 player = InventoryFixtures.player("stocked");
        player.inventory().setMainInventorySlot(1, new ItemStack(ItemType.STICK, 5));
        player.inventory().setMainInventorySlot(2, new ItemStack(ItemType.WOODEN_PICKAXE, 1));
        doc = new DocumentInventoryCapture.Stage(GameUiDocuments.readScreen(InventoryScreen.DOCUMENT_ID),
            1920, 1080, 1f, player, recipes);
        press(recipe("ladder"));
        assertTrue(cell("main1").hasClass("need"), "the sticks");
        assertFalse(cell("main2").hasClass("need"), "the wooden pickaxe is no material");
    }

    @Test
    void whatIsMissingLightsAsShortAndCannotBeAskedFor() {
        press(doc.q("#show-all"));
        press(recipe("furnace"));
        assertTrue(cell("main26").hasClass("short"), "32 of 40 cobblestone");
        press(recipe("ice"));
        assertEquals("Needs a workbench", text("#odds"));
        press(doc.q("#craft-one"));
        assertTrue(doc.requests.isEmpty(), "asked for " + doc.requests);
    }

    @Test
    void aWorkbenchInRangeIsShown() {
        assertEquals("By hand", text("#station"));
        doc.craftingAccess.crafter = new Crafter(2, 0, false, true);
        doc.settle();
        assertEquals("Workbench in range", text("#station"));
        press(recipe("cobble"));
        assertEquals("100%", text("#chance"));
    }

    /** The server's answer: the item lands with a dull border, which goes when the stack is picked up. */
    @Test
    void aCraftedItemKeepsABorderUntilItIsPickedUp() {
        press(recipe("planks"));
        doc.player.inventory().setHotbarSlot(0, new ItemStack(BlockType.WOOD, 11));
        doc.player.inventory().setMainInventorySlot(1, new ItemStack(BlockType.WOOD_PLANKS, 4));
        doc.crafting.onCraftResult(new CraftResultS2C("planks", List.of(9 + 1)));
        doc.settle();
        assertTrue(cell("main1").hasClass("arriving"), "hidden until the item gets there");
        wait(1.5);
        assertFalse(cell("main1").hasClass("arriving"));
        assertTrue(cell("main1").hasClass("fresh"));
        assertEquals("Made 4", text("#report"));
        press(doc.element("main1"));
        assertFalse(cell("main1").hasClass("fresh"));
        assertTrue(doc.input.getDragState().isDragging());
    }

    @Test
    void aFailedCraftLandsNothing() {
        press(recipe("cobble"));
        doc.crafting.onCraftResult(new CraftResultS2C("cobble", List.of(CraftResultS2C.FAILED)));
        wait(1.0);
        assertTrue(doc.view.instance().qAll(".fresh").isEmpty());
        assertEquals("Failed, materials lost", text("#report"));
    }
}
