package com.stonebreak.world.save.diagnostics;

import com.openmason.engine.voxel.world.CubeStore;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.SavesAbi.sbg_saved_text;
import com.stonebreak.abi.SavesAbi.sbg_store_report;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.save.WorldFormat;
import com.stonebreak.world.save.io.CubeRegionFiles;
import com.stonebreak.world.save.serialization.SavedMemory;
import com.stonebreak.world.voxel.VoxelLayers;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks a world's cube store ({@code <world>/cubes}). Never deletes or rewrites anything: the native store already keeps the previous committed
 * record on a torn write and sets a garbage region file aside on its next write; this only REPORTS.
 * <ul>
 *   <li>headers and the block-state table: {@code sbg_store_check};</li>
 *   <li>records (optional, {@code readRecords}): every cube record read back through {@link CubeStore} (record CRC + zstd), decoded into a scratch
 *       world, and its game blob checked ({@code sbg_cube_bytes_check}).</li>
 * </ul>
 * Usable on a live world (pass its open {@link CubeStore}: thread-safe) or offline ({@link #main}).
 */
public final class CubeStoreCheck {

    private CubeStoreCheck() {
    }

    /** What a check found. {@code problems} empty = healthy. */
    public record Report(int regionFiles, int cubeRegions, int columnRegions, long cubeRecords, long columnRecords,
                         long storedBytes, long rawBytes, long recordsRead, int blockStates, List<String> problems) {

        public boolean healthy() {
            return problems.isEmpty();
        }

        @Override
        public String toString() {
            return String.format("regions=%d (cube %d, column %d) cubes=%d columns=%d stored=%d B raw=%d B "
                    + "read=%d blockStates=%d problems=%d", regionFiles, cubeRegions, columnRegions, cubeRecords,
                columnRecords, storedBytes, rawBytes, recordsRead, blockStates, problems.size());
        }
    }

    /**
     * Checks {@code worldDir/cubes}. {@code store} = the live store to read records through, or null to read
     * nothing but headers (unless {@code readRecords}, which then opens the store itself - offline only).
     */
    public static Report check(Path worldDir, CubeStore store, boolean readRecords) {
        Report headers;
        try (Scratch s = Scratch.open()) {
            MemorySegment path = s.of(worldDir.toString());
            headers = SavedMemory.read(() -> SavesAbi.sbg_store_check(path), sbg_store_report.BYTES, CubeStoreCheck::of, SavesAbi::sbg_store_report_drop);
        }
        if (headers == null) throw new IllegalStateException(GameLibrary.error());
        if (!readRecords && store == null) return headers;
        List<String> problems = new ArrayList<>(headers.problems());
        long read = readRecords(worldDir.resolve(WorldFormat.CUBES_DIR), store, problems);
        return new Report(headers.regionFiles, headers.cubeRegions, headers.columnRegions, headers.cubeRecords, headers.columnRecords,
            headers.storedBytes, headers.rawBytes, read, headers.blockStates, List.copyOf(problems));
    }

    private static Report of(MemorySegment r) {
        int count = sbg_store_report.get_problem_count(r);
        MemorySegment row = SavedMemory.row(sbg_store_report.get_problems(r), count, sbg_saved_text.BYTES);
        List<String> problems = new ArrayList<>(count);
        for (int i = 0; i < count; i++) problems.add(SavedMemory.text(row.asSlice(i * sbg_saved_text.BYTES, sbg_saved_text.BYTES)));
        return new Report(sbg_store_report.get_files(r), sbg_store_report.get_cube_files(r), sbg_store_report.get_column_files(r),
            sbg_store_report.get_cubes(r), sbg_store_report.get_columns(r), sbg_store_report.get_stored(r), sbg_store_report.get_raw(r), 0,
            sbg_store_report.get_block_states(r), List.copyOf(problems));
    }

    /** Returns how many records it read. */
    private static long readRecords(Path cubesDir, CubeStore store, List<String> problems) {
        long read = 0;
        boolean own = store == null;
        CubeStore s = store;
        CubeWorld scratch = null;
        try {
            if (own) {
                s = CubeStore.open(cubesDir);
            }
            scratch = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y, 0, null);
            VoxelLayers.define(scratch);
            for (Path file : CubeRegionFiles.regionFiles(cubesDir)) {
                long[] keys;
                try {
                    keys = CubeRegionFiles.read(file).cubeKeys();
                } catch (IOException unreadable) {
                    continue; // among the problems already
                }
                for (int i = 0; i < keys.length; i += 3) {
                    String problem = checkRecord(s, scratch, keys[i], keys[i + 1], keys[i + 2]);
                    read++;
                    if (problem != null) {
                        problems.add(problem);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            problems.add("record check aborted: " + e);
        } finally {
            if (scratch != null) {
                scratch.close();
            }
            if (own && s != null) {
                s.close();
            }
        }
        return read;
    }

    private static String checkRecord(CubeStore store, CubeWorld scratch, long cx, long cy, long cz) {
        String at = "cube (" + cx + ", " + cy + ", " + cz + ")";
        byte[] record;
        try {
            record = store.readCube(cx, cy, cz);
        } catch (RuntimeException e) {
            return at + ": unreadable record (" + e.getMessage() + ")";
        }
        if (record == null) {
            return null; // deleted since the committed header we listed
        }
        try {
            scratch.decode(cx, cy, cz, record);
            byte[] blob = scratch.getBlob(cx, cy, cz);
            String blobProblem = checkBlob(blob);
            scratch.removeCube(cx, cy, cz);
            return blobProblem == null ? null : at + ": " + blobProblem;
        } catch (RuntimeException e) {
            return at + ": record does not decode (" + e.getMessage() + ")";
        }
    }

    /** Null when {@code blob} is empty or a well-formed SBC1 blob (incl. a readable entity section). */
    static String checkBlob(byte[] blob) {
        if (blob == null || blob.length == 0) {
            return null;
        }
        try (Scratch s = Scratch.open()) {
            MemorySegment bytes = SavedMemory.bytes(s, blob);
            return s.text((out, cap) -> SavesAbi.sbg_cube_bytes_check(GameContent.handle(), bytes, blob.length, out, cap));
        }
    }

    /** {@code java ... CubeStoreCheck <world-dir>}: reads every record of a world that is NOT open. */
    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: CubeStoreCheck <world-dir>");
            System.exit(1);
        }
        Report r = check(Path.of(args[0]), null, true);
        System.out.println("=== CUBE STORE CHECK: " + args[0] + " ===");
        System.out.println(r);
        r.problems().forEach(p -> System.out.println("  PROBLEM " + p));
        System.exit(r.healthy() ? 0 : 2);
    }
}
