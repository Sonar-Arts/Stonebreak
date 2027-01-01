package com.stonebreak.blocks.furnace;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.ContainersAbi.sbg_furnace;
import com.stonebreak.blocks.container.BlockHolder;
import com.stonebreak.items.ItemStack;
import com.stonebreak.util.BlockPos;

import java.lang.foreign.MemorySegment;

/**
 * One furnace: what smelts, its fuel, what came of it, and how far it is. It smelts in libstonebreak with its world's ticks, whether or not anybody
 * looks. State: {@code furnace:state=Lit;ing=B:23:1;fuel=B:45:5;out=I:46:2;burn=120;burnTotal=200;cook=45}.
 */
public final class FurnaceState extends BlockHolder {

    public static final String STATE_PREFIX = "furnace:";

    private static final int INGREDIENT = 0, FUEL = 1, OUTPUT = 2;

    /** {@code sbg_furnace}, read at any time. */
    private final MemorySegment shown;

    /** One by itself, empty. */
    public FurnaceState(BlockPos pos) {
        super(ContainersAbi.SBG_FURNACE, pos);
        shown = shown();
    }

    FurnaceState(BlockPos pos, MemorySegment holder) {
        super(pos, holder);
        shown = shown();
    }

    private MemorySegment shown() {
        return ContainersAbi.sbg_holder_furnace(holder()).reinterpret(sbg_furnace.BYTES);
    }

    /** One by itself with what a state says. */
    public static FurnaceState fromStateString(BlockPos pos, String raw) {
        FurnaceState s = new FurnaceState(pos);
        s.loadStateString(raw);
        return s;
    }

    public ItemStack getIngredient() { return slots().get(INGREDIENT); }
    public ItemStack getFuel()       { return slots().get(FUEL); }
    public ItemStack getOutput()     { return slots().get(OUTPUT); }

    public void setIngredient(ItemStack s) { slots().set(INGREDIENT, s); }
    public void setFuel(ItemStack s)       { slots().set(FUEL, s); }
    public void setOutput(ItemStack s)     { slots().set(OUTPUT, s); }

    public int getCookProgress() { return sbg_furnace.get_cooked(shown); }
    public boolean isCooking()   { return sbg_furnace.get_cooking(shown) != 0; }
    public boolean isLit()       { return sbg_furnace.get_burning(shown) > 0; }

    /** How much of the one that smelts is done. */
    public float getCookProgressRatio() { return sbg_furnace.get_progress(shown); }

    /** How much of the fuel that burns is left. */
    public float getFuelRatio() { return sbg_furnace.get_fuel(shown); }

    /**
     * Runs {@code listener} whenever a tick or the server changed the progress or the slots, on that thread: an open screen follows it. There is one;
     * null: none any more.
     */
    public void setChangeListener(Runnable listener) {
        watch(listener);
    }
}
