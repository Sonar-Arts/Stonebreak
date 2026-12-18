package com.stonebreak.ui.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_PATTERN_EDIT_MANA_COST;

import com.stonebreak.player.combat.ManaController;
import com.stonebreak.player.combat.magic.runes.Cantrip;
import com.stonebreak.player.combat.magic.runes.RestLimits;
import com.stonebreak.player.combat.magic.runes.RestParams;
import com.stonebreak.player.combat.magic.runes.RestPlan;
import com.stonebreak.player.combat.magic.runes.RestResolver;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RunePouch;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellDescriber;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellSlot;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Everything the Runes screen does, with no drawing: the Pouch tab (see the runes and the spell
 * slots, which fill themselves from the pouch, and near a crafting spot edit a slot's spelling for
 * mana; choose the cantrip anywhere, for free) and the Rest tab
 * (designate stabilizations and swaps, choose tomorrow's batch, rest). Every rule of the runes
 * themselves lives in {@link RunePouch} and {@link RestResolver}; this class holds only what the
 * player is in the middle of. Each action returns null, or a message saying why it did nothing.
 */
public final class RuneScreenController {

    /** How the screen was opened: only a campfire or a slept-through night allows a rest. */
    public enum Source { POUCH, CAMPFIRE, BED }

    public enum Tab { POUCH, REST }

    /** The rest-plan columns the player adjusts. */
    public enum Column { KEEP, SWAP_IN, SWAP_OUT, BATCH }

    /** What the screen works on; suppliers so the screen sees the world as it is now. */
    public record Context(RunePouch pouch, ManaController mana, Supplier<RestParams> params, LongSupplier today,
                          BooleanSupplier nearCraftSpot) { }

    private final Context ctx;
    private boolean visible;
    private Source source = Source.POUCH;
    private Tab tab = Tab.POUCH;
    private int editSlot = -1;
    private final List<RuneType> draft = new ArrayList<>();
    private RuneCounts keep = RuneCounts.EMPTY;
    private RuneCounts swapIn = RuneCounts.EMPTY;
    private RuneCounts swapOut = RuneCounts.EMPTY;
    private RuneCounts batch = RuneCounts.EMPTY;
    private String message = "";
    private boolean cantripListOpen;

    public RuneScreenController(Context ctx) {
        this.ctx = ctx;
    }

    // ── Lifecycle ──────────────────────────────────────────────────────────

    public void open(Source how) {
        visible = true;
        source = how == null ? Source.POUCH : how;
        editSlot = -1;
        draft.clear();
        clearPlan();
        cantripListOpen = false;
        tab = canRest() ? Tab.REST : Tab.POUCH;
        message = source == Source.POUCH || canRest() ? "" : "You have already rested today.";
    }

    public void close() {
        visible = false;
    }

    public boolean isVisible() { return visible; }

    public String showTab(Tab next) {
        if (next == Tab.REST && !canRest()) {
            return say(source == Source.POUCH
                    ? "Rest at a campfire, or sleep through the night, to rest."
                    : "You have already rested today.");
        }
        tab = next;
        cantripListOpen = false;
        return say("");
    }

    // ── Pouch tab: the cantrip ────────────────────────────────────────────

    /** True while the cantrip's drop-down list (the other cantrips to pick from) is showing. */
    public boolean isCantripListOpen() {
        return cantripListOpen;
    }

    /** Opens the cantrip's drop-down list, or closes it when it is already open. */
    public String toggleCantripList() {
        cantripListOpen = !cantripListOpen;
        return say("");
    }

    /**
     * Chooses the cantrip the cast key fires: any element, anywhere, free. Picking one from the
     * drop-down replaces the current cantrip and closes the list.
     */
    public String chooseCantrip(RuneType element) {
        if (!ctx.pouch().chooseCantrip(element)) return say("Cantrips need an element.");
        cantripListOpen = false;
        return say("Cantrip: " + Cantrip.displayName(element) + " (" + element.displayName() + ")");
    }

    // ── Pouch tab: editing spellings ──────────────────────────────────────

    public boolean canEdit() {
        return ctx.nearCraftSpot().getAsBoolean();
    }

    /** Starts editing slot {@code slot}'s spelling (a draft; nothing changes until saved). */
    public String beginEdit(int slot) {
        if (!validSlot(slot)) return say("No such spell slot.");
        if (!canEdit()) return say("Spellings are written at a workbench or campfire.");
        editSlot = slot;
        draft.clear();
        SpellPattern p = ctx.pouch().slot(slot).pattern();
        if (p != null) draft.addAll(p.runes());
        return sayDraft();
    }

    public String draftAdd(RuneType type) {
        if (editSlot < 0) return say("Choose a slot to edit first.");
        if (type == null) return say("No such rune.");
        draft.add(type);
        return sayDraft();
    }

    public String draftRemoveLast() {
        if (editSlot < 0 || draft.isEmpty()) return say("");
        draft.remove(draft.size() - 1);
        return sayDraft();
    }

    public String draftClear() {
        draft.clear();
        return say("");
    }

    public String cancelEdit() {
        editSlot = -1;
        draft.clear();
        return say("");
    }

    /**
     * Saves the draft into the slot being edited: an empty draft clears it. A change costs
     * {@link com.stonebreak.player.PlayerConstants#RUNE_PATTERN_EDIT_MANA_COST} mana; runes already
     * inscribed there go back to the pouch, and the new spelling fills from it.
     */
    public String saveDraft() {
        if (editSlot < 0) return say("Choose a slot to edit first.");
        if (!canEdit()) return say("Spellings are written at a workbench or campfire.");
        SpellPattern next = null;
        if (!draft.isEmpty()) {
            String error = SpellPattern.validate(draft);
            if (error != null) return say(error);
            next = new SpellPattern(draft);
        }
        SpellPattern current = ctx.pouch().slot(editSlot).pattern();
        if (java.util.Objects.equals(current, next)) {
            editSlot = -1;
            return say("");
        }
        if (!ctx.mana().trySpend(RUNE_PATTERN_EDIT_MANA_COST)) {
            return say("Writing a spelling takes " + Math.round(RUNE_PATTERN_EDIT_MANA_COST) + " mana.");
        }
        ctx.pouch().redesign(editSlot, next);
        editSlot = -1;
        draft.clear();
        return say("Spelling saved.");
    }

    // ── Rest tab ──────────────────────────────────────────────────────────

    public boolean canRest() {
        return source != Source.POUCH && ctx.pouch().canRest(ctx.today().getAsLong());
    }

    public RestLimits limits() {
        return RestResolver.preview(ctx.pouch().snapshot(), params());
    }

    /** Moves one count of {@code type} in {@code column} by {@code delta}, within every cap. */
    public String step(Column column, RuneType type, int delta) {
        if (column == null || type == null || delta == 0) return say("");
        RestLimits lim = limits();
        int d = Integer.signum(delta);
        switch (column) {
            case KEEP -> {
                if (d > 0 && (keep.get(type) + 1 > lim.candidates().get(type) - swapIn.get(type)
                        || keep.total() + 1 > lim.maxStabilize())) {
                    return say("No more can be stabilized this rest.");
                }
                keep = d > 0 ? keep.plus(type, 1) : keep.minus(type, 1);
            }
            case SWAP_IN -> {
                if (d > 0 && (swapIn.get(type) + 1 > lim.candidates().get(type) - keep.get(type)
                        || swapIn.total() + 1 > lim.swapBudget(keep.total()))) {
                    return say(lim.swapBudget(keep.total()) == 0
                            ? "Swaps open once the stabilized pool is full." : "No more swaps this rest.");
                }
                swapIn = d > 0 ? swapIn.plus(type, 1) : swapIn.minus(type, 1);
            }
            case SWAP_OUT -> {
                if (d > 0 && (swapOut.get(type) + 1 > lim.stable().get(type)
                        || swapOut.total() + 1 > lim.swapBudget(keep.total()))) {
                    return say(lim.swapBudget(keep.total()) == 0
                            ? "Swaps open once the stabilized pool is full." : "No more swaps this rest.");
                }
                swapOut = d > 0 ? swapOut.plus(type, 1) : swapOut.minus(type, 1);
            }
            case BATCH -> {
                if (d > 0 && batch.total() + 1 > params().batchSize()) {
                    return say("Tomorrow's batch is full.");
                }
                batch = d > 0 ? batch.plus(type, 1) : batch.minus(type, 1);
            }
        }
        fitSwaps(lim);
        return say("");
    }

    /** The plan as designated: swaps pair the runes swapped in with the runes swapped out, in order. */
    public RestPlan plan() {
        List<RuneType> in = swapIn.expand();
        List<RuneType> out = swapOut.expand();
        List<RestPlan.Swap> swaps = new ArrayList<>();
        for (int i = 0; i < Math.min(in.size(), out.size()); i++) swaps.add(new RestPlan.Swap(in.get(i), out.get(i)));
        return new RestPlan(keep, swaps, batch);
    }

    /** Why resting now would be refused, or null when it can go ahead. */
    public String restProblem() {
        if (!canRest()) return "You cannot rest now.";
        if (swapIn.total() != swapOut.total()) return "Pair every rune swapped in with one swapped out.";
        return RestResolver.validate(plan(), params());
    }

    /** Rests: the pouch becomes the resolved pouch, and the screen returns to the Pouch tab. */
    public String rest() {
        String problem = restProblem();
        if (problem != null) return say(problem);
        ctx.pouch().restore(RestResolver.resolve(ctx.pouch().snapshot(), plan(), params(),
                ctx.today().getAsLong(), new SplittableRandom()));
        clearPlan();
        tab = Tab.POUCH;
        return say("Rested. Your new runes are in the pouch.");
    }

    // ── State for the view ────────────────────────────────────────────────

    public Source source() { return source; }

    public Tab tab() { return tab; }

    public int editSlot() { return editSlot; }

    public List<RuneType> draft() { return List.copyOf(draft); }

    /** Why the draft is not a valid spelling, or null (an empty draft clears the slot). */
    public String draftProblem() {
        return draft.isEmpty() ? null : SpellPattern.validate(draft);
    }

    public RuneCounts keep() { return keep; }

    public RuneCounts swapIn() { return swapIn; }

    public RuneCounts swapOut() { return swapOut; }

    public RuneCounts batch() { return batch; }

    public String message() { return message; }

    public Context context() { return ctx; }

    /** The rest levers for the character as it is now. */
    public RestParams params() { return ctx.params().get(); }

    public SpellSlot slot(int i) { return ctx.pouch().slot(i); }

    // ── internals ─────────────────────────────────────────────────────────

    private void clearPlan() {
        keep = RuneCounts.EMPTY;
        swapIn = RuneCounts.EMPTY;
        swapOut = RuneCounts.EMPTY;
        batch = RuneCounts.EMPTY;
    }

    /** Lowering stabilizations can close swaps: trims swaps back inside the budget. */
    private void fitSwaps(RestLimits lim) {
        int budget = lim.swapBudget(keep.total());
        swapIn = trim(swapIn, budget);
        swapOut = trim(swapOut, budget);
    }

    private static RuneCounts trim(RuneCounts c, int max) {
        RuneCounts out = c;
        RuneType[] types = RuneType.values();
        for (int i = types.length - 1; i >= 0 && out.total() > max; i--) {
            out = out.minus(types[i], Math.min(out.get(types[i]), out.total() - max));
        }
        return out;
    }

    /** Shows what the draft would do, in words; an invalid or empty draft says nothing here. */
    private String sayDraft() {
        message = draft.isEmpty() || draftProblem() != null ? "" : SpellDescriber.describe(new SpellPattern(draft));
        return null; // what it does is no refusal
    }

    private boolean validSlot(int slot) {
        return slot >= 0 && slot < ctx.pouch().slotCount();
    }

    private String say(String text) {
        message = text == null ? "" : text;
        return text == null || text.isEmpty() ? null : text;
    }
}
