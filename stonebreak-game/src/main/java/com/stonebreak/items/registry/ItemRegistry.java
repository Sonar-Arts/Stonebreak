package com.stonebreak.items.registry;

import com.stonebreak.assets.GameContent;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.gameplay.SboGameplay;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The items' SBOs by object id and by number, as libstonebreak has them ({@link GameContent}): every sprite file in {@code sbo/items/} with
 * gameProperties. {@link com.stonebreak.blocks.registry.BlockRegistry} is the same for blocks. Items have numbers from 1000 on, so that none is
 * a block's.
 */
public final class ItemRegistry {

    private static final ItemRegistry INSTANCE = new ItemRegistry();

    private record Entries(Map<String, ItemEntry> byObjectId, Map<Integer, ItemEntry> byNumericId) {
    }

    private volatile Entries entries;

    private ItemRegistry() {
    }

    public static ItemRegistry getInstance() {
        return INSTANCE;
    }

    private Entries entries() {
        Entries e = entries;
        if (e == null) {
            reload();
            e = entries;
        }
        return e;
    }

    /** Reads the files as they count now ({@link GameContent#take}). */
    public synchronized void reload() {
        Map<String, ItemEntry> byObjectId = new LinkedHashMap<>();
        Map<Integer, ItemEntry> byNumericId = new LinkedHashMap<>();
        for (SBOParseResult sbo : GameContent.get().items()) {
            ItemEntry entry = new ItemEntry(sbo.getObjectId(), sbo.getObjectName(), SboGameplay.of(sbo).gameProperties(), sbo);
            byObjectId.put(entry.objectId(), entry);
            if (entry.numericId() >= 0) byNumericId.put(entry.numericId(), entry);
        }
        entries = new Entries(byObjectId, byNumericId);
    }

    public Optional<ItemEntry> get(String objectId) {
        return Optional.ofNullable(entries().byObjectId.get(objectId));
    }

    public Optional<ItemEntry> getById(int numericId) {
        return Optional.ofNullable(entries().byNumericId.get(numericId));
    }

    /** All of them, in the order of their file names. */
    public Collection<ItemEntry> all() {
        return Collections.unmodifiableCollection(entries().byObjectId.values());
    }

    public int size() {
        return entries().byObjectId.size();
    }

    /**
     * Immutable record of one registered item.
     */
    public record ItemEntry(
            String objectId,
            String displayName,
            SboGameplay.GameProperties properties,
            SBOParseResult sboData
    ) {
        public int numericId() { return properties.numericId(); }

        /** Raw OMT bytes for the item's default texture. */
        public byte[] omtBytes() { return sboData.embeddedOmtBytes(); }

        /** True when this item declares one or more named states (1.3+). */
        public boolean hasStates() { return sboData.hasStates(); }

        /** Default state name (1.3+); null when {@link #hasStates()} is false. */
        public String defaultState() { return sboData.defaultStateName(); }

        /** All declared state names in author-defined order; empty when no states. */
        public java.util.Set<String> stateNames() {
            java.util.Set<String> names = new java.util.LinkedHashSet<>();
            sboData.states().forEach(s -> names.add(s.name()));
            return java.util.Collections.unmodifiableSet(names);
        }

        /**
         * OMT bytes for a specific state, or the default OMT when {@code state}
         * is null/blank/unknown. Falls back to the legacy texture for items
         * without states.
         */
        public byte[] omtBytesFor(String state) {
            if (!hasStates() || state == null || state.isBlank()) return omtBytes();
            byte[] specific = sboData.stateOmtBytes(state);
            return specific != null ? specific : omtBytes();
        }

        /** True when the item's sprite (or any state's) carries a generated 3D mesh (SBO 1.13+). */
        public boolean hasMesh() { return sboData.hasMesh(); }

        /**
         * The generated mesh OMO drawn for {@code state}, or null when that picture has none (then it
         * is not drawn). Follows {@link #omtBytesFor}: a null/blank/unknown state, or an
         * item without states, gets the default mesh; a declared state gets only its own - never the
         * default mesh, which is a different picture.
         */
        public byte[] meshBytesFor(String state) { return sboData.meshBytesFor(state); }
    }
}
