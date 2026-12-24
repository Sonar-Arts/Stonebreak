package com.stonebreak.items;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.registry.ItemRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Defines how the held tool speeds up breaking blocks of a matching material.
 *
 * <p>Data-driven (SBO 1.9, authored in Open Mason's SBO editor): a tool's item
 * SBO carries a {@code tool} section ({@link SboGameplay.ToolData}: tool class,
 * tier, speed multiplier and the block materials it is effective on), and a
 * block's {@code gameProperties} carry its {@code material} and an optional
 * {@code requiredTier}. A tool speeds a block up when the block's material is
 * in the tool's list and the tool's tier is at least the block's required
 * tier; the block's hardness is then multiplied by the tool's speed multiplier
 * (lower = faster), floored at {@link #MIN_EFFECTIVE_HARDNESS}.
 * There is no table in code — a new tool or block only needs its SBO data.
 *
 * <p>The per-frame breaking logic lives in {@code BlockBreaker}; this class
 * stays pure (no GL/world dependencies — lookups go through the headless
 * {@link ItemRegistry} / {@link BlockRegistry}) so it is unit-testable, and
 * {@code hardnessMultiplier(tool, block)} is deterministic.
 */
public final class ToolMiningRules {

    private static final Logger logger = LoggerFactory.getLogger(ToolMiningRules.class);

    /** Per-tool cache; {@code Optional.empty()} = item is not a mining tool. */
    private static final Map<ItemType, Optional<SboGameplay.ToolData>> TOOL_CACHE = new ConcurrentHashMap<>();

    /** Per-block cache; {@code Optional.empty()} = block has no gameProperties. */
    private static final Map<BlockType, Optional<SboGameplay.GameProperties>> BLOCK_CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, ToolMiningRules::invalidate);
    }

    /** Display names for tiers 0..n; a tier past the end is shown numerically. */
    public static final List<String> TIER_NAMES = List.of("wood", "stone", "iron", "diamond");

    /** Hardness floor once a tool applies, so a tool never makes a break instantaneous. */
    public static final float MIN_EFFECTIVE_HARDNESS = 0.1f;

    private ToolMiningRules() {
    }

    // ── the rule (pure; #383 moved it here from the engine's SBO format) ─────

    /** True when {@code tool} speeds up a block of {@code material} needing {@code requiredTier}. */
    public static boolean isEffectiveOn(SboGameplay.ToolData tool, String material, int requiredTier) {
        String m = SboGameplay.normalizeMaterial(material);
        return tool != null && m != null && tool.tier() >= requiredTier && tool.materials().contains(m);
    }

    /**
     * Hardness multiplier for a block of {@code material} needing {@code requiredTier}:
     * {@code tool.speedMultiplier()} when effective, else 1.
     */
    public static float hardnessMultiplier(SboGameplay.ToolData tool, String material, int requiredTier) {
        return isEffectiveOn(tool, material, requiredTier) ? tool.speedMultiplier() : 1.0f;
    }

    /**
     * Effective break hardness of a block under {@code tool} (nullable = bare hands): the
     * multiplier applied with the {@link #MIN_EFFECTIVE_HARDNESS} floor. A multiplier {@code >= 1}
     * leaves the hardness untouched.
     */
    public static float effectiveHardness(SboGameplay.ToolData tool, String material, int requiredTier,
                                          float hardness) {
        float multiplier = tool == null ? 1.0f : hardnessMultiplier(tool, material, requiredTier);
        if (multiplier >= 1.0f) {
            return hardness;
        }
        return Math.max(MIN_EFFECTIVE_HARDNESS, hardness * multiplier);
    }

    /** Display name for a tier ("stone"), or its number when unnamed. */
    public static String tierName(int tier) {
        return tier >= 0 && tier < TIER_NAMES.size() ? TIER_NAMES.get(tier) : String.valueOf(tier);
    }

    /**
     * Parses a tier written as a number or a name from {@link #TIER_NAMES} (case-insensitive;
     * "wooden" is accepted for "wood"). Returns -1 when the text is neither.
     */
    public static int parseTier(String text) {
        if (text == null) return -1;
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.equals("wooden")) t = "wood";
        int named = TIER_NAMES.indexOf(t);
        if (named >= 0) return named;
        try {
            return Integer.parseInt(t);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    // ── lookups through the registries ───────────────────────────────────────

    /**
     * Hardness multiplier for breaking {@code block} while holding {@code tool}.
     * Returns {@code 1.0f} when there is no bonus (non-tool, wrong material,
     * tier too low, or unknown tool/block); lower values mean faster breaking.
     */
    public static float hardnessMultiplier(ItemType tool, BlockType block) {
        if (tool == null || block == null) {
            return 1.0f;
        }
        SboGameplay.ToolData data = toolDataFor(tool);
        if (data == null) {
            return 1.0f;
        }
        return hardnessMultiplier(data, materialOf(block), requiredTierOf(block));
    }

    /**
     * Effective hardness of {@code block} under {@code tool}. Convenience for
     * break-progress callers: applies the tool's multiplier with a small floor
     * so a tool never makes a block an instant break.
     */
    /**
     * Seconds it takes to break {@code block} with {@code held} in hand — THE break time, shared
     * by the client's {@code BlockBreaker} (progress per frame) and the server's break timing
     * (issue #333), so the two can never disagree. A held stack that is not a tool mines at the
     * block's plain hardness; {@code <= 0} breaks instantly.
     */
    public static float breakSeconds(ItemStack held, BlockType block) {
        float hardness = block.getHardness();
        if (held == null || held.isEmpty() || !held.isTool()) {
            return hardness;
        }
        return effectiveHardness(held.asItemType(), block, hardness);
    }

    public static float effectiveHardness(ItemType tool, BlockType block, float hardness) {
        if (block == null) {
            return hardness;
        }
        return effectiveHardness(tool == null ? null : toolDataFor(tool), materialOf(block), requiredTierOf(block),
                hardness);
    }

    /** The item's authored mining-tool data, or {@code null} when it is not a mining tool. */
    public static SboGameplay.ToolData toolDataFor(ItemType tool) {
        if (tool == null) return null;
        return TOOL_CACHE.computeIfAbsent(tool, ToolMiningRules::lookupTool).orElse(null);
    }

    /** The block's authored material, or {@code null} when it has none. */
    public static String materialOf(BlockType block) {
        return blockProperties(block).map(SboGameplay.GameProperties::material).orElse(null);
    }

    /** Minimum tool tier for a speed-up on {@code block} ({@code 0} = any). */
    public static int requiredTierOf(BlockType block) {
        return blockProperties(block).map(SboGameplay.GameProperties::requiredTier).orElse(0);
    }

    /** Drops the caches (e.g. after the item/block registries are reloaded). */
    public static void invalidate() {
        TOOL_CACHE.clear();
        BLOCK_CACHE.clear();
    }

    private static Optional<SboGameplay.GameProperties> blockProperties(BlockType block) {
        if (block == null) return Optional.empty();
        return BLOCK_CACHE.computeIfAbsent(block, ToolMiningRules::lookupBlock);
    }

    private static Optional<SboGameplay.ToolData> lookupTool(ItemType tool) {
        String objectId = ItemType.objectIdFor(tool);
        if (objectId == null) return Optional.empty();
        try {
            return ItemRegistry.getInstance().get(objectId)
                    .map(e -> e.sboData() != null && e.sboData().manifest() != null
                            ? SboGameplay.of(e.sboData().manifest()).tool() : null);
        } catch (RuntimeException ex) {
            logger.warn("Failed to read tool data for {}: {}", tool, ex.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<SboGameplay.GameProperties> lookupBlock(BlockType block) {
        try {
            return BlockRegistry.getInstance().getById(block.getId())
                    .map(BlockRegistry.BlockEntry::properties);
        } catch (RuntimeException ex) {
            logger.warn("Failed to read mining data for {}: {}", block, ex.getMessage());
            return Optional.empty();
        }
    }
}
