package com.stonebreak.frozen;



import com.stonebreak.blocks.BlockType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenInventorySorter {

    private FrozenInventorySorter() {}

    static final Comparator<FrozenItemStack> COMPARATOR =
        Comparator.comparing(FrozenItemStack::getCategory)
                  .thenComparing(FrozenItemStack::getName, String.CASE_INSENSITIVE_ORDER)
                  .thenComparing(s -> Objects.requireNonNullElse(s.getEffectiveState(), ""));

    /**
     * Sorts a region array in place: merges partial stacks of the same item
     * type + state into as few full stacks as possible (same grouping rule
     * as {@link FrozenItemStack#canStackWith}), sorts the result by category then
     * name, and pads the remainder with fresh AIR stacks.
     */
    public static void sortRegion(FrozenItemStack[] region) {
        List<FrozenItemStack> groupReps = new ArrayList<>();
        List<Integer> groupTotals = new ArrayList<>();

        for (FrozenItemStack stack : region) {
            if (stack == null || stack.isEmpty()) continue;

            int groupIndex = -1;
            for (int g = 0; g < groupReps.size(); g++) {
                FrozenItemStack rep = groupReps.get(g);
                if (rep.getItem().isSameType(stack.getItem())
                        && FrozenItemStack.statesMatch(rep.getItem(), rep.getState(), stack.getState())) {
                    groupIndex = g;
                    break;
                }
            }
            if (groupIndex == -1) {
                groupReps.add(stack);
                groupTotals.add(stack.getCount());
            } else {
                groupTotals.set(groupIndex, groupTotals.get(groupIndex) + stack.getCount());
            }
        }

        List<FrozenItemStack> merged = new ArrayList<>();
        for (int g = 0; g < groupReps.size(); g++) {
            FrozenItemStack rep = groupReps.get(g);
            int remaining = groupTotals.get(g);
            int maxStack = rep.getMaxStackSize();
            while (remaining > 0) {
                int stackCount = Math.min(remaining, maxStack);
                merged.add(new FrozenItemStack(rep.getItem(), stackCount, rep.getState()));
                remaining -= stackCount;
            }
        }

        merged.sort(COMPARATOR);

        int i = 0;
        for (; i < merged.size(); i++) {
            region[i] = merged.get(i);
        }
        for (; i < region.length; i++) {
            region[i] = new FrozenItemStack(BlockType.AIR.getId(), 0);
        }
    }
}
