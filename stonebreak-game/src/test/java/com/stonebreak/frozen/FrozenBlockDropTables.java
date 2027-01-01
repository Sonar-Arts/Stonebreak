package com.stonebreak.frozen;


import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenBlockDropTables {

    private static final Logger logger = LoggerFactory.getLogger(FrozenBlockDropTables.class);

    /** One rolled drop line: what and how many (always {@code count > 0}). */
    public record RolledDrop(Item item, int count) {}

    /** Per-block cache; {@code Optional.empty()} = block has no table. */
    private static final Map<BlockType, Optional<SboGameplay.DropData>> CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, FrozenBlockDropTables::invalidate);
    }

    private FrozenBlockDropTables() {}

    /** The block's authored drop table, or {@code null} when its SBO has none. */
    public static SboGameplay.DropData tableFor(BlockType block) {
        if (block == null) return null;
        return CACHE.computeIfAbsent(block, FrozenBlockDropTables::lookup).orElse(null);
    }

    /** True when the block's SBO carries a drop table (even an empty one). */
    public static boolean hasTable(BlockType block) {
        return tableFor(block) != null;
    }

    /**
     * Rolls the block's table for the given tool. Returns {@code null} when the
     * block has no table (caller falls back to its built-in rule); otherwise a
     * possibly-empty list of drops.
     */
    public static List<RolledDrop> roll(BlockType block, ItemType tool, Random random) {
        SboGameplay.DropData table = tableFor(block);
        if (table == null) return null;
        return roll(table, ItemType.objectIdFor(tool), random);
    }

    /**
     * Pure roll of a table: applies the tool override selection, each line's
     * chance and count range, and resolves objectIds to game items.
     */
    public static List<RolledDrop> roll(SboGameplay.DropData table, String toolObjectId, Random random) {
        List<SboGameplay.DropEntry> lines = table.dropsFor(toolObjectId);
        List<RolledDrop> out = new ArrayList<>(lines.size());
        for (SboGameplay.DropEntry line : lines) {
            if (line.chance() < 1f && random.nextFloat() >= line.chance()) continue;
            int span = line.maxCount() - line.minCount() + 1;
            int count = line.minCount() + (span > 1 ? random.nextInt(span) : 0);
            if (count <= 0) continue;
            Item item = resolveItem(line.objectId());
            if (item == null) {
                logger.warn("Drop line references unknown objectId '{}' — skipped", line.objectId());
                continue;
            }
            out.add(new RolledDrop(item, count));
        }
        return out;
    }

    /** Resolves a drop-line objectId to a block or item; {@code null} when unknown. */
    public static Item resolveItem(String objectId) {
        BlockType bt = BlockType.getByObjectId(objectId);
        if (bt != null) return bt;
        return ItemType.getByObjectId(objectId);
    }

    /** Drops the cache (e.g. after the block registry is reloaded). */
    public static void invalidate() {
        CACHE.clear();
    }

    private static Optional<SboGameplay.DropData> lookup(BlockType block) {
        try {
            return BlockRegistry.getInstance().getById(block.getId())
                    .map(e -> e.sboData() != null
                            ? SboGameplay.of(e.sboData()).drops() : null);
        } catch (RuntimeException ex) {
            logger.warn("Failed to read drop table for {}: {}", block, ex.getMessage());
            return Optional.empty();
        }
    }
}
