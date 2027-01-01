package com.stonebreak.world.save.io;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.world.save.serialization.SavedMemory;

import java.io.IOException;
import java.nio.file.Path;

/** The one way save files reach disk ({@code sbg_file_replace}): readers see either the old file or the new one, never a torn write. */
public final class AtomicFiles {

    private AtomicFiles() {
    }

    public static void write(Path target, byte[] payload) throws IOException {
        write(target, payload, false);
    }

    /** {@link #write} that is also there after a power cut, which leaves the old or the new file, never an empty one. */
    public static void writeDurable(Path target, byte[] payload) throws IOException {
        write(target, payload, true);
    }

    private static void write(Path target, byte[] payload, boolean durable) throws IOException {
        try (Scratch s = Scratch.open()) {
            if (SavesAbi.sbg_file_replace(s.of(target.toString()), SavedMemory.bytes(s, payload), payload.length, durable ? 1 : 0) < 0) {
                throw new IOException(GameLibrary.error());
            }
        }
    }
}
