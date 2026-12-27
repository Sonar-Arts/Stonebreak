package com.stonebreak.world;

import com.stonebreak.blocks.BlockType;
import org.joml.Vector3dc;

import java.util.Set;

/** Finds out whether certain blocks stand near a point. */
public final class NearbyBlocks {

    private NearbyBlocks() {
    }

    /** True when one of {@code blocks} lies within {@code radius} blocks (a cube) of {@code pos}. */
    public static boolean within(World world, Vector3dc pos, int radius, Set<BlockType> blocks) {
        if (world == null || pos == null) return false;
        long cx = (long) Math.floor(pos.x()), cy = (long) Math.floor(pos.y()), cz = (long) Math.floor(pos.z());
        for (long x = cx - radius; x <= cx + radius; x++) {
            for (long y = cy - radius; y <= cy + radius; y++) {
                for (long z = cz - radius; z <= cz + radius; z++) {
                    BlockType block = world.getBlockAt(x, y, z);
                    if (block != null && blocks.contains(block)) return true;
                }
            }
        }
        return false;
    }
}
