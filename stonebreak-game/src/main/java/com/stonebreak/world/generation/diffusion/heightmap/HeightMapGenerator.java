package com.stonebreak.world.generation.diffusion.heightmap;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_column;
import com.stonebreak.world.generation.diffusion.TGMPipeException;
import com.stonebreak.world.generation.diffusion.TerrainTile;
import com.stonebreak.world.generation.diffusion.TerrainTileSource;

import java.lang.foreign.MemorySegment;
import java.util.function.ToIntFunction;

/**
 * Heights, water and rivers of a DaedalusTGM-Exp world's columns, for the terrain mapper: a column as libstonebreak reads it out of its tile
 * ({@code sbg_tile_column_get}).
 */
public class HeightMapGenerator {

    private final TerrainTileSource tileSource;

    public HeightMapGenerator(TerrainTileSource tileSource) {
        this.tileSource = tileSource;
    }

    private int column(int x, int z, ToIntFunction<MemorySegment> field) {
        return tileSource.lend(from -> {
            try (Scratch s = Scratch.open()) {
                MemorySegment column = s.bytes(sbg_tile_column.BYTES);
                TGMPipeException.check(TerrainModelAbi.sbg_tile_column_get(from, MemorySegment.NULL, x, z, column));
                return field.applyAsInt(column);
            }
        });
    }

    /** Final surface height, inside the world. */
    public int generateHeight(int x, int z) {
        return column(x, z, sbg_tile_column::get_height);
    }

    /** Water level at a column, or {@link TerrainTile#NO_WATER}. */
    public int waterLevel(int x, int z) {
        return column(x, z, sbg_tile_column::get_water);
    }

    /** Floor of the river tunnel through a column, or {@link TerrainTile#NO_TUNNEL}. The height there is the ground standing over the river. */
    public int riverFloor(int x, int z) {
        return column(x, z, sbg_tile_column::get_river_floor);
    }

    /** @see #riverFloor */
    public int riverRoof(int x, int z) {
        return column(x, z, sbg_tile_column::get_river_roof);
    }

    /** Flow octant of the water over a column (0 = +X, toward +Z), or {@link TerrainTile#NO_FLOW}. */
    public int riverFlow(int x, int z) {
        return column(x, z, sbg_tile_column::get_river_flow);
    }
}
