package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.ui.data.ActionSpec;
import com.openmason.engine.ui.data.DataCell;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.stonebreak.input.GameplayAction;
import com.stonebreak.player.combat.magic.runes.Cantrip;
import com.stonebreak.player.combat.magic.runes.RestLimits;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneOrigin;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellCost;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellSlot;
import com.stonebreak.ui.runes.RuneScreenController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * The Arcanist's Runes screen for its document ({@code stonebreak:runes} 1): root {@code runes} with
 * <ul>
 *   <li>{@code open}, {@code tab} ({@code "pouch"} / {@code "rest"}), {@code canRest}, {@code canEdit},
 *       {@code message}, {@code mana};</li>
 *   <li>{@code fresh} / {@code stable} / {@code palette}: one tile per rune type, in {@link RuneType}
 *       order ({@code name}, {@code glyph}, {@code color}, {@code count}, {@code has});</li>
 *   <li>{@code slots}: the spell slots ({@code key}, {@code name}, {@code runes}, {@code status},
 *       {@code cost}, {@code armed}, {@code editing});</li>
 *   <li>{@code draft}: the spelling being edited ({@code text}, {@code cost}, {@code problem});</li>
 *   <li>{@code cantrip}: the chosen cantrip ({@code key}, {@code name}, {@code glyph}, {@code color},
 *       {@code cost}), whether its drop-down is {@code open}, and one entry per element ({@code tiles}:
 *       {@code id}, {@code name} ("Ember (Fire)"), {@code glyph}, {@code color}, {@code chosen});</li>
 *   <li>{@code rest}: the rest plan ({@code rows} per rune type with {@code candidates}, {@code keep},
 *       {@code swapIn}, {@code stored}, {@code swapOut}, {@code batch}; and {@code summary},
 *       {@code problem}, {@code ready}).</li>
 * </ul>
 * Slots fill themselves from the pouch ({@link com.stonebreak.player.combat.magic.runes.RunePouch}).
 * Actions {@code .tab} {tab},
 * {@code .edit} {slot}, {@code .draft-add} {index}, {@code .draft-remove}, {@code .draft-clear},
 * {@code .draft-save}, {@code .draft-cancel}, {@code .cantrip-list} (opens or closes the cantrip's
 * drop-down), {@code .cantrip} {index} (an element's {@link RuneType} ordinal; closes the drop-down),
 * {@code .step} {column, index, delta}, {@code .rest},
 * {@code .close}. Every action succeeds; what it did (or why not) shows in {@code message}.
 * {@link RuneScreenController} keeps every rule.
 */
public final class RuneContracts {

    public static final HostContract RUNES = HostContract.of("stonebreak:runes", 1);

    static final DataType.Obj TILE = DataType.object("id", DataType.string(), "name", DataType.string(),
        "glyph", DataType.string(), "color", DataType.string(), "count", DataType.string(), "has", DataType.bool());
    static final DataType.Obj SLOT = DataType.object("id", DataType.string(), "key", DataType.string(),
        "name", DataType.string(), "runes", DataType.string(), "status", DataType.string(),
        "cost", DataType.string(), "armed", DataType.bool(), "editing", DataType.bool());
    static final DataType.Obj REST_ROW = DataType.object("id", DataType.string(), "name", DataType.string(),
        "glyph", DataType.string(), "color", DataType.string(), "candidates", DataType.string(),
        "keep", DataType.string(), "swapIn", DataType.string(), "stored", DataType.string(),
        "swapOut", DataType.string(), "batch", DataType.string());
    static final DataType.Obj DRAFT = DataType.object("text", DataType.string(), "cost", DataType.string(),
        "problem", DataType.string());
    static final DataType.Obj CANTRIP_TILE = DataType.object("id", DataType.string(), "name", DataType.string(),
        "glyph", DataType.string(), "color", DataType.string(), "chosen", DataType.bool());
    static final DataType.Obj CANTRIP = DataType.object("key", DataType.string(), "name", DataType.string(),
        "glyph", DataType.string(), "color", DataType.string(), "cost", DataType.string(), "open", DataType.bool(),
        "tiles", DataType.list(CANTRIP_TILE, "id"));
    static final DataType.Obj REST = DataType.object("rows", DataType.list(REST_ROW, "id"),
        "summary", DataType.string(), "problem", DataType.string(), "ready", DataType.bool());
    public static final DataType.Obj TYPE = type();

    /** The game behind the screen. */
    public interface Services {
        /** The open Runes screen, or null while it is closed. */
        default RuneScreenController runeScreen() {
            return null;
        }

        /** Closes the Runes screen. @return null, or why it was refused */
        default String closeRuneScreen() {
            return "no runes screen is showing";
        }

        /** The player's INT, for spell costs. */
        default int intelligence() {
            return 10;
        }
    }

    private final Services services;
    private final DataCell cell;
    private UiValue last;

    public RuneContracts(UiHost ui, Services services) {
        this.services = services;
        cell = ui.data().register("runes", new DataCell(TYPE, closed()), RUNES);
        DataType.Obj slotArg = DataType.object("slot", DataType.integer());
        DataType.Obj indexArg = DataType.object("index", DataType.integer());
        action(ui, "tab", DataType.object("tab", DataType.string()),
            (c, a) -> c.showTab("rest".equals(str(a, "tab")) ? RuneScreenController.Tab.REST : RuneScreenController.Tab.POUCH));
        action(ui, "edit", slotArg, (c, a) -> c.beginEdit(integer(a, "slot")));
        action(ui, "draft-add", indexArg, (c, a) -> c.draftAdd(RuneType.byOrdinal(integer(a, "index"))));
        action(ui, "draft-remove", null, (c, a) -> c.draftRemoveLast());
        action(ui, "draft-clear", null, (c, a) -> c.draftClear());
        action(ui, "draft-save", null, (c, a) -> c.saveDraft());
        action(ui, "draft-cancel", null, (c, a) -> c.cancelEdit());
        action(ui, "cantrip-list", null, (c, a) -> c.toggleCantripList());
        action(ui, "cantrip", indexArg, (c, a) -> c.chooseCantrip(RuneType.byOrdinal(integer(a, "index"))));
        action(ui, "step", DataType.object("column", DataType.string(), "index", DataType.integer(),
                "delta", DataType.integer()),
            (c, a) -> c.step(column(str(a, "column")), RuneType.byOrdinal(integer(a, "index")), integer(a, "delta")));
        action(ui, "rest", null, (c, a) -> c.rest());
        ui.actions().register(ActionSpec.of(RUNES.id() + ".close", RUNES, null, DataType.ANY), (args, ctx) -> {
            String problem = services.closeRuneScreen();
            return problem == null ? CompletableFuture.completedFuture(UiValue.NULL)
                : CompletableFuture.failedFuture(new IllegalStateException(problem));
        });
    }

    /** UI thread, once per frame: republishes the screen when anything on it changed. */
    public void poll() {
        RuneScreenController c = services.runeScreen();
        UiValue v = c == null || !c.isVisible() ? closed() : value(c, services.intelligence());
        if (!v.equals(last)) {
            last = v;
            cell.set(v);
        }
    }

    /** Back to empty (world left). */
    public void clear() {
        last = null;
        cell.set(closed());
    }

    // ── values ────────────────────────────────────────────────────────────

    static UiValue.Obj value(RuneScreenController c, int intelligence) {
        var pouch = c.context().pouch();
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("open", UiValue.of(true));
        m.put("tab", UiValue.of(c.tab() == RuneScreenController.Tab.REST ? "rest" : "pouch"));
        m.put("canRest", UiValue.of(c.canRest()));
        m.put("canEdit", UiValue.of(c.canEdit()));
        m.put("message", UiValue.of(c.message()));
        var mana = c.context().mana();
        m.put("mana", UiValue.of("Mana " + Math.round(mana.getMana()) + " / " + Math.round(mana.getMaxMana())));
        m.put("fresh", tiles("fresh", pouch.pool(RuneOrigin.FRESH)));
        m.put("stable", tiles("stable", pouch.pool(RuneOrigin.STABILIZED)));
        m.put("palette", tiles("palette", null));
        List<UiValue> slots = new ArrayList<>();
        for (int i = 0; i < pouch.slotCount(); i++) {
            slots.add(slot(i, pouch.slot(i), c.editSlot() == i, intelligence));
        }
        m.put("slots", new UiValue.Arr(slots));
        m.put("draft", draft(c, intelligence));
        m.put("cantrip", cantrip(pouch.cantrip(), c.isCantripListOpen(), intelligence));
        m.put("rest", rest(c));
        return new UiValue.Obj(m);
    }

    private static UiValue.Arr tiles(String pool, RuneCounts counts) {
        List<UiValue> out = new ArrayList<>();
        for (RuneType t : RuneType.values()) {
            int n = counts == null ? 0 : counts.get(t);
            out.add(new UiValue.Obj(tile(pool + ":" + t.name(), t,
                counts == null ? "" : Integer.toString(n), counts == null || n > 0)));
        }
        return new UiValue.Arr(out);
    }

    private static Map<String, UiValue> tile(String id, RuneType t, String count, boolean has) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("id", UiValue.of(id));
        m.put("name", UiValue.of(t.displayName()));
        m.put("glyph", UiValue.of(t.glyph()));
        m.put("color", UiValue.of(hex(t.color())));
        m.put("count", UiValue.of(count));
        m.put("has", UiValue.of(has));
        return m;
    }

    private static UiValue slot(int i, SpellSlot s, boolean editing, int intelligence) {
        GameplayAction key = GameplayAction.spellSlot(i);
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("id", UiValue.of("slot:" + i));
        m.put("key", UiValue.of(key == null ? Integer.toString(i + 1) : key.defaultKeyName()));
        SpellPattern p = s.pattern();
        m.put("name", UiValue.of(p == null ? "(no spelling)" : p.displayName()));
        StringBuilder runes = new StringBuilder();
        List<String> missing = new ArrayList<>();
        if (p != null) {
            for (int j = 0; j < p.size(); j++) {
                if (j > 0) runes.append(' ');
                boolean filled = s.fills().get(j) != null;
                runes.append(filled ? "[" : "(").append(p.get(j).glyph()).append(filled ? "]" : ")");
                if (!filled) missing.add(p.get(j).glyph());
            }
        }
        m.put("runes", UiValue.of(runes.toString()));
        // a slot fills itself, so one not ready is short of runes the pouch does not hold
        m.put("status", UiValue.of(p == null ? "empty" : s.isArmed() ? "ready"
            : "needs " + String.join(" ", missing)));
        m.put("cost", UiValue.of(p == null ? "" : manaText(p, intelligence)));
        m.put("armed", UiValue.of(s.isArmed()));
        m.put("editing", UiValue.of(editing));
        return new UiValue.Obj(m);
    }

    private static UiValue draft(RuneScreenController c, int intelligence) {
        List<RuneType> d = c.draft();
        String problem = c.draftProblem();
        String text = c.editSlot() < 0 ? ""
            : d.isEmpty() ? "(empty: saving clears the slot)"
            : String.join(" + ", d.stream().map(RuneType::displayName).toList());
        String cost = c.editSlot() < 0 || d.isEmpty() || problem != null ? "" : manaText(new SpellPattern(d), intelligence);
        return new UiValue.Obj(Map.of("text", UiValue.of(text), "cost", UiValue.of(cost),
            "problem", UiValue.of(problem == null ? "" : problem)));
    }

    private static UiValue cantrip(RuneType chosen, boolean open, int intelligence) {
        List<UiValue> tiles = new ArrayList<>();
        for (RuneType t : RuneType.values()) {
            if (!t.isElement()) continue;
            Map<String, UiValue> m = new LinkedHashMap<>();
            m.put("id", UiValue.of("cantrip:" + t.name()));
            m.put("name", UiValue.of(cantripName(t)));
            m.put("glyph", UiValue.of(t.glyph()));
            m.put("color", UiValue.of(hex(t.color())));
            m.put("chosen", UiValue.of(t == chosen));
            tiles.add(new UiValue.Obj(m));
        }
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("key", UiValue.of(GameplayAction.CAST_CANTRIP.defaultKeyName()));
        m.put("name", UiValue.of(cantripName(chosen)));
        m.put("glyph", UiValue.of(chosen.glyph()));
        m.put("color", UiValue.of(hex(chosen.color())));
        m.put("cost", UiValue.of(Math.round(SpellCost.manaPaid(Cantrip.baseManaCost(), intelligence, 1f)) + " mana"));
        m.put("open", UiValue.of(open));
        m.put("tiles", new UiValue.Arr(tiles));
        return new UiValue.Obj(m);
    }

    /** "Ember (Fire)". */
    private static String cantripName(RuneType element) {
        return Cantrip.displayName(element) + " (" + element.displayName() + ")";
    }

    private static UiValue rest(RuneScreenController c) {
        RestLimits lim = c.limits();
        List<UiValue> rows = new ArrayList<>();
        for (RuneType t : RuneType.values()) {
            Map<String, UiValue> m = new LinkedHashMap<>();
            m.put("id", UiValue.of("rest:" + t.name()));
            m.put("name", UiValue.of(t.displayName()));
            m.put("glyph", UiValue.of(t.glyph()));
            m.put("color", UiValue.of(hex(t.color())));
            m.put("candidates", UiValue.of(Integer.toString(lim.candidates().get(t))));
            m.put("keep", UiValue.of(Integer.toString(c.keep().get(t))));
            m.put("swapIn", UiValue.of(Integer.toString(c.swapIn().get(t))));
            m.put("stored", UiValue.of(Integer.toString(lim.stable().get(t))));
            m.put("swapOut", UiValue.of(Integer.toString(c.swapOut().get(t))));
            m.put("batch", UiValue.of(Integer.toString(c.batch().get(t))));
            rows.add(new UiValue.Obj(m));
        }
        var params = c.params();
        String summary = "Stabilize " + c.keep().total() + " / " + lim.maxStabilize()
            + "   Swaps " + c.swapIn().total() + " / " + lim.swapBudget(c.keep().total())
            + "   Stored " + lim.stable().total() + " / " + params.capacity()
            + "   Tomorrow " + c.batch().total() + " / " + params.batchSize();
        String problem = c.canRest() ? c.restProblem() : null;
        return new UiValue.Obj(Map.of("rows", new UiValue.Arr(rows), "summary", UiValue.of(summary),
            "problem", UiValue.of(problem == null ? "" : problem), "ready", UiValue.of(c.canRest() && problem == null)));
    }

    private static String manaText(SpellPattern p, int intelligence) {
        return Math.round(SpellCost.manaPaid(p.baseManaCost(), intelligence, 1f)) + " mana";
    }

    static UiValue.Obj closed() {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("open", UiValue.of(false));
        m.put("tab", UiValue.of("pouch"));
        m.put("canRest", UiValue.of(false));
        m.put("canEdit", UiValue.of(false));
        m.put("message", UiValue.of(""));
        m.put("mana", UiValue.of(""));
        m.put("fresh", new UiValue.Arr(List.of()));
        m.put("stable", new UiValue.Arr(List.of()));
        m.put("palette", new UiValue.Arr(List.of()));
        m.put("slots", new UiValue.Arr(List.of()));
        m.put("draft", new UiValue.Obj(Map.of("text", UiValue.of(""), "cost", UiValue.of(""),
            "problem", UiValue.of(""))));
        m.put("cantrip", new UiValue.Obj(Map.of("key", UiValue.of(""), "name", UiValue.of(""),
            "glyph", UiValue.of(""), "color", UiValue.of(""), "cost", UiValue.of(""), "open", UiValue.of(false),
            "tiles", new UiValue.Arr(List.of()))));
        m.put("rest", new UiValue.Obj(Map.of("rows", new UiValue.Arr(List.of()), "summary", UiValue.of(""),
            "problem", UiValue.of(""), "ready", UiValue.of(false))));
        return new UiValue.Obj(m);
    }

    private static DataType.Obj type() {
        Map<String, DataType> f = new LinkedHashMap<>();
        f.put("open", DataType.bool());
        f.put("tab", DataType.string());
        f.put("canRest", DataType.bool());
        f.put("canEdit", DataType.bool());
        f.put("message", DataType.string());
        f.put("mana", DataType.string());
        f.put("fresh", DataType.list(TILE, "id"));
        f.put("stable", DataType.list(TILE, "id"));
        f.put("palette", DataType.list(TILE, "id"));
        f.put("slots", DataType.list(SLOT, "id"));
        f.put("draft", DRAFT);
        f.put("cantrip", CANTRIP);
        f.put("rest", REST);
        return DataType.object(f);
    }

    /** {@code #RRGGBB} of an ARGB colour. */
    static String hex(int argb) {
        return String.format("#%06X", argb & 0xFFFFFF);
    }

    private static RuneScreenController.Column column(String name) {
        return switch (name) {
            case "keep" -> RuneScreenController.Column.KEEP;
            case "swapIn" -> RuneScreenController.Column.SWAP_IN;
            case "swapOut" -> RuneScreenController.Column.SWAP_OUT;
            case "batch" -> RuneScreenController.Column.BATCH;
            default -> null;
        };
    }

    /** An action on the open screen: runs the rule and republishes, so the message shows at once. */
    private void action(UiHost ui, String name, DataType.Obj params,
                        java.util.function.BiFunction<RuneScreenController, UiValue.Obj, String> rule) {
        ui.actions().register(ActionSpec.of(RUNES.id() + "." + name, RUNES, params, DataType.ANY)
            .withReentrancy(ActionSpec.Reentrancy.PARALLEL), (args, ctx) -> {
            RuneScreenController c = services.runeScreen();
            if (c == null || !c.isVisible()) {
                return CompletableFuture.failedFuture(new IllegalStateException("no runes screen is showing"));
            }
            rule.apply(c, args instanceof UiValue.Obj o ? o : new UiValue.Obj(Map.of()));
            poll();
            return CompletableFuture.completedFuture(UiValue.NULL);
        });
    }

    private static String str(UiValue.Obj args, String k) {
        return args.get(k) instanceof UiValue.Str s ? s.value() : "";
    }

    private static int integer(UiValue.Obj args, String k) {
        return args.get(k) instanceof UiValue.Num n ? (int) n.value() : -1;
    }
}
