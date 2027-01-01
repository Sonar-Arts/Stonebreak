package com.stonebreak.frozen;

import com.stonebreak.util.BlockPos;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * A meat rack's hooks: {@link #HOOKS} of them along the crossbar, each holding a stack of one
 * food. Only food hangs here. What is on each hook is drawn hanging from it
 * ({@code rendering.models.entities.MeatRackItemRenderer}), so the rack shows what it stores.
 *
 * <p>State string: {@code meat_rack:grid=<token>|<token>|<token>}, hook 0 at the rack's west end.
 * Like a chest's, it names no mesh variant, so hanging food never remeshes the chunk.
 */
public final class FrozenMeatRackState extends FrozenSlotGridState {

    public static final String STATE_PREFIX = "meat_rack:";
    public static final int HOOKS = 3;

    public FrozenMeatRackState(BlockPos pos) {
        super(STATE_PREFIX, HOOKS, pos);
    }

    public static boolean isMeatRackState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /** Whether {@code item} can hang on a rack: food only. */
    public static boolean accepts(Item item) {
        return item instanceof ItemType type && type.isFood();
    }

    /**
     * Hangs as much of {@code food} as there is room for — topping up a hook of the same food
     * first, then a bare hook. {@code food} keeps the rest.
     *
     * @return how many were hung
     */
    public int hang(FrozenItemStack food) {
        if (food == null || food.isEmpty() || !accepts(food.getItem())) {
            return 0;
        }
        int before = food.getCount();
        fill(getSlots(), food);
        return before - food.getCount();
    }

    /** How many of {@code food} {@link #hang} would take right now, changing nothing. */
    public int roomFor(FrozenItemStack food) {
        if (food == null || food.isEmpty() || !accepts(food.getItem())) {
            return 0;
        }
        FrozenItemStack[] hooks = getSlots();
        FrozenItemStack[] probe = new FrozenItemStack[hooks.length];
        for (int i = 0; i < hooks.length; i++) {
            probe[i] = hooks[i] == null ? null : hooks[i].copy();
        }
        FrozenItemStack copy = food.copy();
        fill(probe, copy);
        return food.getCount() - copy.getCount();
    }

    /** Takes the whole stack off the last hook that has any, or {@code null} when the rack is bare. */
    public FrozenItemStack takeLast() {
        FrozenItemStack[] hooks = getSlots();
        for (int i = hooks.length - 1; i >= 0; i--) {
            FrozenItemStack s = hooks[i];
            if (s != null && !s.isEmpty()) {
                hooks[i] = FrozenItemStackStateCodec.empty();
                return s;
            }
        }
        return null;
    }

    /** Puts {@code stack} back on hook {@code hook} (what a taker had no room for). */
    public void restore(int hook, FrozenItemStack stack) {
        getSlots()[hook] = stack == null || stack.isEmpty() ? FrozenItemStackStateCodec.empty() : stack;
    }

    /** The hook {@link #takeLast} would take from, or -1 when the rack is bare. */
    public int lastFilledHook() {
        FrozenItemStack[] hooks = getSlots();
        for (int i = hooks.length - 1; i >= 0; i--) {
            if (hooks[i] != null && !hooks[i].isEmpty()) {
                return i;
            }
        }
        return -1;
    }
}
