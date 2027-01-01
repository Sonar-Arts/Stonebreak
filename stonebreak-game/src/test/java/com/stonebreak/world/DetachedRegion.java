package com.stonebreak.world;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.BlockIds;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A world without a stream for tests of what the world does by itself. The cubes that hold {@code [0, size)} are there, full of air; the others are
 * missing until something is written into them. A missing cube is not loaded (water stops at it) but is known to be air, unless it was {@link #leave
 * taken away} under something.
 */
public class DetachedRegion extends World {

    private static final int CELLS = Cube.EDGE * Cube.EDGE * Cube.EDGE;

    private final int cubesX;
    private final int cubesY;
    private final int cubesZ;
    private final short[] ids = new short[CELLS];

    public DetachedRegion(int sizeX, int sizeY, int sizeZ) {
        super(new WorldConfiguration(4, 1), 1L, true);
        cubesX = (sizeX + 31) >> 5;
        cubesY = (sizeY + 31) >> 5;
        cubesZ = (sizeZ + 31) >> 5;
        for (int cx = 0; cx < cubesX; cx++) {
            for (int cy = 0; cy < cubesY; cy++) {
                for (int cz = 0; cz < cubesZ; cz++) ensureCube(cx, cy, cz);
            }
        }
    }

    /** Puts a block there as if it had always been: nothing that reacts to changes hears of it. */
    public void put(int x, int y, int z, BlockType type) {
        if (!setBlockRaw(x, y, z, type)) throw new AssertionError("no cell at " + x + " " + y + " " + z);
    }

    /** {@link #put} over the whole region at one height. */
    public void fillLayer(int y, BlockType type) {
        for (int x = 0; x < cubesX << 5; x++) {
            for (int z = 0; z < cubesZ << 5; z++) put(x, y, z, type);
        }
    }

    /** Cells of all loaded cubes whose block is one of these. */
    public int count(Predicate<BlockType> which) {
        int count = 0;
        for (CubePos c : cubes()) {
            voxels().readIds(c.x(), c.y(), c.z(), ids);
            for (short id : ids) {
                if (id != 0 && which.test(BlockIds.of(id & 0xFFFF))) count++;
            }
        }
        return count;
    }

    /** Every kind of block in the loaded cubes. */
    public Set<BlockType> kinds() {
        Set<BlockType> out = new HashSet<>();
        count(out::add);
        return out;
    }

    private List<CubePos> cubes() {
        return getLoadedCubes().stream().map(Cube::pos).toList();
    }

    /**
     * The cube goes and does not come back. What is under the highest block it had is then unknown, like land the stream took away; above that it
     * is known to be air.
     */
    public void leave(int cx, int cy, int cz) {
        if (!voxels().removeCube(cx, cy, cz)) throw new AssertionError("no cube " + cx + " " + cy + " " + cz);
        reloadCube(cx, cy, cz);
    }

    /** The timers in a section of a cube, by cell: {@code u32 n | n x (u16 cell, i32 ticks)}. Empty when there is no such section. */
    public static Map<Integer, Integer> timers(Cube cube, String section) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        byte[] bytes = cube.blobSection(section);
        if (bytes == null) return out;
        ByteBuffer in = ByteBuffer.wrap(bytes);
        for (int n = in.getInt(); n > 0; n--) out.put(Short.toUnsignedInt(in.getShort()), in.getInt());
        if (in.hasRemaining()) throw new AssertionError(in.remaining() + " bytes too many in " + section);
        return out;
    }
}
