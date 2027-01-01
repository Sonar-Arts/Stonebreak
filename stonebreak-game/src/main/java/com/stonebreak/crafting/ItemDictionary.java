package com.stonebreak.crafting;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Item dictionaries ("ore dictionary"): named groups of interchangeable objects, such as
 * {@code stonebreak:wooden_planks}. Membership is declared on each member SBO
 * ({@code "dictionaries": [...]}), so a new plank joins every plank recipe by declaring the tag;
 * recipes, smelting inputs and fuel tables refer to a dictionary as {@code "#id"}.
 *
 * <p>Immutable once built. Member order follows registry order, so it is deterministic.
 */
public final class ItemDictionary {

    private final Map<String, List<Item>> members;

    private ItemDictionary(Map<String, List<Item>> members) {
        this.members = members;
    }

    /** The dictionaries that the block and item SBOs declare, as libstonebreak reads them. */
    public static ItemDictionary fromRegistries() {
        Builder b = new Builder();
        try (Arena arena = Arena.ofConfined()) {
            GameLibrary.check(ContainersAbi.sbg_dictionaries(GameContent.handle(), ContainersAbi.sbg_member_fn.pointer(
                    (user, dictionary, item) -> b.add(NativeApi.text(dictionary), itemOf(item)), arena), MemorySegment.NULL));
        }
        return b.build();
    }

    private static Item itemOf(int id) {
        BlockType block = BlockType.getById(id);
        return block != null ? block : ItemType.getById(id);
    }

    /** The members of {@code dictionaryId} (no {@code #}); empty when unknown. */
    public List<Item> members(String dictionaryId) {
        return members.getOrDefault(dictionaryId, List.of());
    }

    /** {@code stonebreak:wooden_planks} → {@code "Wooden Planks"}. */
    public static String displayName(String dictionaryId) {
        return SboGameplay.dictionaryDisplayName(dictionaryId);
    }

    /** Builds a dictionary by hand (tests, tools). */
    public static final class Builder {
        private final Map<String, List<Item>> members = new LinkedHashMap<>();

        public Builder add(String dictionaryId, Item item) {
            if (dictionaryId == null || dictionaryId.isBlank() || item == null) return this;
            List<Item> list = members.computeIfAbsent(dictionaryId.strip(), k -> new ArrayList<>());
            if (!list.contains(item)) list.add(item);
            return this;
        }

        public ItemDictionary build() {
            Map<String, List<Item>> copy = new LinkedHashMap<>();
            members.forEach((k, v) -> copy.put(k, List.copyOf(v)));
            return new ItemDictionary(Collections.unmodifiableMap(copy));
        }
    }
}
