package com.stonebreak.world.generation.diffusion;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * One tile of the terrain model ({@code sbg_tile}, {@code stonebreak/terrain_model.h}): heights, the model's own biome numbers, water and rivers of a
 * square of columns. What a world makes of them is libstonebreak's ({@code sbg_tile_column_get}).
 *
 * <p><em>Rows go along world X</em>, columns along world Z. Getting this backwards turns each tile about its own diagonal; as tiles are square no
 * length check notices it, and all one sees is land that does not fit together at the seams.
 */
public final class TerrainTile {

    /** In the water plane: this column has none. */
    public static final short NO_WATER = -1;
    /** In both river planes: no river runs under this column. */
    public static final short NO_TUNNEL = -1;
    /** In the flow plane: the water here does not run. */
    public static final short NO_FLOW = -1;

    /** {@code const sbg_tile*}; given back when this object is gone. */
    private final MemorySegment tile;
    private final MemorySegment biomes;

    /** Takes over a reference to {@code tile}. */
    TerrainTile(MemorySegment tile) {
        if (tile.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        this.tile = tile.reinterpret(sbg_tile.BYTES, Arena.ofAuto(), TerrainModelAbi::sbg_tile_release);
        this.biomes = sbg_tile.get_biome(this.tile).reinterpret(2L * sbg_tile.get_rows(this.tile) * sbg_tile.get_cols(this.tile));
    }

    /** A tile without rivers. {@code width} are its columns, {@code height} its rows. */
    public TerrainTile(int tileX, int tileZ, int worldI1, int worldJ1, int worldI2, int worldJ2, int width, int height,
                       short[] blockHeights, short[] biomeIds, short[] waterLevels) {
        this(tileX, tileZ, worldI1, worldJ1, worldI2, worldJ2, width, height, blockHeights, biomeIds, waterLevels, null, null, null);
    }

    /** With the river planes, each of which may be null. */
    public TerrainTile(int tileX, int tileZ, int worldI1, int worldJ1, int worldI2, int worldJ2, int width, int height,
                       short[] blockHeights, short[] biomeIds, short[] waterLevels, short[] riverFloors, short[] riverRoofs, short[] riverFlows) {
        this(make(tileX, tileZ, worldI1, worldJ1, width, height, blockHeights, biomeIds, waterLevels, riverFloors, riverRoofs, riverFlows));
        if (worldI2 != worldI1 + height || worldJ2 != worldJ1 + width) throw new IllegalArgumentException("a tile of another size");
    }

    private static MemorySegment make(int tileX, int tileZ, int x0, int z0, int cols, int rows, short[]... planes) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment t = sbg_tile.allocate(arena);
            sbg_tile.set_tile_x(t, tileX);
            sbg_tile.set_tile_z(t, tileZ);
            sbg_tile.set_x0(t, x0);
            sbg_tile.set_z0(t, z0);
            sbg_tile.set_rows(t, rows);
            sbg_tile.set_cols(t, cols);
            MemorySegment[] p = new MemorySegment[planes.length];
            for (int i = 0; i < p.length; i++) {
                if (planes[i] != null && planes[i].length != rows * cols) throw new IllegalArgumentException("a plane of another size");
                p[i] = planes[i] == null ? MemorySegment.NULL : arena.allocateFrom(ValueLayout.JAVA_SHORT, planes[i]);
            }
            sbg_tile.set_height(t, p[0]);
            sbg_tile.set_biome(t, p[1]);
            sbg_tile.set_water(t, p[2]);
            sbg_tile.set_river_floor(t, p[3]);
            sbg_tile.set_river_roof(t, p[4]);
            sbg_tile.set_river_flow(t, p[5]);
            return TerrainModelAbi.sbg_tile_make(t);
        }
    }

    MemorySegment handle() {
        return tile;
    }

    /** The model's own number, of a column in this tile. */
    public short biomeIdAt(int worldX, int worldZ) {
        int cols = sbg_tile.get_cols(tile);
        int row = worldX - sbg_tile.get_x0(tile), col = worldZ - sbg_tile.get_z0(tile);
        if (row < 0 || row >= sbg_tile.get_rows(tile) || col < 0 || col >= cols) {
            throw new IllegalStateException("world (" + worldX + "," + worldZ + ") is outside tile (" + sbg_tile.get_tile_x(tile) + ","
                + sbg_tile.get_tile_z(tile) + ")");
        }
        short biome = biomes.getAtIndex(ValueLayout.JAVA_SHORT, (long) row * cols + col);
        java.lang.ref.Reference.reachabilityFence(this);
        return biome;
    }
}
