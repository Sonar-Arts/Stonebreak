package com.stonebreak.frozen;

import java.util.Random;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
final class FrozenTreeRandom {

    private FrozenTreeRandom() {}

    /**
     * Build a deterministic Random for a tree placed at the given world coordinates. The
     * {@code tag} differentiates seeds across tree types so a regular and an elm tree at the
     * same column don't collapse onto identical variant choices.
     */
    static Random forPosition(int worldX, int worldY, int worldZ, long tag) {
        long seed = ((long) worldX * 341873128712L)
                  ^ ((long) worldZ * 132897987541L)
                  ^ ((long) worldY * 2685821657736338717L)
                  ^ tag
                  ^ 0x9E3779B97F4A7C15L;
        return new Random(seed);
    }
}
