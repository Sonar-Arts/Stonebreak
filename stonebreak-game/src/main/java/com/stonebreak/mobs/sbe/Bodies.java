package com.stonebreak.mobs.sbe;

import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.GameLibrary;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/** The {@code sbg_body} handles of this side. */
public final class Bodies {

    private Bodies() {
    }

    /** {@code made}, which goes with the segment returned. @throws IllegalStateException with the reason when it is NULL */
    public static MemorySegment owned(MemorySegment made) {
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        return made.reinterpret(Arena.ofAuto(), FiguresAbi::sbg_body_destroy);
    }

    /** Somewhere for the weights of a body's shape keys, or null when it has none. */
    public static float[] morphRoom(MemorySegment body) {
        int channels = GameLibrary.check(FiguresAbi.sbg_body_morphs(body, MemorySegment.NULL, 0));
        return channels > 0 ? new float[channels] : null;
    }

    /** What the last pose makes of them; {@code to} may be null. */
    public static void morphs(MemorySegment body, float[] to) {
        if (to == null) return;
        try (com.stonebreak.abi.Scratch s = com.stonebreak.abi.Scratch.open()) {
            MemorySegment weights = s.bytes(4L * to.length);
            GameLibrary.check(FiguresAbi.sbg_body_morphs(body, weights, to.length));
            MemorySegment.copy(weights, java.lang.foreign.ValueLayout.JAVA_FLOAT, 0, to, 0, to.length);
        }
    }
}
