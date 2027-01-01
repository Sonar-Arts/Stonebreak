package com.stonebreak.blocks.multipart;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.BlocksAbi.sbg_shape;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.gameplay.SboGameplay;

import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Every block's compiled {@link MultipartShape}, by block id, from the {@code multipart} tables in the shipped SBOs. Immutable once it is made,
 * so any thread reads it without locking.
 *
 * <p>A neighbour is a "full cube" for collision by the block's own rule ({@link BlockType#isUnitCube}); the native mesher reads
 * {@code CV_BLOCK_CUBE} of the display world's table (the stamp verdict). They agree on every shipped table that has collision boxes (none of
 * those asks {@code full_cube}).
 */
public final class MultipartRegistry {

    private static volatile Map<Integer, MultipartShape> shapes;

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, () -> shapes = null);
    }

    private MultipartRegistry() {
    }

    /** The shape of {@code type}, or null when its look doesn't depend on its neighbours. */
    public static MultipartShape of(BlockType type) {
        return type == null ? null : table().get(type.getId());
    }

    /** Every compiled shape, in block-id order. */
    public static List<MultipartShape> all() {
        return List.copyOf(table().values());
    }

    private static Map<Integer, MultipartShape> table() {
        Map<Integer, MultipartShape> table = shapes;
        if (table == null) {
            table = new TreeMap<>();
            for (BlockType type : BlockType.values()) {
                MemorySegment shape = BlocksAbi.sbg_block_shape(GameContent.handle(), type.getId());
                if (shape.equals(MemorySegment.NULL)) continue;
                SboGameplay gameplay = SboGameplay.of(BlockRegistry.getInstance().getById(type.getId()).orElseThrow().sboData());
                table.put(type.getId(), new MultipartShape(type, shape.reinterpret(sbg_shape.BYTES), Objects.requireNonNull(gameplay.multipart()).parts()));
            }
            shapes = table;
        }
        return table;
    }
}
