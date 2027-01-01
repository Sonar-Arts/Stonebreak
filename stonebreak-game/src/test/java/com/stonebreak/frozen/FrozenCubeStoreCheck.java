package com.stonebreak.frozen;

import com.stonebreak.world.operations.WorldConfiguration;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenCubeStoreCheck {

    private static final int BLOB_MAGIC = 0x53424331; // "SBC1" (world/chunk/Cube)

    private FrozenCubeStoreCheck() {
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
    public static Report check(Path worldDir) {
        Path cubesDir = worldDir.resolve(FrozenWorldFormat.CUBES_DIR);
        List<String> problems = new ArrayList<>();
        List<FrozenCubeRegionFiles.Header> headers = new ArrayList<>();
        int regionFiles = 0;
        try {
            for (Path f : FrozenCubeRegionFiles.regionFiles(cubesDir)) {
                regionFiles++;
                try {
                    FrozenCubeRegionFiles.Header h = FrozenCubeRegionFiles.read(f);
                    if (h.cubeEdge() != WorldConfiguration.CUBE_EDGE) {
                        problems.add(f.getFileName() + ": cube edge " + h.cubeEdge() + " (expected "
                            + WorldConfiguration.CUBE_EDGE + ")");
                    }
                    headers.add(h);
                } catch (IOException e) {
                    problems.add("unreadable region " + e.getMessage());
                }
            }
        } catch (IOException e) {
            problems.add("cannot list " + cubesDir + ": " + e.getMessage());
        }

        int cubeRegions = 0;
        int columnRegions = 0;
        long cubes = 0;
        long columns = 0;
        long stored = 0;
        long raw = 0;
        for (FrozenCubeRegionFiles.Header h : headers) {
            if (h.kind() == FrozenCubeRegionFiles.KIND_CUBE) {
                cubeRegions++;
                cubes += h.recordCount();
            } else {
                columnRegions++;
                columns += h.recordCount();
            }
            stored += h.storedBytes();
            raw += h.rawBytes();
        }

        int blockStates = 0;
        Path table = cubesDir.resolve(com.stonebreak.world.World.BLOCK_STATES_FILE);
        if (Files.isRegularFile(table)) {
            try {
                blockStates = (int) Files.readAllLines(table, StandardCharsets.UTF_8).stream()
                    .filter(l -> !l.isEmpty()).count();
            } catch (IOException e) {
                problems.add("block-state table unreadable: " + e.getMessage());
            }
        } else if (cubes > 0) {
            problems.add("block-state table missing (" + table.getFileName() + ")");
        }

        long read = 0; // the records themselves were read through the engine, and still are
        return new Report(regionFiles, cubeRegions, columnRegions, cubes, columns, stored, raw, read, blockStates,
            List.copyOf(problems));
    }

    /** Null when {@code blob} is empty or a well-formed SBC1 blob (incl. a readable entity section). */
    public static String checkBlob(byte[] blob) {
        if (blob == null || blob.length == 0) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(blob))) {
            if (in.readInt() != BLOB_MAGIC) {
                return "game blob has no SBC1 magic";
            }
            int n = in.readUnsignedShort();
            for (int i = 0; i < n; i++) {
                byte[] name = new byte[in.readUnsignedShort()];
                in.readFully(name);
                int len = in.readInt();
                if (len < 0 || len > blob.length) {
                    return "game blob section " + i + " has a bad length " + len;
                }
                byte[] data = new byte[len];
                in.readFully(data);
                if (FrozenEntitySectionCodec.SECTION.equals(new String(name, StandardCharsets.UTF_8))) {
                    try {
                        FrozenEntitySectionCodec.decode(data);
                    } catch (IOException e) {
                        return "entity section unreadable (" + e.getMessage() + ")";
                    }
                }
            }
            if (in.available() > 0) {
                return "game blob has " + in.available() + " trailing bytes";
            }
            return null;
        } catch (IOException e) {
            return "game blob truncated (" + e.getMessage() + ")";
        }
    }
}
