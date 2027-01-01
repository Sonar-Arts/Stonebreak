package com.stonebreak.items;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.ChestState;
import com.stonebreak.frozen.FrozenBucketStacks;
import com.stonebreak.frozen.FrozenInventory;
import com.stonebreak.frozen.FrozenInventorySorter;
import com.stonebreak.frozen.FrozenItemStack;
import com.stonebreak.frozen.FrozenItemStackStateCodec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Stacks and inventories in libstonebreak against the Java before it (#479): the same random things done to both. */
class InventoryParityTest {

    private static final Item[] ITEMS = {BlockType.STONE, BlockType.DIRT, BlockType.OAK_DOOR, ItemType.WOODEN_BUCKET, ItemType.BOW, ItemType.STICK, ItemType.STONE_PICKAXE, ItemType.BLUEBERRY,
        ItemType.FISHING_ROD, ItemType.ARROW, ItemType.TINKERING_TOOLS, BlockType.AIR};
    private static final String[] STATES = {null, null, null, ItemType.BUCKET_STATE_EMPTY, ItemType.BUCKET_STATE_WATER, ItemType.FISHING_ROD_STATE_REELED_IN, "bow1", " ", "a:b", "x|y"};

    private static String text(FrozenItemStack s) {
        return s == null ? "null" : s.getItem() + " x" + s.getCount() + " " + s.getState() + " " + s.getEffectiveState() + s.isEmpty() + s.getMaxStackSize() + s.isTool() + s.isFood() + s.getCategory()
            + s.getName() + s.isPlaceable() + s.asBlockType() + s.asItemType();
    }

    private static String text(ItemStack s) {
        return s == null ? "null" : s.getItem() + " x" + s.getCount() + " " + s.getState() + " " + s.getEffectiveState() + s.isEmpty() + s.getMaxStackSize() + s.isTool() + s.isFood() + s.getCategory()
            + s.getName() + s.isPlaceable() + s.asBlockType() + s.asItemType();
    }

    private static String all(FrozenInventory v) {
        StringBuilder out = new StringBuilder().append(v.getSelectedHotbarSlotIndex()).append(' ').append(v.getSelectedBlockTypeId());
        for (int i = 0; i < 9; i++) out.append("\n").append(text(v.getHotbarSlot(i)));
        for (int i = 0; i < 27; i++) out.append("\n").append(text(v.getMainInventorySlot(i)));
        for (FrozenInventory.EquipmentSlot e : FrozenInventory.EquipmentSlot.values()) out.append("\n").append(text(v.getEquipment(e)));
        return out.toString();
    }

    private static String all(Inventory v) {
        StringBuilder out = new StringBuilder().append(v.getSelectedHotbarSlotIndex()).append(' ').append(v.getSelectedBlockTypeId());
        for (int i = 0; i < 9; i++) out.append("\n").append(text(v.getHotbarSlot(i)));
        for (int i = 0; i < 27; i++) out.append("\n").append(text(v.getMainInventorySlot(i)));
        for (Inventory.EquipmentSlot e : Inventory.EquipmentSlot.values()) out.append("\n").append(text(v.getEquipment(e)));
        return out.toString();
    }

    private record Pair(FrozenItemStack was, ItemStack is) {
    }

    private static Pair stack(Random r) {
        Item item = ITEMS[r.nextInt(ITEMS.length)];
        int count = r.nextInt(8) == 0 ? r.nextInt(300) : r.nextInt(Math.max(2, item.getMaxStackSize() + 1));
        String state = STATES[r.nextInt(STATES.length)];
        return switch (r.nextInt(6)) {
            case 0 -> new Pair(new FrozenItemStack(item.getId(), count), new ItemStack(item.getId(), count));
            case 1 -> new Pair(new FrozenItemStack(987654, count), new ItemStack(987654, count));
            default -> new Pair(new FrozenItemStack(item, count - 1, state), new ItemStack(item, count - 1, state));
        };
    }

    /** What somebody does who has a stack in hand; the two may be views of slots or have left them long ago. */
    private static void change(Pair p, Random r) {
        int n = r.nextInt(20) - 3;
        switch (r.nextInt(6)) {
            case 0 -> { p.was.setCount(n); p.is.setCount(n); }
            case 1 -> { p.was.incrementCount(n); p.is.incrementCount(n); }
            case 2, 3 -> { p.was.decrementCount(Math.abs(n)); p.is.decrementCount(Math.abs(n)); }
            case 4 -> { p.was.clear(); p.is.clear(); }
            default -> {
                String s = STATES[r.nextInt(STATES.length)];
                p.was.setState(s);
                p.is.setState(s);
            }
        }
    }

    private static Pair slot(FrozenInventory a, Inventory b, Random r) {
        int i = r.nextInt(36);
        return i < 9 ? new Pair(a.getHotbarSlot(i), b.getHotbarSlot(i)) : new Pair(a.getMainInventorySlot(i - 9), b.getMainInventorySlot(i - 9));
    }

    private static void play(long seed, int rounds, int steps) {
        Random r = new Random(seed);
        for (int round = 0; round < rounds; round++) {
            FrozenInventory a = new FrozenInventory();
            Inventory b = new Inventory();
            List<Pair> kept = new ArrayList<>();
            StringBuilder log = new StringBuilder();
            for (int step = 0; step < steps; step++) {
                int what = r.nextInt(16);
                Pair p = stack(r);
                String did = what + " " + text(p.was);
                switch (what) {
                    case 0, 1, 2 -> assertEquals(a.addItemAndReturnCount(p.was), b.addItemAndReturnCount(p.is));
                    case 3 -> assertEquals(a.canAddItem(p.was), b.canAddItem(p.is));
                    case 4 -> assertEquals(a.addItem(p.was.getBlockTypeId(), p.was.getCount()), b.addItem(p.was.getBlockTypeId(), p.was.getCount()));
                    case 5, 6 -> assertEquals(a.removeItem(p.was.getBlockTypeId(), p.was.getCount()), b.removeItem(p.was.getBlockTypeId(), p.was.getCount()));
                    case 7 -> {
                        int i = r.nextInt(12) - 1;
                        a.setHotbarSlot(i, p.was);
                        b.setHotbarSlot(i, p.is);
                        kept.add(p);
                    }
                    case 8 -> { // a click: two slots change places
                        int i = r.nextInt(9), k = r.nextInt(27);
                        FrozenItemStack x = a.getHotbarSlot(i), y = a.getMainInventorySlot(k);
                        ItemStack u = b.getHotbarSlot(i), v = b.getMainInventorySlot(k);
                        a.setHotbarSlot(i, y);
                        a.setMainInventorySlot(k, x);
                        b.setHotbarSlot(i, v);
                        b.setMainInventorySlot(k, u);
                        kept.add(new Pair(x, u));
                    }
                    case 9 -> {
                        int i = r.nextInt(12) - 1;
                        a.setSelectedHotbarSlotIndex(i);
                        b.setSelectedHotbarSlotIndex(i);
                    }
                    case 10 -> {
                        kept.add(slot(a, b, r));
                        kept.add(new Pair(a.getSelectedHotbarSlot(), b.getSelectedHotbarSlot()));
                    }
                    case 11, 12 -> change(kept.isEmpty() ? slot(a, b, r) : kept.get(r.nextInt(kept.size())), r);
                    case 13 -> {
                        boolean over = java.util.stream.IntStream.range(0, 36).anyMatch(i -> {
                            FrozenItemStack s = i < 9 ? a.getHotbarSlot(i) : a.getMainInventorySlot(i - 9);
                            return s.getCount() > s.getMaxStackSize();
                        });
                        if (over) continue; // the old one ran out of its array here, and lost what was in it
                        a.sortInventory();
                        b.sortInventory();
                    }
                    case 14 -> {
                        int e = r.nextInt(10);
                        a.setEquipment(FrozenInventory.EquipmentSlot.at(e), p.was);
                        b.setEquipment(Inventory.EquipmentSlot.at(e), p.is);
                        assertEquals(FrozenInventory.EquipmentSlot.at(e).accepts(p.was.getItem()), Inventory.EquipmentSlot.at(e).accepts(p.is.getItem()));
                    }
                    default -> {
                        String to = r.nextBoolean() ? ItemType.BUCKET_STATE_WATER : ItemType.BUCKET_STATE_EMPTY;
                        boolean fits = FrozenBucketStacks.canConvertHeld(a, a.getSelectedHotbarSlot(), to);
                        assertEquals(fits, BucketStacks.canConvertHeld(b, b.getSelectedHotbarSlot(), to));
                        if (fits && a.getSelectedHotbarSlot().getItem() == ItemType.WOODEN_BUCKET && !a.getSelectedHotbarSlot().isEmpty()) {
                            FrozenBucketStacks.convertHeld(a, a.getSelectedHotbarSlot(), to);
                            BucketStacks.convertHeld(b, b.getSelectedHotbarSlot(), to);
                        }
                    }
                }
                log.append(did).append('\n');
                assertEquals(all(a), all(b), () -> "after\n" + log);
                for (Item item : ITEMS) assertEquals(a.getItemCount(item), b.getItemCount(item));
                for (Pair k : kept) assertEquals(text(k.was), text(k.is), () -> "a stack somebody still has, after\n" + log);
                if (kept.size() > 12) kept.subList(0, 6).clear();
            }
        }
    }

    @Test
    void theSameThingsDoneToBoth() {
        play(479, 25, 120);
    }

    @Test
    @Tag("data") // thousands of rounds
    void theSameThingsDoneToBothForLong() {
        play(480, 1500, 200);
    }

    @Test
    void stacksAsTexts() {
        Random r = new Random(2);
        String[] pieces = {"B", "I", "", "X", "1", "1001", "1027", "0", "-4", "+3", " 5 ", "64", "a", "sb_wooden_bucket_water", "Reeled in", " ", "a  b", "99999999999"};
        for (int i = 0; i < 6000; i++) {
            Pair p = stack(r);
            String token = FrozenItemStackStateCodec.encode(p.was);
            assertEquals(token, ItemStackStateCodec.encode(p.is), text(p.was));
            assertEquals(text(FrozenItemStackStateCodec.decode(token)), text(ItemStackStateCodec.decode(token)), token);
            StringBuilder any = new StringBuilder();
            for (int k = r.nextInt(6); k > 0; k--) any.append(pieces[r.nextInt(pieces.length)]).append(k > 1 || r.nextInt(5) == 0 ? ":" : "");
            assertEquals(text(FrozenItemStackStateCodec.decode(any.toString())), text(ItemStackStateCodec.decode(any.toString())), any.toString());
            assertEquals(text(FrozenItemStackStateCodec.clamp(p.was)), text(ItemStackStateCodec.clamp(p.is)));
            Pair q = stack(r);
            assertEquals(p.was.canStackWith(q.was), p.is.canStackWith(q.is), text(p.was) + " and " + text(q.was));
            assertEquals(p.was.equals(q.was), p.is.equals(q.is));
            assertEquals(text(p.was.copy()), text(p.is.copy()));
        }
        assertEquals(text(FrozenItemStackStateCodec.decode(null)), text(ItemStackStateCodec.decode(null)));
    }

    /** An empty slot of a chest forgets what was in it last. */
    private static String inSlot(FrozenItemStack s) {
        return s == null || s.isEmpty() ? text(FrozenItemStackStateCodec.empty()) : text(s);
    }

    @Test
    void chestsAreFilledAlike() {
        Random r = new Random(5);
        for (int round = 0; round < 300; round++) {
            FrozenItemStack[] a = new FrozenItemStack[ChestState.SLOT_COUNT];
            ChestState chest = new ChestState(new com.stonebreak.util.BlockPos(round, 1, -round));
            int free = r.nextInt(4); // now and then it is full
            for (int i = 0; i < a.length; i++) {
                Pair p = stack(r);
                if (p.was.getCount() > p.was.getMaxStackSize() || r.nextInt(4) < free) continue;
                a[i] = p.was;
                chest.getSlots().set(i, p.is);
            }
            Pair held = a[0] == null || a[0].isEmpty() ? null : new Pair(a[0], chest.getSlots().get(0));
            for (int k = 0; k < 6; k++) {
                Pair p = stack(r);
                assertEquals(fill(a, p.was), chest.fill(p.is));
                assertEquals(text(p.was), text(p.is));
                for (int i = 0; i < a.length; i++) assertEquals(inSlot(a[i]), text(chest.getSlots().get(i)));
                if (held != null) assertEquals(text(held.was), text(held.is), "the stack that was in the first slot");
            }
        }
    }

    /** Was {@code SlotGridState.fill}. */
    private static boolean fill(FrozenItemStack[] grid, FrozenItemStack s) {
        int before = s.getCount();
        for (FrozenItemStack cell : grid) {
            if (s.isEmpty()) break;
            if (cell != null && !cell.isEmpty() && cell.getItem().isSameType(s.getItem()) && FrozenItemStack.statesMatch(cell.getItem(), cell.getState(), s.getState())
                    && cell.getCount() < cell.getMaxStackSize()) {
                int move = Math.min(cell.getMaxStackSize() - cell.getCount(), s.getCount());
                cell.incrementCount(move);
                s.decrementCount(move);
            }
        }
        for (int i = 0; i < grid.length && !s.isEmpty(); i++) {
            if (grid[i] == null || grid[i].isEmpty()) {
                int move = Math.min(s.getMaxStackSize(), s.getCount());
                grid[i] = new FrozenItemStack(s.getItem(), move, s.getState());
                s.decrementCount(move);
            }
        }
        return s.getCount() < before;
    }

    @Test
    void gridsAreSortedAlike() {
        Random r = new Random(3);
        for (int round = 0; round < 1500; round++) {
            int size = 1 + r.nextInt(12);
            FrozenItemStack[] a = new FrozenItemStack[size];
            ItemStack[] b = new ItemStack[size];
            for (int i = 0; i < size; i++) {
                Pair p = stack(r);
                if (p.was.getCount() > p.was.getMaxStackSize() || r.nextInt(4) == 0) continue;
                a[i] = p.was;
                b[i] = p.is;
            }
            FrozenInventorySorter.sortRegion(a);
            InventorySorter.sortRegion(b);
            for (int i = 0; i < size; i++) assertEquals(text(a[i]), text(b[i]));
        }
    }
}
