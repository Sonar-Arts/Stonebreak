package com.stonebreak.blocks.campfire;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.ContainersAbi.sbg_fire_spot;
import com.stonebreak.blocks.container.BlockHolder;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.util.BlockPos;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * One campfire: what is cooking on its {@link #SLOTS} spots. Whatever a furnace can smelt cooks here too, {@link #COOK_SECONDS} each and without fuel, and
 * comes off as a drop.
 *
 * <p>State: {@code campfire:state=Lit[;cook=<id>@<seconds>,...]}, by spot, and an empty one before others is {@code 0@0}: clients draw each on its own
 * stone ({@code CampfireFoodRenderer}).
 */
public final class CampfireState extends BlockHolder {

    public static final String PREFIX = "campfire:";
    public static final String LIT = "Lit";
    /** Spots on the fire. */
    public static final int SLOTS = ContainersAbi.SBG_FIRE_SPOTS;
    public static final float COOK_SECONDS = ContainersAbi.SBG_COOK_SECONDS;

    /** {@code sbg_fire_spot}s, read at any time. */
    private final MemorySegment spots;

    /** One by itself with nothing on it. */
    public CampfireState(BlockPos pos) {
        super(ContainersAbi.SBG_CAMPFIRE, pos);
        spots = spots();
    }

    CampfireState(BlockPos pos, MemorySegment holder) {
        super(pos, holder);
        spots = spots();
    }

    private MemorySegment spots() {
        return ContainersAbi.sbg_holder_fire(holder()).reinterpret(sbg_fire_spot.BYTES * SLOTS);
    }

    /** One by itself with what a state says; a missing or damaged one is an empty fire. */
    public static CampfireState parse(BlockPos pos, String raw) {
        CampfireState s = new CampfireState(pos);
        s.loadStateString(raw);
        return s;
    }

    /** Whether {@code item} cooks into something. */
    public static boolean isCookable(SmeltingManager smelting, Item item) {
        return smelting != null && item != null && smelting.getRecipe(new ItemStack(item, 1)) != null;
    }

    public boolean hasFreeSpot() {
        for (int i = 0; i < SLOTS; i++) {
            if (itemAt(i) == 0) return true;
        }
        return false;
    }

    /** The item id cooking on spot {@code slot}, 0 when the spot is empty. */
    public int itemAt(int slot) {
        return sbg_fire_spot.get_item(spots, sbg_fire_spot.BYTES * slot);
    }

    /** Seconds spot {@code slot} has cooked, out of {@link #COOK_SECONDS}. */
    public float progressAt(int slot) {
        return sbg_fire_spot.get_seconds(spots, sbg_fire_spot.BYTES * slot);
    }

    /** What is still on the fire. */
    public List<ItemStack> contents() {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < SLOTS; i++) {
            int id = itemAt(i);
            if (id != 0) out.add(new ItemStack(id, 1));
        }
        return out;
    }
}
