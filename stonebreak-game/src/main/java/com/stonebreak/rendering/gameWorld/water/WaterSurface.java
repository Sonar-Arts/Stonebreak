package com.stonebreak.rendering.gameWorld.water;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.waterSystem.WaterHeightUtil;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3dc;

/**
 * The water surface at the eye, measured from the world each frame: the top of the body the eye is in, or of the
 * water under it. What the underwater murk deepens against and where the particle pass splits "under the water"
 * from "over it" - a mountain lake or a flooded cave has its own surface, which the world's sea level is not.
 * Where the eye's column holds no water within reach, the sea's surface stands in.
 */
public final class WaterSurface {

    /** How far above and below the eye the column is searched, in blocks. */
    static final int REACH = 48;
    /** The sea's surface: the top source cell under sea level, at its source height. */
    public static final float SEA = WorldConfiguration.SEA_LEVEL - 1 + WaterHeightUtil.MAX_WATER_HEIGHT;

    private float surfaceY = SEA;
    private boolean measured;
    private boolean submerged;

    /** Measures the surface in the eye's column. */
    public void update(World world, Vector3dc eye) {
        long x = (long) Math.floor(eye.x());
        long z = (long) Math.floor(eye.z());
        long y = (long) Math.floor(eye.y());
        measured = false;
        submerged = false;
        surfaceY = SEA;
        if (world == null) {
            return;
        }
        if (world.getBlockAt(x, y, z) == BlockType.WATER) {
            // Inside a body: its top is the last water cell going up.
            long top = y;
            while (top - y < REACH && world.getBlockAt(x, top + 1, z) == BlockType.WATER) {
                top++;
            }
            set(world, x, top, z);
            submerged = eye.y() < surfaceY;
            return;
        }
        // Above water (or in air under it): the first water cell going down.
        for (long at = y - 1; at >= y - REACH; at--) {
            BlockType block = world.getBlockAt(x, at, z);
            if (block == BlockType.WATER) {
                set(world, x, at, z);
                return;
            }
            if (block != BlockType.AIR && block != null) {
                return; // solid ground first: no water under the eye
            }
        }
    }

    private void set(World world, long x, long top, long z) {
        surfaceY = top + WaterHeightUtil.resolveSurfaceHeightFraction(world, x, top, z);
        measured = true;
    }

    /** The surface's world height: the measured one, or the sea's. */
    public float y() {
        return surfaceY;
    }

    /** True when the eye's column held water within reach (false = {@link #y} is the sea's surface). */
    public boolean measured() {
        return measured;
    }

    /** True when the eye is inside the water, under its surface. */
    public boolean submerged() {
        return submerged;
    }
}
