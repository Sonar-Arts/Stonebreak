package com.stonebreak.frozen;

import com.stonebreak.world.operations.WorldConfiguration;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * Terrain height for the DaedalusTGM-Exp world, read from FrozenTerrainPipe's tiles.
 */
public class FrozenTileHeights {
    private static final int WORLD_TOP = WorldConfiguration.MAX_Y;
    private static final int CHUNK_SIZE = WorldConfiguration.CHUNK_SIZE;

    private final FrozenTileSource tileSource;

    public FrozenTileHeights(FrozenTileSource tileSource) {
        this.tileSource = tileSource;
    }

    /** Final surface height, read directly from the service's tile data. */
    public int generateHeight(int x, int z) {
        return clampToWorld(tileSource.getTile(x, z).heightAt(x, z));
    }

    /** Water level at a column, or {@link FrozenTile#NO_WATER}. */
    public int waterLevel(int x, int z) {
        return tileSource.getTile(x, z).waterLevelAt(x, z);
    }

    /**
     * Floor of the river tunnel through a column, or {@link FrozenTile#NO_TUNNEL}.
     *
     * <p>This, not {@link #generateHeight}, is the bed of a tunnelled column:
     * the height there is the ground standing over the river, so a cave guard
     * measuring from the height leaves the tunnel itself open.
     */
    public int riverFloor(int x, int z) {
        return tileSource.getTile(x, z).riverFloorAt(x, z);
    }

    /** @see #riverFloor */
    public int riverRoof(int x, int z) {
        return tileSource.getTile(x, z).riverRoofAt(x, z);
    }

    /** Flow octant of the water over a column (0 = +X, toward +Z), or {@link FrozenTile#NO_FLOW}. */
    public int riverFlow(int x, int z) {
        return tileSource.getTile(x, z).riverFlowAt(x, z);
    }

    /**
     * Fills a 16x16 final-height grid for the given chunk, indexed [x*16+z], and the planes co-located with it
     * when they are non-null: the water levels, the river-tunnel void (a river running under standing ground, as
     * {@code outRiverFloors < y < outRiverRoofs}, or {@link FrozenTile#NO_TUNNEL} in both) and the river flow
     * directions ({@link FrozenTile#NO_FLOW} where the water does not run).
     *
     * <p>A chunk always fits inside a single bridge tile, so all planes come from the one resolved tile: they
     * describe one column between them and must not be able to disagree about which tile it is.
     *
     * <p>The water level is <em>not</em> clamped to the world column the way the height is: the service already
     * emits it inside {@code [0, world_height)} or as {@link FrozenTile#NO_WATER}, and clamping a negative
     * sentinel to 1 would turn "no water here" into "one block of water at bedrock".
     */
    public void populateChunkHeights(int chunkX, int chunkZ, int[] out, int[] outWaterLevels,
                                     int[] outRiverFloors, int[] outRiverRoofs,
                                     int[] outRiverFlows) {
        int baseX = chunkX * CHUNK_SIZE;
        int baseZ = chunkZ * CHUNK_SIZE;
        FrozenTile tile = tileSource.getTile(baseX, baseZ);
        for (int x = 0; x < CHUNK_SIZE; x++) {
            for (int z = 0; z < CHUNK_SIZE; z++) {
                int idx = x * CHUNK_SIZE + z;
                int worldX = baseX + x;
                int worldZ = baseZ + z;
                out[idx] = clampToWorld(tile.heightAt(worldX, worldZ));
                if (outWaterLevels != null) {
                    outWaterLevels[idx] = tile.waterLevelAt(worldX, worldZ);
                }
                if (outRiverFloors != null) {
                    outRiverFloors[idx] = tile.riverFloorAt(worldX, worldZ);
                }
                if (outRiverRoofs != null) {
                    outRiverRoofs[idx] = tile.riverRoofAt(worldX, worldZ);
                }
                if (outRiverFlows != null) {
                    outRiverFlows[idx] = tile.riverFlowAt(worldX, worldZ);
                }
            }
        }
    }

    private static int clampToWorld(int height) {
        return Math.max(1, Math.min(height, WORLD_TOP - 1));
    }
}
