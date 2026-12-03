package com.stonebreak.mobs.goblin.food;

import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StackFoodStoreTest {

    @Test
    void onlyMeatCountsAsFood() {
        StackFoodStore store = new StackFoodStore(4);
        store.add(new ItemStack(ItemType.RAW_BEEF, 2));
        store.add(new ItemStack(ItemType.BANANA, 5));
        assertEquals(6, store.food());
    }

    @Test
    void stacksFillBeforeNewSlotsAndTheRestComesBack() {
        StackFoodStore store = new StackFoodStore(1);
        assertNull(store.add(new ItemStack(ItemType.RAW_MUTTON, 60)));
        ItemStack left = store.add(new ItemStack(ItemType.RAW_MUTTON, 10));
        assertEquals(64, store.slots()[0].getCount());
        assertEquals(6, left.getCount());
        assertFalse(store.hasRoomFor(new ItemStack(ItemType.RAW_MUTTON, 1)));
        assertFalse(store.hasFreeSlot());
    }

    @Test
    void eatingTakesOneItemAndEmptiesItsSlot() {
        StackFoodStore store = new StackFoodStore(2);
        store.add(new ItemStack(ItemType.COOKED_CHICKEN, 1));
        assertEquals(1, store.eatOne());
        assertEquals(0, store.eatOne(), "nothing left");
        assertTrue(store.isEmpty());
    }

    @Test
    void aUnionEatsFromWhicheverPocketHasMeat() {
        StackFoodStore a = new StackFoodStore(1);
        StackFoodStore b = new StackFoodStore(1);
        b.add(new ItemStack(ItemType.COOKED_BEEF, 1));
        FoodStore both = FoodStore.union(List.of(a, b));
        assertEquals(3, both.food());
        assertEquals(3, both.eatOne());
        assertEquals(0, both.food());
    }

    @Test
    void aChestBackedStoreNeverLeavesNullSlots() {
        // A chest's slots are read by the container code as never-null (slot.get().isEmpty()).
        ItemStack[] chest = {
                com.stonebreak.items.ItemStackStateCodec.empty(),
                com.stonebreak.items.ItemStackStateCodec.empty()};
        StackFoodStore store = new StackFoodStore(chest);
        store.add(new ItemStack(ItemType.COOKED_BEEF, 1));
        store.add(new ItemStack(ItemType.BANANA, 1));
        assertEquals(3, store.eatOne());
        assertTrue(chest[0] != null && chest[0].isEmpty(), "eaten slot is an empty stack, not null");
        assertEquals(1, store.takeAll().length);
        for (ItemStack s : chest) {
            assertTrue(s != null && s.isEmpty(), "taken slot is an empty stack, not null");
        }
    }

    @Test
    void rawMeatIsFoodButNotEaten() {
        StackFoodStore store = new StackFoodStore(3);
        store.add(new ItemStack(ItemType.RAW_BEEF, 1));
        store.add(new ItemStack(ItemType.COOKED_CHICKEN, 1));
        assertEquals(4, store.food(), "raw beef counts: it is three meals once cooked");
        assertEquals(1, store.edible());
        assertEquals(1, store.eatOne(), "the cooked chicken");
        assertEquals(0, store.eatOne(), "the raw beef waits for the fire");
        assertEquals(3, store.food());
    }

    @Test
    void theCookTakesOnlyRawMeat() {
        StackFoodStore store = new StackFoodStore(3);
        store.add(new ItemStack(ItemType.RAW_MUTTON, 3));
        store.add(new ItemStack(ItemType.COOKED_BEEF, 2));
        assertEquals(3, store.rawCount());
        List<ItemStack> taken = store.takeRaw(2);
        assertEquals(1, taken.size());
        assertEquals(ItemType.RAW_MUTTON, taken.get(0).getItem());
        assertEquals(2, taken.get(0).getCount());
        assertEquals(1, store.rawCount());
        assertEquals(2 + 6, store.food(), "one mutton and the beef are left");
    }

    @Test
    void cookingAllRawTurnsEachCutIntoItsCookedForm() {
        StackFoodStore store = new StackFoodStore(2);
        store.add(new ItemStack(ItemType.RAW_GOOSE, 2));
        store.add(new ItemStack(ItemType.RAW_BEEF, 1));
        assertEquals(3, store.cookAllRaw());
        assertEquals(0, store.rawCount());
        assertEquals(5, store.edible(), "two goose legs and a beef, all cooked");
        assertEquals(ItemType.COOKED_GOOSE, store.slots()[0].getItem());
    }
}
