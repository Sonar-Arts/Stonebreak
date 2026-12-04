package com.stonebreak.mobs.goblin.camp;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.goblin.Goblin;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A goblin camp as it is saved: an immutable snapshot, made at a save point or when the camp
 * freezes, and turned back into a live camp when it thaws. {@link CampSectionCodec} writes it into
 * the fire's cube.
 *
 * <p>The hunt and hunger bookkeeping is not kept (a thawed camp starts with a clean stomach), nor
 * are packs and their roles: goblins coming back join packs with room, and each pack makes its
 * hardiest goblin leader again. The chest keeps its own slots; {@code pouch} is what the camp
 * holds outside it.
 *
 * @param chest      the camp's chest, or null when it has none
 * @param repairWait seconds it still waits to rebuild after a breakage
 * @param stamp      world tick its state stands at ({@link GoblinCamp#stampAt}), or -1 with no clock
 */
public record CampRecord(BlockPos fire, BlockPos chest, float repairWait, long stamp,
                         List<GoblinRecord> goblins, List<Stack> pouch) {

    /** One stack held outside the chest. */
    public record Stack(int item, int count) {
    }

    public CampRecord {
        Objects.requireNonNull(fire, "fire");
        repairWait = Math.max(0.0f, repairWait);
        stamp = Math.max(-1L, stamp);
        goblins = List.copyOf(goblins);
        pouch = List.copyOf(pouch);
    }

    /** {@code camp} as it stands at world tick {@code nowTicks} (negative: no clock). */
    public static CampRecord of(GoblinCamp camp, long nowTicks) {
        List<GoblinRecord> goblins = new ArrayList<>(camp.population());
        for (Goblin g : camp.members()) {
            goblins.add(GoblinRecord.of(g));
        }
        goblins.addAll(camp.waiting());
        List<Stack> pouch = new ArrayList<>();
        for (ItemStack s : camp.pouch().slots()) {
            if (s != null && !s.isEmpty()) {
                pouch.add(new Stack(s.getItem().getId(), s.getCount()));
            }
        }
        return new CampRecord(camp.fire(), camp.chest(), camp.repairWait(), camp.stampAt(nowTicks), goblins, pouch);
    }

    /** The camp this record saved, every goblin waiting to be brought back, owing the time since its stamp. */
    public GoblinCamp toCamp() {
        GoblinCamp camp = new GoblinCamp(fire);
        for (GoblinRecord g : goblins) {
            camp.addWaiting(g);
        }
        if (chest != null) {
            camp.setChest(chest);
        }
        if (repairWait > 0.0f) {
            camp.setRepairWait(repairWait);
        }
        camp.setOfflineSince(stamp);
        for (Stack s : pouch) {
            try {
                ItemStack stack = new ItemStack(s.item(), s.count());
                if (!stack.isEmpty()) {
                    camp.pouch().add(stack);
                }
            } catch (RuntimeException ignored) {
                // an item that no longer exists: that stack is lost, not the camp
            }
        }
        return camp;
    }
}
