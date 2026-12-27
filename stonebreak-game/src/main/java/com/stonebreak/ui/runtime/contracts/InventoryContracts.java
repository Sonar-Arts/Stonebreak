package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.ui.data.ActionSpec;
import com.openmason.engine.ui.data.DataCell;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.player.CharacterStats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The inventory screen's own contracts (#300): {@code stonebreak:player.character} 1, root
 * {@code character} ({@link CharacterRecord}: the side columns' level, vitals and ability scores), and
 * {@code stonebreak:screen.inventory} 3: root {@code equipment} (slot records {@code equip:<i>} of the worn
 * slots that work, {@code trinket1} and {@code trinket2}), action {@code .tab {tab}} switching to one of the
 * character sheet's tabs ({@link #TABS}).
 * The other slots are the shared {@code stonebreak:inventory} contract's.
 */
public final class InventoryContracts {

    public static final HostContract CHARACTER = HostContract.of("stonebreak:player.character", 1);
    public static final HostContract SCREEN = HostContract.of("stonebreak:screen.inventory", 3);

    /** The tab strip's tabs a click can switch to (the first, Inventory, is the screen itself). */
    /**
     * {@code stonebreak:player.progression} 1: what the merged Character tab spends and lists besides the
     * {@link CharacterRecord}: root {@code progression} {@code {present, pending, classLine, pools: [{line, text}],
     * feats: [{line, text, dim}], str: {minus, plus}, dex, con, int, wis, cha}} (an arrow is offered while its
     * flag is true; {@code minus} only while that ability holds an unconfirmed point), and the actions {@code .ability {index, delta}} (one point up or down, the legacy ability
     * tiles' rule), {@code .refund {index}} (takes back a point spent this panel session, never a saved one) and
     * {@code .confirm} (keeps the session's allocations; {@code pending} says there are any).
     */
    public static final HostContract PROGRESSION = HostContract.of("stonebreak:player.progression", 1);
    /** The character sheet's only tab reached from the inventory (the Character tab is the inventory itself). */
    public static final List<String> TABS = List.of("talents");

    private static final DataType.Obj EQUIPMENT_TYPE =
        DataType.object("trinket1", SlotRecords.SLOT, "trinket2", SlotRecords.SLOT);

    /** The game behind the screen; actions return null on success or why they refused. */
    public interface Services {
        /** The local character, or null outside a world. */
        default CharacterStats characterStats() {
            return null;
        }

        /** The local player's inventory, or null outside a world. */
        default Inventory inventory() {
            return null;
        }

        /** Closes the inventory and opens the character sheet on {@code tab} (one of {@link #TABS}). */
        default String inventoryTab(String tab) {
            return "no inventory is showing";
        }

        /**
         * One ability point up ({@code delta > 0}) on ability {@code index} (0-5), or back down: in the game a
         * point only comes back while it is unconfirmed (spent this panel session), never a confirmed or saved
         * one. Lowering a score freely belongs to character creation.
         */
        default String pressAbility(int index, int delta) {
            return "no character panel is open";
        }

        /** Takes back one point of ability {@code index} spent since the panel session opened. */
        default String refundAbility(int index) {
            return "no character panel is open";
        }

        /** The ability scores as last confirmed (the panel session's baseline), or null when no session is open. */
        default int[] confirmedAbilityScores() {
            return null;
        }

        /** True while the panel session holds allocations that Confirm would keep. */
        default boolean progressionPending() {
            return false;
        }

        /** Keeps the panel session's allocations (the Confirm button). */
        default String confirmProgression() {
            return "no character panel is open";
        }
    }

    private final Services services;
    private final DataCell character;
    private CharacterRecord last = CharacterRecord.NONE;
    private final DataCell equipment;
    private UiValue lastEquipment = equipment(null);
    private final DataCell progression;
    private UiValue lastProgression = NO_PROGRESSION;

    public InventoryContracts(UiHost ui, Services services) {
        this.services = services;
        character = ui.data().register("character", new DataCell(CharacterRecord.TYPE, CharacterRecord.NONE.value()),
            CHARACTER);
        ui.actions().register(ActionSpec.of(SCREEN.id() + ".tab", SCREEN, DataType.object("tab", DataType.string()),
            DataType.ANY), (args, ctx) -> {
                String tab = args.get("tab") instanceof UiValue.Str s ? s.value() : "";
                String problem = TABS.contains(tab) ? services.inventoryTab(tab)
                    : "tab must be one of " + TABS;
                return problem == null ? CompletableFuture.completedFuture(UiValue.NULL)
                    : CompletableFuture.failedFuture(new IllegalArgumentException(problem));
            });
        equipment = ui.data().register("equipment", new DataCell(EQUIPMENT_TYPE, equipment(null)), SCREEN);
        progression = ui.data().register("progression", new DataCell(DataType.ANY, NO_PROGRESSION), PROGRESSION);
        ui.actions().register(ActionSpec.of(PROGRESSION.id() + ".ability", PROGRESSION,
            DataType.object("index", DataType.number(), "delta", DataType.number()), DataType.ANY), (args, ctx) ->
                done(services.pressAbility(number(args, "index"), number(args, "delta"))));
        ui.actions().register(ActionSpec.of(PROGRESSION.id() + ".refund", PROGRESSION,
            DataType.object("index", DataType.number()), DataType.ANY), (args, ctx) ->
                done(services.refundAbility(number(args, "index"))));
        ui.actions().register(ActionSpec.of(PROGRESSION.id() + ".confirm", PROGRESSION, DataType.object(),
            DataType.ANY), (args, ctx) -> done(services.confirmProgression()));
    }

    private CompletableFuture<UiValue> done(String problem) {
        poll();
        return problem == null ? CompletableFuture.completedFuture(UiValue.NULL)
            : CompletableFuture.failedFuture(new IllegalStateException(problem));
    }

    private static int number(UiValue args, String key) {
        return args instanceof UiValue.Obj o && o.get(key) instanceof UiValue.Num n ? (int) n.value() : -1;
    }

    private static final UiValue NO_PROGRESSION = progression(null, false, null);

    /** The {@code progression} root for a character (null: none). */
    static UiValue progression(CharacterStats s, boolean pending, int[] confirmed) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("present", UiValue.of(s != null));
        m.put("pending", UiValue.of(s != null && pending));
        m.put("classLine", UiValue.of(s == null ? "" : "Class: " + s.getCharacterClass()));
        List<UiValue> pools = new ArrayList<>();
        List<UiValue> feats = new ArrayList<>();
        if (s != null) {
            pools.add(line("ap", "AP: " + s.getRemainingAp(), false));
            pools.add(line("cp", "CP: " + s.getRemainingCp(), false));
            pools.add(line("sp", "SP: " + s.getRemainingSkillPoints(), false));
            pools.add(line("wtp", "WTP: " + s.getRemainingWtp(), false));
            pools.add(line("fp", "FP: " + s.getRemainingFeatPoints(), false));
            List<String> owned = s.getFeats();
            if (owned.isEmpty()) {
                feats.add(line("0", "(None)", true));
            } else {
                // four lines fit the stat column: three feats and how many more (all of them are on Talents > Feats)
                int shown = owned.size() <= 4 ? owned.size() : 3;
                for (int i = 0; i < shown; i++) {
                    feats.add(line(String.valueOf(i), owned.get(i), false));
                }
                if (owned.size() > shown) {
                    feats.add(line("more", "+" + (owned.size() - shown) + " more", true));
                }
            }
        }
        m.put("pools", new UiValue.Arr(pools));
        m.put("feats", new UiValue.Arr(feats));
        int[] scores = s == null ? new int[6] : s.getAbilityScores();
        for (int i = 0; i < CharacterRecord.ABILITIES.size(); i++) {
            Map<String, UiValue> a = new LinkedHashMap<>();
            // only an unconfirmed point comes back: nothing is lowered below what was confirmed
            a.put("minus", UiValue.of(s != null && confirmed != null && scores[i] > confirmed[i]));
            a.put("plus", UiValue.of(s != null && s.getRemainingAp() > 0));
            m.put(CharacterRecord.ABILITIES.get(i), new UiValue.Obj(a));
        }
        return new UiValue.Obj(m);
    }

    private static UiValue line(String key, String text, boolean dim) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("line", UiValue.of(key));
        m.put("text", UiValue.of(text));
        m.put("dim", UiValue.of(dim));
        return new UiValue.Obj(m);
    }

    /** The {@code equipment} root (null: nothing worn). */
    private static UiValue equipment(Inventory inventory) {
        return new UiValue.Obj(Map.of("trinket1", worn(inventory, EquipmentSlot.TRINKET_1),
            "trinket2", worn(inventory, EquipmentSlot.TRINKET_2)));
    }

    private static UiValue worn(Inventory inventory, EquipmentSlot slot) {
        return SlotRecords.slot("equip:" + slot.ordinal(), inventory == null ? null : inventory.getEquipment(slot), false);
    }

    /** UI thread, once per frame: republishes the character when anything shown changed. */
    public void poll() {
        CharacterRecord now = CharacterRecord.of(services.characterStats());
        if (!now.equals(last)) {
            last = now;
            character.set(now.value());
        }
        UiValue e = equipment(services.inventory());
        if (!e.equals(lastEquipment)) {
            lastEquipment = e;
            equipment.set(e);
        }
        UiValue p = progression(services.characterStats(), services.progressionPending(),
            services.confirmedAbilityScores());
        if (!p.equals(lastProgression)) {
            lastProgression = p;
            progression.set(p);
        }
    }

    /** Back to no character (world left). */
    public void clear() {
        last = CharacterRecord.NONE;
        character.set(CharacterRecord.NONE.value());
        lastEquipment = equipment(null);
        equipment.set(lastEquipment);
        lastProgression = NO_PROGRESSION;
        progression.set(NO_PROGRESSION);
    }
}
