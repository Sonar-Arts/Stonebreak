package com.stonebreak.world.save.io;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.SavesAbi.sbg_region;
import com.stonebreak.abi.Scratch;
import com.stonebreak.world.save.serialization.SavedMemory;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Read-only view of the region files of a world's native cube store ({@code <world>/cubes}), for world statistics, saved lights and diagnostics,
 * without opening the store (a running world holds it). libstonebreak reads their headers ({@code sbg_region_*}): what a crash right now would keep.
 */
public final class CubeRegionFiles {

    public static final int KIND_CUBE = SavesAbi.SBG_REGION_CUBES;

    private CubeRegionFiles() {
    }

    /**
     * The committed header of one region file.
     *
     * @param recordCount how many records it has
     * @param storedBytes sum of the records' stored (compressed) sizes
     * @param rawBytes    sum of the records' decompressed sizes
     * @param cubeKeys    (cx, cy, cz) of every cube of a cube region, as triples
     */
    public record Header(Path file, int kind, int cubeEdge, int regionEdge, long generation, long rx, long ry,
                         long rz, int recordCount, long storedBytes, long rawBytes, long[] cubeKeys) {
    }

    /** Every region file directly in {@code cubesDir} (cube {@code .cvr} and column {@code .cvc}), in order. */
    public static List<Path> regionFiles(Path cubesDir) throws IOException {
        try (Scratch s = Scratch.open()) {
            String names = s.text((out, cap) -> SavesAbi.sbg_region_files(s.of(cubesDir.toString()), out, cap));
            return names.isEmpty() ? List.of() : Stream.of(names.split("/")).map(cubesDir::resolve).toList();
        } catch (IllegalStateException e) {
            throw new IOException(e.getMessage());
        }
    }

    /** Reads the committed header of a region file. @throws IOException when it has none that is whole */
    public static Header read(Path file) throws IOException {
        try (Scratch s = Scratch.open()) {
            MemorySegment path = s.of(file.toString());
            Header header = SavedMemory.read(() -> SavesAbi.sbg_region_read(path), sbg_region.BYTES, r -> of(file, r), SavesAbi::sbg_region_drop);
            if (header == null) throw new IOException(GameLibrary.error());
            return header;
        }
    }

    private static Header of(Path file, MemorySegment r) {
        int count = sbg_region.get_count(r);
        MemorySegment cubes = sbg_region.get_cubes(r);
        long[] keys = cubes.equals(MemorySegment.NULL) ? new long[0] : SavedMemory.row(cubes, count, 24).toArray(ValueLayout.JAVA_LONG);
        return new Header(file, sbg_region.get_kind(r), sbg_region.get_cube_edge(r), sbg_region.get_region_edge(r), sbg_region.get_generation(r),
            sbg_region.get_x(r), sbg_region.get_y(r), sbg_region.get_z(r), count, sbg_region.get_stored(r), sbg_region.get_raw(r), keys);
    }

    /** Number of cube records in the committed headers of every cube region (unreadable files count 0). */
    public static long countCubes(Path cubesDir) {
        try (Scratch s = Scratch.open()) {
            return SavesAbi.sbg_region_cube_count(s.of(cubesDir.toString()));
        }
    }
}
