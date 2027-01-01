package com.stonebreak.frozen;


import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.world.voxel.StonebreakBlockTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenMultipartRegistry {

    private static final Logger logger = LoggerFactory.getLogger(FrozenMultipartRegistry.class);

    private static volatile FrozenMultipartShape[] shapes;

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, () -> shapes = null);
    }

    private FrozenMultipartRegistry() {
    }

    /** The shape of {@code type}, or null when its look doesn't depend on its neighbours. */
    public static FrozenMultipartShape of(BlockType type) {
        if (type == null) return null;
        FrozenMultipartShape[] table = table();
        int id = type.getId();
        return id >= 0 && id < table.length ? table[id] : null;
    }

    /** Every compiled shape, in block-id order. */
    public static List<FrozenMultipartShape> all() {
        List<FrozenMultipartShape> out = new ArrayList<>();
        for (FrozenMultipartShape s : table()) {
            if (s != null) out.add(s);
        }
        return Collections.unmodifiableList(out);
    }

    private static FrozenMultipartShape[] table() {
        FrozenMultipartShape[] table = shapes;
        if (table == null) {
            synchronized (FrozenMultipartRegistry.class) {
                table = shapes;
                if (table == null) {
                    table = build(StonebreakBlockTable::isUnitCube);
                    shapes = table;
                }
            }
        }
        return table;
    }

    private static FrozenMultipartShape[] build(Predicate<BlockType> fullCube) {
        int maxId = 0;
        for (BlockType t : BlockType.values()) maxId = Math.max(maxId, t.getId());
        FrozenMultipartShape[] table = new FrozenMultipartShape[maxId + 1];
        for (BlockType type : BlockType.values()) {
            SboGameplay gameplay = gameplay(type);
            if ((gameplay.multipart() == null || gameplay.multipart().parts().isEmpty()) || type.getId() < 0) continue;
            try {
                table[type.getId()] = new FrozenMultipartShape(type, gameplay.multipart(), fullCube,
                        t -> gameplay(t).connectTags());
            } catch (IllegalArgumentException ex) {
                logger.error("Ignoring the multipart table of {}: {}", type, ex.getMessage());
            }
        }
        return table;
    }

    private static SboGameplay gameplay(BlockType type) {
        return BlockRegistry.getInstance().getById(type.getId())
                .map(entry -> SboGameplay.of(entry.sboData()))
                .orElse(SboGameplay.NONE);
    }
}
