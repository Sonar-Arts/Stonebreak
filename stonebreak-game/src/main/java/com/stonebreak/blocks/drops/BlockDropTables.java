package com.stonebreak.blocks.drops;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.BlocksAbi.sbg_rolled;
import com.stonebreak.abi.ContentAbi;
import com.stonebreak.abi.ContentAbi.sbg_gameplay;
import com.stonebreak.abi.Dice;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * What a broken block gives, as libstonebreak rolls it ({@code drops.cpp}): from the optional {@code drops} table of its SBO (authored in Open
 * Mason's SBO editor), or by the game's own rules for the few without one.
 *
 * <p>A present table is authoritative (empty = drops nothing). The breaking tool's {@code objectId} selects a per-tool override, otherwise the
 * default list applies. Drop lines naming an objectId that is neither a block nor an item are skipped with a warning.
 */
public final class BlockDropTables {

    /** One rolled drop line: what and how many (always {@code count > 0}). */
    public record RolledDrop(Item item, int count) {}

    /** More lines than any table has. */
    private static final int MOST = 64;

    private BlockDropTables() {}

    /** The block's authored drop table, or {@code null} when its SBO has none. */
    public static SboGameplay.DropData tableFor(BlockType block) {
        return block == null ? null : BlockRegistry.getInstance().getById(block.getId()).map(e -> SboGameplay.of(e.sboData()).drops()).orElse(null);
    }

    /** True when the block's SBO carries a drop table (even an empty one). */
    public static boolean hasTable(BlockType block) {
        return tableFor(block) != null;
    }

    /**
     * Rolls the block's table for the given tool. Returns {@code null} when the block has no table; otherwise a possibly-empty list of drops.
     */
    public static List<RolledDrop> roll(BlockType block, ItemType tool, RandomGenerator random) {
        return ask(random, (dice, out) -> BlocksAbi.sbg_block_roll(GameContent.handle(), block.getId(), id(tool), dice, out, MOST));
    }

    /**
     * What a broken block leaves, its table or the built-in rule. A cell with two halves is two blocks, asked for one after the other.
     *
     * @param state  its state before it broke, or null
     * @param tool   what broke it, or null
     * @param layers of snow
     */
    public static List<RolledDrop> broken(BlockType block, String state, ItemType tool, int layers, RandomGenerator random) {
        try (Scratch s = Scratch.open()) {
            MemorySegment raw = s.of(state);
            return ask(random, (dice, out) -> BlocksAbi.sbg_block_drops(GameContent.handle(), block.getId(), raw, id(tool), layers, dice, out, MOST));
        }
    }

    /** The {@code drops} of an SBO's game data, given as JSON: for tests. */
    static List<RolledDrop> roll(String gameplay, String toolObjectId, RandomGenerator random) {
        try (Scratch s = Scratch.open()) {
            MemorySegment read = ContentAbi.sbg_gameplay_read(s.of(gameplay));
            if (read.equals(MemorySegment.NULL)) throw new IllegalArgumentException(GameLibrary.error());
            try {
                MemorySegment table = sbg_gameplay.get_drops(read.reinterpret(sbg_gameplay.BYTES)), tool = s.of(toolObjectId);
                return ask(random, (dice, out) -> BlocksAbi.sbg_drops_roll(GameContent.handle(), table, tool, dice, out, MOST));
            } finally {
                ContentAbi.sbg_gameplay_drop(read);
            }
        }
    }

    private static int id(ItemType tool) {
        return tool == null ? 0 : tool.getId();
    }

    @FunctionalInterface
    private interface Roll {
        int into(MemorySegment dice, MemorySegment out);
    }

    private static List<RolledDrop> ask(RandomGenerator random, Roll roll) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_rolled.BYTES * MOST);
            int count = Dice.lend(random, dice -> roll.into(dice, out));
            if (count == GameAbi.SBG_NONE) return null;
            GameLibrary.check(count);
            List<RolledDrop> drops = new ArrayList<>(count);
            for (int i = 0; i < Math.min(count, MOST); i++) {
                int item = sbg_rolled.get_item(out, sbg_rolled.BYTES * i);
                BlockType block = BlockType.getById(item);
                drops.add(new RolledDrop(block != null ? block : ItemType.getById(item), sbg_rolled.get_count(out, sbg_rolled.BYTES * i)));
            }
            return drops;
        }
    }

    /** Resolves a drop-line objectId to a block or item; {@code null} when unknown. */
    public static Item resolveItem(String objectId) {
        BlockType bt = BlockType.getByObjectId(objectId);
        if (bt != null) return bt;
        return ItemType.getByObjectId(objectId);
    }
}
