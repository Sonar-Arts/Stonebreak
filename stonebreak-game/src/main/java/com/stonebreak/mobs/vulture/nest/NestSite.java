package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.goblin.camp.NaturalGround;
import com.stonebreak.world.SimBlockEdits;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds and lays the nine blocks of a vulture nest, from the blocks that stand in the world and nothing
 * else: it is only asked about columns that are loaded, so it never makes the terrain generate. What
 * the biome is, is not its business.
 */
final class NestSite {

    private static final int EDGE = WorldConfiguration.CUBE_EDGE;

    private final World world;

    NestSite(World world) {
        this.world = world;
    }

    /**
     * The spots of column cube (cx, cz) fit for a wild nest, best (highest) first: nearly flat, natural,
     * dry, under the open sky, and looking down on most of the ground about. The nine blocks lie inside
     * the column; the ground about reaches into the eight round it, so all nine must be loaded.
     */
    List<BlockPos> spots(long cx, long cz) {
        int x0 = Math.toIntExact(cx * EDGE);
        int z0 = Math.toIntExact(cz * EDGE);
        int[] height = new int[EDGE * EDGE];
        for (int i = 0; i < height.length; i++) {
            height[i] = Math.toIntExact(world.surfaceY(x0 + i / EDGE, z0 + i % EDGE));
        }
        List<BlockPos> flat = new ArrayList<>();
        for (int x = 1; x < EDGE - 1; x++) {
            for (int z = 1; z < EDGE - 1; z++) {
                int low = Integer.MAX_VALUE;
                int high = Integer.MIN_VALUE;
                for (int cell = 0; cell < 9; cell++) {
                    int h = height[(x + cell / 3 - 1) * EDGE + z + cell % 3 - 1];
                    low = Math.min(low, h);
                    high = Math.max(high, h);
                }
                if (high - low <= NestTuning.MAX_SPREAD) {
                    flat.add(new BlockPos(x0 + x, high, z0 + z));
                }
            }
        }
        flat.sort((a, b) -> Integer.compare(b.y(), a.y())); // stable: ties keep the scan's order
        return flat.stream().limit(NestTuning.MAX_LOOKED_AT)
                .filter(this::looksDown)
                .filter(at -> at.equals(at(at.x(), at.z())))
                .limit(NestTuning.MAX_SPOTS)
                .toList();
    }

    private boolean looksDown(BlockPos at) {
        int lower = 0;
        int diagonal = (int) Math.round(NestTuning.OUTLOOK * Math.sqrt(0.5));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int far = dx != 0 && dz != 0 ? diagonal : NestTuning.OUTLOOK;
                if ((dx != 0 || dz != 0)
                        && world.surfaceY(at.x() + dx * far, at.z() + dz * far) <= at.y() - NestTuning.OUTLOOK_DROP) {
                    lower++;
                }
            }
        }
        return lower >= NestTuning.OUTLOOK_LOWER;
    }

    /**
     * Where the middle block of a nest over column (x, z) would go, or null when none can be laid there:
     * the ground is too uneven, not natural (someone's building), wet, or has something but plants and
     * snow on it.
     */
    BlockPos at(int x, int z) {
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        for (int cell = 0; cell < 9; cell++) {
            int cx = x + cell / 3 - 1;
            int cz = z + cell % 3 - 1;
            int surface = Math.toIntExact(world.surfaceY(cx, cz));
            low = Math.min(low, surface);
            high = Math.max(high, surface);
            if (!NaturalGround.isGroundRoof(world.getBlockAt(cx, surface - 1, cz))) {
                return null;
            }
            for (long y = surface; y < world.topY(cx, cz); y++) {
                if (!isLitter(world.getBlockAt(cx, y, cz))) {
                    return null;
                }
            }
        }
        // Room for the nest, its birds and the drop over it.
        boolean inWorld = low > WorldConfiguration.MIN_Y && high < WorldConfiguration.MAX_Y - EDGE;
        return inWorld && high - low <= NestTuning.MAX_SPREAD ? new BlockPos(x, high, z) : null;
    }

    /** What a nest may be laid over: nothing, plants, snow. */
    private static boolean isLitter(BlockType block) {
        return block.isAir() || block == BlockType.SNOW || block.passesProjectiles();
    }

    /**
     * Lays the nest at {@code centre}, a spot {@link #at} gave, the low cells under it filled up with
     * their own ground.
     *
     * @return false when a block could not be set
     */
    boolean lay(BlockPos centre) {
        boolean laid = true;
        for (int cell = 0; cell < 9; cell++) {
            int x = centre.x() + cell / 3 - 1;
            int z = centre.z() + cell % 3 - 1;
            long surface = world.surfaceY(x, z);
            BlockType ground = world.getBlockAt(x, surface - 1, z);
            for (long y = world.topY(x, z) - 1; y > centre.y(); y--) {
                laid &= SimBlockEdits.set(world, x, (int) y, z, BlockType.AIR);
            }
            for (long y = surface; y < centre.y(); y++) {
                laid &= SimBlockEdits.set(world, x, (int) y, z, ground);
            }
            laid &= SimBlockEdits.set(world, x, centre.y(), z, BlockType.VULTURE_NEST);
        }
        return laid;
    }
}
