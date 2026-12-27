package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.ui.data.ActionSpec;
import com.openmason.engine.ui.data.DataCell;
import com.openmason.engine.ui.data.DataCollection;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.stonebreak.crafting.Crafter;
import com.stonebreak.crafting.CraftingRules;
import com.stonebreak.crafting.Ingredient;
import com.stonebreak.crafting.IngredientPlan;
import com.stonebreak.crafting.Recipe;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.network.packet.player.CraftResultS2C;
import com.stonebreak.ui.inventoryScreen.crafting.CraftReport;
import com.stonebreak.ui.inventoryScreen.crafting.CraftingPanel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;

/**
 * The crafting box above the backpack ({@code stonebreak:crafting} 2). {@link CraftingPanel} knows the rules;
 * this is what the inventory document shows of them:
 * <ul>
 *   <li>collection {@code recipes}: every recipe with {@code stack} (its output), {@code can} and
 *       {@code cannot} (whether it could be made now), {@code times} (how often), {@code chance} ("75%"),
 *       {@code certain}, {@code blocked} (only a workbench would do), {@code odds} (what the chance is made of)
 *       and {@code parts}: a {@code stack} to picture, {@code label}, {@code amount} ("3 / 4"),
 *       {@code enough} and {@code items}, the object ids that would do;</li>
 *   <li>root {@code crafting}: {@code station} and {@code nearBench} (where a craft would be made), and
 *       {@code result}, the last answered craft: its {@code number} (0: none yet), {@code recipe},
 *       {@code stack}, {@code report}, {@code good}, and {@code outcomes} attempt by attempt: {@code ok},
 *       {@code slot} (where the item landed; empty: it dropped) and {@code opened} (that slot was empty before).</li>
 * </ul>
 * Action {@code .craft {recipe, times}} (0 times: as many as the parts allow).
 */
public final class CraftingContracts {

    public static final HostContract CRAFTING = HostContract.of("stonebreak:crafting", 2);

    private static final DataType.Obj PART = DataType.object("stack", SlotRecords.STACK, "label", DataType.string(),
        "amount", DataType.string(), "enough", DataType.bool(), "items", DataType.list(DataType.integer(), null));
    private static final DataType.ListOf RECIPES = DataType.list(DataType.object("id", DataType.string(),
        "stack", SlotRecords.STACK, "can", DataType.bool(), "cannot", DataType.bool(), "times", DataType.integer(),
        "chance", DataType.string(), "certain", DataType.bool(), "blocked", DataType.bool(),
        "odds", DataType.string(), "parts", DataType.list(PART, null)), "id");
    private static final DataType.Obj OUTCOME = DataType.object("ok", DataType.bool(), "slot", DataType.string(),
        "opened", DataType.bool());
    private static final DataType.Obj STATE = DataType.object("station", DataType.string(),
        "nearBench", DataType.bool(), "result", DataType.object("number", DataType.integer(),
            "recipe", DataType.string(), "stack", SlotRecords.STACK, "report", DataType.string(),
            "good", DataType.bool(), "outcomes", DataType.list(OUTCOME, null)));

    /** The game behind the box. */
    public interface Services {
        /** The crafting box while the inventory shows it, else null. */
        default CraftingPanel crafting() {
            return null;
        }
    }

    /** What the recipes were worked out from: they only change with it. */
    private record Basis(CraftingPanel panel, Crafter crafter, List<Integer> slots) {
    }

    private final Services services;
    private final DataCollection recipes = new DataCollection(RECIPES);
    private final DataCell state;
    private Basis basis;
    private UiValue lastState = state(false, null);
    private int answered;        // the number of the result shown
    private UiValue result;

    public CraftingContracts(UiHost ui, Services services) {
        this.services = services;
        ui.data().register("recipes", recipes, CRAFTING);
        state = ui.data().register("crafting", new DataCell(STATE, lastState), CRAFTING);
        ui.actions().register(ActionSpec.of(CRAFTING.id() + ".craft", CRAFTING,
            DataType.object("recipe", DataType.string(), "times", DataType.number()), DataType.ANY), (args, ctx) -> {
                CraftingPanel panel = services.crafting();
                String problem = panel == null ? "no inventory is showing"
                    : panel.craft(args.get("recipe") instanceof UiValue.Str s ? s.value() : "",
                        args.get("times") instanceof UiValue.Num n ? (int) n.value() : 0);
                return problem == null ? CompletableFuture.completedFuture(UiValue.NULL)
                    : CompletableFuture.failedFuture(new IllegalStateException(problem));
            });
    }

    /** UI thread, once per frame: republishes the recipes when the slots, the crafter or the place changed. */
    public void poll() {
        CraftingPanel panel = services.crafting();
        if (panel == null) {
            return; // closed: nothing to work out
        }
        Crafter crafter = panel.access().crafter();
        IntFunction<ItemStack> slots = panel.access().slots();
        Basis now = new Basis(panel, crafter, contents(slots));
        if (!now.equals(basis)) {
            basis = now;
            List<UiValue> all = new ArrayList<>();
            for (Recipe recipe : panel.recipes()) {
                all.add(recipe(panel, recipe, CraftingRules.odds(recipe, crafter), slots));
            }
            recipes.setAll(all);
        }
        CraftingPanel.Result last = panel.last();
        if (last != null && last.number() != answered) { // worked out once: the player moves the items on
            answered = last.number();
            result = result(last, slots);
        }
        UiValue s = state(crafter.nearWorkbench(), result);
        if (!s.equals(lastState)) {
            lastState = s;
            state.set(s);
        }
    }

    /** Back to nothing (world left). */
    public void clear() {
        basis = null;
        answered = 0;
        result = null;
        recipes.setAll(List.of());
        lastState = state(false, null);
        state.set(lastState);
    }

    private static List<Integer> contents(IntFunction<ItemStack> slots) {
        List<Integer> out = new ArrayList<>(2 * Inventory.TOTAL_SLOTS);
        for (int i = 0; i < Inventory.TOTAL_SLOTS; i++) {
            ItemStack s = slots.apply(i);
            out.add(s.isEmpty() ? 0 : s.getBlockTypeId());
            out.add(s.isEmpty() ? 0 : s.getCount());
        }
        return out;
    }

    private static UiValue recipe(CraftingPanel panel, Recipe recipe, CraftingRules.Odds odds,
                                  IntFunction<ItemStack> slots) {
        int times = panel.craftable(recipe, odds);
        List<UiValue> parts = new ArrayList<>();
        for (Recipe.Part part : recipe.getParts()) {
            parts.add(part(part, slots));
        }
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("id", UiValue.of(recipe.getId()));
        m.put("stack", SlotRecords.stack(recipe.getOutput()));
        m.put("can", UiValue.of(times > 0));
        m.put("cannot", UiValue.of(times == 0));
        m.put("times", UiValue.of(times));
        m.put("chance", UiValue.of(odds.percent() + "%"));
        m.put("certain", UiValue.of(odds.certain()));
        m.put("blocked", UiValue.of(!odds.possible()));
        m.put("odds", UiValue.of(switch (odds.basis()) {
            case WORKBENCH -> "Never fails here";
            case SIMPLE -> "Too simple to fail";
            case TOOLS -> "Your tools make it certain";
            case ROLL -> roll(recipe, odds);
            case NEEDS_WORKBENCH -> "Needs a workbench";
        }));
        m.put("parts", new UiValue.Arr(parts));
        return new UiValue.Obj(m);
    }

    private static UiValue part(Recipe.Part part, IntFunction<ItemStack> slots) {
        Ingredient ingredient = part.ingredient();
        List<Item> usable = ingredient.displayItems();
        int held = IngredientPlan.held(ingredient, slots);
        Item shown = usable.getFirst(); // of "any planks", the kind the player has
        for (int i = 0; held > 0 && i < Inventory.TOTAL_SLOTS; i++) {
            ItemStack s = slots.apply(i);
            if (!s.isEmpty() && ingredient.test(s.getItem())) {
                shown = s.getItem();
                break;
            }
        }
        List<UiValue> items = new ArrayList<>();
        for (Item item : usable) {
            items.add(UiValue.of(item.getId()));
        }
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("stack", SlotRecords.stack(new ItemStack(shown, 1)));
        m.put("label", UiValue.of(ingredient instanceof Ingredient.Dictionary d ? "Any " + d.displayName()
            : shown.getName()));
        m.put("amount", UiValue.of(held + " / " + part.count()));
        m.put("enough", UiValue.of(held >= part.count()));
        m.put("items", new UiValue.Arr(items));
        return new UiValue.Obj(m);
    }

    /** What is rolled: {@code "1d20 +3 INT +5 tools vs 13 (Stone)"}. */
    private static String roll(Recipe recipe, CraftingRules.Odds odds) {
        StringBuilder b = new StringBuilder("1d20");
        if (odds.intelligenceBonus() != 0) {
            b.append(String.format(" %+d INT", odds.intelligenceBonus()));
        }
        if (odds.toolBonus() != 0) {
            b.append(String.format(" %+d tools", odds.toolBonus()));
        }
        return b.append(" vs ").append(recipe.getToughness().difficulty())
            .append(" (").append(recipe.getToughness().displayName()).append(')').toString();
    }

    private static UiValue state(boolean nearBench, UiValue result) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("station", UiValue.of(nearBench ? "Workbench in range" : "By hand"));
        m.put("nearBench", UiValue.of(nearBench));
        m.put("result", result != null ? result : result(0, "", null, new CraftReport("", true), List.of()));
        return new UiValue.Obj(m);
    }

    private static UiValue result(CraftingPanel.Result last, IntFunction<ItemStack> slots) {
        CraftResultS2C answer = last.answer();
        int perCraft = last.recipe().getOutput().getCount();
        List<UiValue> outcomes = new ArrayList<>();
        for (int slot : answer.landings()) {
            boolean landed = slot >= 0 && slot < Inventory.TOTAL_SLOTS;
            Map<String, UiValue> m = new LinkedHashMap<>();
            m.put("ok", UiValue.of(slot != CraftResultS2C.FAILED));
            m.put("slot", UiValue.of(landed ? address(slot) : ""));
            // nothing in it but what this craft put there
            m.put("opened", UiValue.of(landed && slots.apply(slot).getCount()
                <= Collections.frequency(answer.landings(), slot) * perCraft));
            outcomes.add(new UiValue.Obj(m));
        }
        return result(last.number(), last.recipe().getId(), last.recipe().getOutput(),
            CraftReport.of(last.recipe(), answer.made(), answer.failed()), outcomes);
    }

    private static UiValue result(int number, String recipe, ItemStack stack, CraftReport report,
                                  List<UiValue> outcomes) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("number", UiValue.of(number));
        m.put("recipe", UiValue.of(recipe));
        m.put("stack", SlotRecords.stack(stack));
        m.put("report", UiValue.of(report.text()));
        m.put("good", UiValue.of(report.good()));
        m.put("outcomes", new UiValue.Arr(outcomes));
        return new UiValue.Obj(m);
    }

    /** The slot address the inventory's grids use for an {@link IngredientPlan} slot. */
    private static String address(int slot) {
        return slot < Inventory.HOTBAR_SIZE ? "hotbar:" + slot : "main:" + (slot - Inventory.HOTBAR_SIZE);
    }
}
