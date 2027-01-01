package com.stonebreak.mobs.sbe;

import com.stonebreak.abi.FiguresAbi.sbg_matrix;
import com.stonebreak.abi.Scratch;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/** JOML's matrices in the memory of a call: 16 floats by columns. */
public final class NativeMatrices {

    private static final ValueLayout.OfFloat F = ValueLayout.JAVA_FLOAT;

    private NativeMatrices() {
    }

    /** {@code NULL} for null. */
    public static MemorySegment of(Scratch s, Matrix4fc m) {
        if (m == null) return MemorySegment.NULL;
        MemorySegment to = s.bytes(64);
        write(to, m);
        return to;
    }

    /** An {@code sbg_matrix}: with what the matrix knows of itself, which decides how it is inverted. */
    public static MemorySegment known(Scratch s, Matrix4fc m) {
        MemorySegment to = s.bytes(sbg_matrix.BYTES);
        write(to, m);
        sbg_matrix.set_known(to, m.properties());
        return to;
    }

    private static void write(MemorySegment to, Matrix4fc m) {
        to.set(F, 0, m.m00()); to.set(F, 4, m.m01()); to.set(F, 8, m.m02()); to.set(F, 12, m.m03());
        to.set(F, 16, m.m10()); to.set(F, 20, m.m11()); to.set(F, 24, m.m12()); to.set(F, 28, m.m13());
        to.set(F, 32, m.m20()); to.set(F, 36, m.m21()); to.set(F, 40, m.m22()); to.set(F, 44, m.m23());
        to.set(F, 48, m.m30()); to.set(F, 52, m.m31()); to.set(F, 56, m.m32()); to.set(F, 60, m.m33());
    }

    /** The matrix at {@code offset}. */
    public static Matrix4f read(MemorySegment from, long offset, Matrix4f dest) {
        return dest.set(from.get(F, offset), from.get(F, offset + 4), from.get(F, offset + 8), from.get(F, offset + 12),
            from.get(F, offset + 16), from.get(F, offset + 20), from.get(F, offset + 24), from.get(F, offset + 28),
            from.get(F, offset + 32), from.get(F, offset + 36), from.get(F, offset + 40), from.get(F, offset + 44),
            from.get(F, offset + 48), from.get(F, offset + 52), from.get(F, offset + 56), from.get(F, offset + 60));
    }
}
