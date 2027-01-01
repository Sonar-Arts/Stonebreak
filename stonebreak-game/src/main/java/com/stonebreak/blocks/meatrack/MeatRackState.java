package com.stonebreak.blocks.meatrack;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.container.SlotGridState;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.util.BlockPos;

import java.lang.foreign.MemorySegment;

/**
 * A meat rack's hooks along the crossbar, each with a stack of one food, hook 0 at the rack's west end. Only food hangs here, and each hook draws
 * what is on it ({@code rendering.models.entities.MeatRackItemRenderer}).
 */
public final class MeatRackState extends SlotGridState {

    public static final String STATE_PREFIX = "meat_rack:";
    public static final int HOOKS = ContainersAbi.SBG_RACK_SLOTS;

    public MeatRackState(BlockPos pos) {
        super(ContainersAbi.SBG_MEAT_RACK, pos);
    }

    MeatRackState(BlockPos pos, MemorySegment holder) {
        super(pos, holder);
    }

    public static boolean isMeatRackState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /** Whether {@code item} can hang on a rack: food only. */
    public static boolean accepts(Item item) {
        return item != null && GameLibrary.check(ContainersAbi.sbg_holder_accepts(GameContent.handle(), ContainersAbi.SBG_MEAT_RACK, item.getId())) != 0;
    }

    /**
     * Hangs as much of {@code food} as there is room for; {@code food} keeps the rest.
     *
     * @return how many were hung
     */
    public int hang(ItemStack food) {
        if (food == null || food.isEmpty()) return 0;
        int before = food.getCount();
        fill(food);
        return before - food.getCount();
    }

    /** How many of {@code food} {@link #hang} would take now. */
    @Override
    public int roomFor(ItemStack food) {
        return food == null || food.isEmpty() ? 0 : super.roomFor(food);
    }

    /** Takes the whole stack off the last hook that has any, or null when the rack is bare. */
    public ItemStack takeLast() {
        int hook = lastFilledHook();
        if (hook < 0) return null;
        ItemStack taken = getSlots().get(hook);
        getSlots().set(hook, null);
        return taken;
    }

    /** Puts {@code stack} back on hook {@code hook}: what a taker had no room for. */
    public void restore(int hook, ItemStack stack) {
        getSlots().set(hook, stack);
    }

    /** The hook {@link #takeLast} would take from, or -1 when the rack is bare. */
    public int lastFilledHook() {
        return lastFilled();
    }
}
