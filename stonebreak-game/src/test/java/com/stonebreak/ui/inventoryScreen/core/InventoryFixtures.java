package com.stonebreak.ui.inventoryScreen.core;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.crafting.Crafter;
import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.Ingredient;
import com.stonebreak.crafting.IngredientPlan;
import com.stonebreak.crafting.Recipe;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.rpg.backgrounds.BackgroundDefinition;
import com.stonebreak.ui.TabStripLayout;
import com.stonebreak.ui.inventoryScreen.crafting.CraftingAccess;
import com.stonebreak.ui.support.UiTestFixtures;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The player the inventory screen's fidelity gate (#300) opens (the frozen legacy captures show the
 * same players): an inventory and a character per variant, plus the rules' geometry. Block items only (their icons are GL, ledger hard visual 2).
 *
 * <p>Contents: {@code empty} (a fresh level 1 character, no vitals); {@code stocked} (stacks with
 * counts, the hotbar's selected slot 2, a level 3
 * character with 40 xp, vitals 17/20 HP, 6/10 MP, 30/40 SP and background bonuses on its
 * ability scores). Not a test class.
 */
public final class InventoryFixtures {

    private InventoryFixtures() {
    }

    /** One player: what the screen is bound to. */
    public record Player3(Inventory inventory, CharacterStats stats) {
    }

    public static Player3 player(String content) {
        Inventory inv = UiTestFixtures.emptyInventory();
        CharacterStats stats;
        switch (content) {
            case "empty" -> stats = new CharacterStats(null);
            case "stocked" -> {
                inv.setMainInventorySlot(0, new ItemStack(BlockType.DIRT, 64));
                inv.setMainInventorySlot(4, new ItemStack(BlockType.STONE, 7));
                inv.setMainInventorySlot(13, new ItemStack(BlockType.SAND, 1));
                inv.setMainInventorySlot(26, new ItemStack(BlockType.COBBLESTONE, 32));
                inv.setHotbarSlot(0, new ItemStack(BlockType.WOOD, 12));
                inv.setHotbarSlot(2, new ItemStack(BlockType.GRAVEL, 5));
                inv.setHotbarSlot(8, new ItemStack(BlockType.DIRT, 2));
                inv.setSelectedHotbarSlotIndex(2);
                Player p = mock(Player.class);
                when(p.getHealth()).thenReturn(17f);
                when(p.getMaxHealth()).thenReturn(20f);
                when(p.getMana()).thenReturn(6f);
                when(p.getMaxMana()).thenReturn(10f);
                when(p.getStamina()).thenReturn(30f);
                when(p.getMaxStamina()).thenReturn(40f);
                stats = new CharacterStats(p);
                stats.applyBackground(new BackgroundDefinition("fixture", "Fixture", "",
                    new int[]{4, 2, 3, 0, -2, 1}, new String[0]));
                stats.addXp(40);
            }
            default -> throw new IllegalArgumentException("inventory content must be empty or stocked: " + content);
        }
        return new Player3(inv, stats);
    }

    /**
     * A fixed recipe table (block outputs and parts only: block icons are GL, so a raster capture shows frames
     * and text). From the stocked player: planks (never fail), cobblestone (a risky roll) and stone can be made,
     * the furnace and the ice (metal: a workbench only) cannot.
     */
    public static CraftingManager recipes() {
        CraftingManager m = new CraftingManager();
        m.registerRecipe(new Recipe("planks", List.of(part(BlockType.WOOD, 1)), new ItemStack(BlockType.WOOD_PLANKS, 4), true));
        m.registerRecipe(new Recipe("cobble", List.of(part(BlockType.STONE, 2)), new ItemStack(BlockType.COBBLESTONE, 1)));
        m.registerRecipe(new Recipe("stone", List.of(part(BlockType.COBBLESTONE, 4), part(BlockType.SAND, 1),
            part(BlockType.GRAVEL, 1)), new ItemStack(BlockType.STONE, 1)));
        m.registerRecipe(new Recipe("furnace", List.of(part(BlockType.COBBLESTONE, 40)), new ItemStack(BlockType.FURNACE, 1)));
        m.registerRecipe(new Recipe("ice", List.of(part(BlockType.IRON_ORE, 1)), new ItemStack(BlockType.ICE, 1)));
        return m;
    }

    private static Recipe.Part part(BlockType block, int count) {
        return new Recipe.Part(new Ingredient.Single(block), count);
    }

    /** What {@code inventory}'s player crafts with; records what is asked of the server. */
    public static final class Crafting implements CraftingAccess {
        private final Inventory inventory;
        private final List<String> requests;
        public Crafter crafter = new Crafter(2, 0, false, false);

        Crafting(Inventory inventory, List<String> requests) {
            this.inventory = inventory;
            this.requests = requests;
        }

        @Override
        public IntFunction<ItemStack> slots() {
            return IngredientPlan.slotsOf(inventory);
        }

        @Override
        public Crafter crafter() {
            return crafter;
        }

        @Override
        public void request(String recipeId, int times) {
            requests.add("craft:" + recipeId + " x" + times);
        }
    }

    /** The screen's slot rules over {@code p}. */
    public static InventoryInputManager input(Player3 p) {
        return new InventoryInputManager(null, p.inventory(), new InventorySlotManager(p.inventory()));
    }

    /**
     * Where the interaction script presses, by the rules' own geometry at the current UI scale: {@code panel}
     * (all three columns), {@code tab0..2}, {@code main0..26}, {@code hot0..8}, {@code equip0..9},
     * {@code crafting} and {@code status0..5}.
     */
    public static Map<String, float[]> rects(int w, int h) {
        float s = com.stonebreak.config.Settings.getInstance().getUiScale();
        InventoryLayoutCalculator.InventoryLayout3Col l3 = InventoryLayoutCalculator.calculateThreeColumnLayout(w, h);
        InventoryLayoutCalculator.InventoryLayout l = l3.center;
        int ss = InventoryLayoutCalculator.getSlotSize();
        int pad = InventoryLayoutCalculator.getSlotPadding();
        int pitch = ss + pad;
        Map<String, float[]> out = new LinkedHashMap<>();
        out.put("panel", new float[]{l3.panelStartX, l3.panelStartY, l3.totalPanelWidth, l3.totalPanelHeight});
        int tw = TabStripLayout.tabWidth();
        int th = TabStripLayout.tabHeight();
        for (int i = 0; i < 3; i++) { // Inventory, Character, Talents: the strip centres on TAB_COUNT 4
            out.put("tab" + i, new float[]{TabStripLayout.startX(w) + i * TabStripLayout.stride(),
                TabStripLayout.tabY(l3.panelStartY), tw, th});
        }
        int gx = InventoryLayoutCalculator.gridStartX(l);
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            out.put("main" + i, new float[]{gx + (i % 9) * pitch, l.mainInvContentStartY + pad + (i / 9) * pitch, ss, ss});
        }
        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            out.put("hot" + i, new float[]{gx + i * pitch, l.hotbarRowY, ss, ss});
        }
        // bare panel to the rules: the document's crafting box takes a press only with an empty hand
        out.put("crafting", new float[]{l.panelStartX + 147f * s, l.panelStartY + 100f * s, 160f * s, 42f * s});
        leftColumn(out, l3, s);
        return out;
    }

    /** Which side of the paper doll each worn slot sits on, and how far down. */
    private static final int[] EQUIP_COLUMN = {0, 0, 0, 0, 1, 1, 1, 0, 1, 1};
    private static final int[] EQUIP_ROW = {0, 1, 2, 3, 0, 1, 2, 4, 3, 4};

    /** The left column: the worn slots around the paper doll, and a row of bare panel under the vitals. */
    private static void leftColumn(Map<String, float[]> out, InventoryLayoutCalculator.InventoryLayout3Col l3, float s) {
        int slot = InventoryLayoutCalculator.getSlotSize();
        for (int i = 0; i < 10; i++) {
            // the outer column only has to be bare panel to the rules: their left column is narrower than the document's
            out.put("equip" + i, new float[]{EQUIP_COLUMN[i] == 0 ? l3.leftColX + 6f * s : l3.center.panelStartX - 57f * s,
                l3.leftColY + (6f + 51f * EQUIP_ROW[i]) * s, slot, slot});
        }
        for (int i = 0; i < 6; i++) {
            out.put("status" + i, new float[]{l3.leftColX + (12f + 26f * i) * s, l3.leftColY + l3.leftColH - 40f * s,
                22f * s, 22f * s});
        }
    }

    /** {@code <content>[-hover-<target>]} → the content. */
    public static String content(String variant) {
        int i = variant.indexOf("-hover-");
        return i < 0 ? variant : variant.substring(0, i);
    }

    /** The hover target of a variant ({@code mainN}, {@code hotN}, {@code equipN}, a tab or button), or "". */
    public static String hover(String variant) {
        int i = variant.indexOf("-hover-");
        return i < 0 ? "" : variant.substring(i + "-hover-".length());
    }
}
