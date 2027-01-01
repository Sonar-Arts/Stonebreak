package com.stonebreak.mobs.entities.runes;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ThingsAbi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.ToIntFunction;

/** Lends libstonebreak what is solid here ({@code sbg_solid_fn}) for one call, on the calling thread. */
final class Ground {

    private static final ThreadLocal<Ground> NOW = new ThreadLocal<>();
    private static final MemorySegment ASK = ThingsAbi.sbg_solid_fn.pointer((user, x, y, z) -> {
        Ground now = NOW.get();
        try {
            return now.solid.at(x, y, z) ? 1 : 0;
        } catch (RuntimeException e) {
            now.failure = e;
            return GameAbi.SBG_ERROR;
        }
    }, Arena.global());

    private final LightOrbFollow.Solid solid;
    private RuntimeException failure;

    private Ground(LightOrbFollow.Solid solid) {
        this.solid = solid;
    }

    /** What {@code solid} throws is thrown again when the call is back; null: nothing is. */
    static void lend(LightOrbFollow.Solid solid, ToIntFunction<MemorySegment> call) {
        if (solid == null) {
            GameLibrary.check(call.applyAsInt(MemorySegment.NULL));
            return;
        }
        Ground before = NOW.get(), now = new Ground(solid);
        NOW.set(now);
        int result;
        try {
            result = call.applyAsInt(ASK);
        } finally {
            NOW.set(before);
        }
        if (now.failure != null) throw now.failure;
        GameLibrary.check(result);
    }
}
