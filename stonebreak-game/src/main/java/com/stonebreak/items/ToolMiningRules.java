package com.stonebreak.items;

import com.stonebreak.abi.ContentAbi;
import com.stonebreak.abi.ContentAbi.sbg_tool;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.gameplay.SboGameplay;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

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
 * <p>The rule is libstonebreak's ({@code mining} in {@code items.cpp}); the per-frame breaking logic lives in {@code BlockBreaker}.
 */
public final class ToolMiningRules {

    /** Hardness floor once a tool applies, so a tool never makes a break instantaneous. */
    public static final float MIN_EFFECTIVE_HARDNESS = 0.1f;

    private ToolMiningRules() {
    }

    // ── the rule (pure; #383 moved it here from the engine's SBO format) ─────

    /**
     * Hardness multiplier for a block of {@code material} needing {@code requiredTier}:
     * {@code tool.speedMultiplier()} when effective, else 1.
     */
    public static float hardnessMultiplier(SboGameplay.ToolData tool, String material, int requiredTier) {
        try (Scratch s = Scratch.open()) {
            return ItemsAbi.sbg_tool_factor(in(s, tool), s.of(material), requiredTier);
        }
    }

    /**
     * Effective break hardness of a block under {@code tool} (nullable = bare hands): the
     * multiplier applied with the {@link #MIN_EFFECTIVE_HARDNESS} floor. A multiplier {@code >= 1}
     * leaves the hardness untouched.
     */
    public static float effectiveHardness(SboGameplay.ToolData tool, String material, int requiredTier,
                                          float hardness) {
        try (Scratch s = Scratch.open()) {
            return ItemsAbi.sbg_tool_hardness(in(s, tool), s.of(material), requiredTier, hardness);
        }
    }

    /** A {@code sbg_tool}; NULL for none. */
    private static MemorySegment in(Scratch s, SboGameplay.ToolData tool) {
        if (tool == null) return MemorySegment.NULL;
        List<String> names = tool.materials();
        MemorySegment materials = s.bytes(8L * Math.max(1, names.size()));
        for (int i = 0; i < names.size(); i++) materials.setAtIndex(ValueLayout.ADDRESS, i, s.of(names.get(i)));
        MemorySegment out = s.bytes(sbg_tool.BYTES);
        sbg_tool.set_tool_class(out, s.of(tool.toolClass()));
        sbg_tool.set_materials(out, materials);
        sbg_tool.set_material_count(out, names.size());
        sbg_tool.set_tier(out, tool.tier());
        sbg_tool.set_speed(out, tool.speedMultiplier());
        return out;
    }

    /** Display name for a tier ("stone"), or its number when unnamed. */
    public static String tierName(int tier) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> ContentAbi.sbg_tier_name(tier, out, cap));
        }
    }

    /**
     * Parses a tier written as a number or a name (wood, stone, iron, diamond; case-insensitive;
     * "wooden" is accepted for "wood"). Returns -1 when the text is neither.
     */
    public static int parseTier(String text) {
        try (Scratch s = Scratch.open()) {
            return ContentAbi.sbg_tier_parse(s.of(text));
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
        return ItemsAbi.sbg_item_tool_factor(GameContent.handle(), tool.getId(), block.getId());
    }

    /**
     * Seconds it takes to break {@code block} with {@code held} in hand — THE break time, shared
     * by the client's {@code BlockBreaker} (progress per frame) and the server's break timing
     * (issue #333), so the two can never disagree. A held stack that is not a tool mines at the
     * block's plain hardness; {@code <= 0} breaks instantly.
     */
    public static float breakSeconds(ItemStack held, BlockType block) {
        return ItemsAbi.sbg_break_seconds(GameContent.handle(), held == null || held.isEmpty() ? 0 : held.getItem().getId(), block.getId());
    }

    /**
     * Effective hardness of {@code block} under {@code tool}: the tool's multiplier with a small floor
     * so a tool never makes a block an instant break.
     */
    public static float effectiveHardness(ItemType tool, BlockType block, float hardness) {
        if (block == null || tool == null) {
            return hardness;
        }
        return ItemsAbi.sbg_item_tool_hardness(GameContent.handle(), tool.getId(), block.getId(), hardness);
    }

    /** The item's authored mining-tool data, or {@code null} when it is not a mining tool. */
    public static SboGameplay.ToolData toolDataFor(ItemType tool) {
        return tool == null ? null : tool.entry().map(e -> SboGameplay.of(e.sboData()).tool()).orElse(null);
    }
}
