package com.stonebreak.blocks.registry;

import com.stonebreak.assets.GameContent;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.gameplay.SboGameplay;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The blocks' SBOs by object id and by number, as libstonebreak has them ({@link GameContent}): every file in {@code sbo/blocks/} with
 * gameProperties. {@code BlockType} has what the game asks of a block all the time; what is behind it - models, pictures, sounds, the rest of
 * the game's data - is here.
 *
 * <p>A hot reload replaces the contents at once; reads are safe at any time.
 */
public final class BlockRegistry {

    private static final BlockRegistry INSTANCE = new BlockRegistry();

    private record Entries(Map<String, BlockEntry> byObjectId, Map<Integer, BlockEntry> byNumericId) {
    }

    private volatile Entries entries;

    private BlockRegistry() {
    }

    public static BlockRegistry getInstance() {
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
        Map<String, BlockEntry> byObjectId = new LinkedHashMap<>();
        Map<Integer, BlockEntry> byNumericId = new LinkedHashMap<>();
        for (SBOParseResult sbo : GameContent.get().blocks()) {
            BlockEntry entry = new BlockEntry(sbo.getObjectId(), sbo.getObjectName(), SboGameplay.of(sbo).gameProperties(), sbo);
            byObjectId.put(entry.objectId(), entry);
            if (entry.numericId() >= 0) byNumericId.put(entry.numericId(), entry);
        }
        entries = new Entries(byObjectId, byNumericId);
    }

    /** The block with a namespaced object id, e.g. {@code "stonebreak:dirt"}. */
    public Optional<BlockEntry> get(String objectId) {
        return Optional.ofNullable(entries().byObjectId.get(objectId));
    }

    /** The block with a number, which saves and packets have. */
    public Optional<BlockEntry> getById(int numericId) {
        return Optional.ofNullable(entries().byNumericId.get(numericId));
    }

    /** All of them, in the order of their file names. */
    public Collection<BlockEntry> all() {
        return Collections.unmodifiableCollection(entries().byObjectId.values());
    }

    public int size() {
        return entries().byObjectId.size();
    }

    /**
     * @param objectId    namespaced id, e.g. "stonebreak:dirt"
     * @param displayName its name for people
     * @param properties  the game's properties of it
     * @param sboData     the whole file
     */
    public record BlockEntry(String objectId, String displayName, SboGameplay.GameProperties properties, SBOParseResult sboData) {
        public int numericId() { return properties.numericId(); }
    }
}
