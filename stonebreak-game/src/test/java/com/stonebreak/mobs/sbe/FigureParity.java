package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.format.ModelFiles;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.foreign.MemorySegment;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What the parity tests of libstonebreak's figures share: models as the engine's Java loads them by itself, and poses compared bit by bit. */
public final class FigureParity {

    private static final Map<String, EntityAsset> JAVA = new ConcurrentHashMap<>();

    private FigureParity() {
    }

    /** The file at {@code path} without libstonebreak: read and decoded by the formats module and the engine. */
    public static EntityAsset byJava(String path) {
        return JAVA.computeIfAbsent(path, p -> {
            try (InputStream in = GameAssets.open(p)) {
                return EntityModelLoader.build(ModelFiles.read(p, in.readAllBytes()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    public static void samePose(JointPalette expected, JointPalette actual, String where) {
        assertEquals(expected.count(), actual.count(), where);
        same(expected.nativeSkin(), actual.nativeSkin(), 64L * expected.count(), where + ", skin");
        same(expected.nativeWorld(), actual.nativeWorld(), 64L * expected.count(), where + ", world");
    }

    private static void same(MemorySegment expected, MemorySegment actual, long bytes, String where) {
        long at = MemorySegment.mismatch(expected, 0, bytes, actual, 0, bytes);
        if (at < 0) return;
        long f = at & ~3L;
        throw new AssertionError(where + ": joint " + at / 64 + ", number " + f % 64 / 4 + " is " + actual.get(java.lang.foreign.ValueLayout.JAVA_FLOAT, f)
            + " and was " + expected.get(java.lang.foreign.ValueLayout.JAVA_FLOAT, f));
    }

    public static void same(float expected, float actual, String where) {
        assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual), () -> where + ": " + actual + " and was " + expected);
    }
}
