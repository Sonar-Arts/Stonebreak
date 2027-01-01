package com.stonebreak.items;

import com.stonebreak.abi.BlocksAbi.sbg_rolled;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.rpg.backgrounds.BackgroundRegistry;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * The shared new-character starting inventory. Used by both sides so the client's
 * starting items and the server's authoritative {@code ServerInventory} seed agree:
 * {@link Inventory#initializeStartingItems()} applies it client-side, the server
 * applies it when a player joins with no saved data.
 */
public final class StartingItems {

    /** One entry per starting stack: block/item id + count. */
    public record Entry(int itemId, int count) {}

    public static final Entry[] ENTRIES = entries();

    private static Entry[] entries() {
        try (Scratch s = Scratch.open()) {
            int most = ItemsAbi.SBG_SLOTS;
            MemorySegment out = s.bytes(sbg_rolled.BYTES * most);
            Entry[] entries = new Entry[GameLibrary.check(ItemsAbi.sbg_starting_items(GameContent.handle(), out, most))];
            for (int i = 0; i < entries.length; i++) {
                entries[i] = new Entry(sbg_rolled.get_item(out, sbg_rolled.BYTES * i), sbg_rolled.get_count(out, sbg_rolled.BYTES * i));
            }
            return entries;
        }
    }

    private StartingItems() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * The extra stacks a background grants at character creation (issue #334). Shared by the
     * client's first spawn and the server's fresh-player replica seed, so the authoritative
     * inventory includes them and the next sync no longer wipes them. Unknown item names are
     * skipped (logged); an unknown/null background grants nothing.
     */
    public static List<Entry> backgroundEntries(String backgroundId) {
        List<Entry> out = new ArrayList<>();
        BackgroundRegistry.findById(backgroundId).ifPresent(bg -> {
            for (String itemName : bg.extraItemNames()) {
                try {
                    out.add(new Entry(ItemType.valueOf(itemName).getId(), 1));
                } catch (IllegalArgumentException e) {
                    System.err.println("[SPAWN] Unknown background item: " + itemName);
                }
            }
        });
        return out;
    }

    /** Adds every starting stack to {@code inventory}. */
    public static void applyTo(Inventory inventory) {
        for (Entry e : ENTRIES) {
            inventory.addItem(e.itemId(), e.count());
        }
    }
}
