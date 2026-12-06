package com.stonebreak.ui.runes;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import org.joml.Vector3d;

/** Where spellings may be written: a workbench or campfire within reach. */
public final class RuneCraftSpots {

    private RuneCraftSpots() {
    }

    /** True when a workbench or campfire lies within {@code radius} blocks (a cube) of {@code pos}. */
    public static boolean near(World world, Vector3d pos, int radius) {
        if (world == null || pos == null) return false;
        long cx = (long) Math.floor(pos.x), cy = (long) Math.floor(pos.y), cz = (long) Math.floor(pos.z);
        for (long x = cx - radius; x <= cx + radius; x++) {
            for (long y = cy - radius; y <= cy + radius; y++) {
                for (long z = cz - radius; z <= cz + radius; z++) {
                    BlockType b = world.getBlockAt(x, y, z);
                    if (b == BlockType.WORKBENCH || b == BlockType.CAMPFIRE) return true;
                }
            }
        }
        return false;
    }
}
