package com.stonebreak.world.generation.diffusion;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.TerrainModelAbi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The far terrain's calls into a world's generator ({@code sbg_far_land}): they wait for their tiles behind the cubes being made, the nearest first,
 * and stop waiting once {@link #close} was called, so that the LOD can end while the terrain, which a server may share, goes on.
 */
public final class FarLandCalls implements AutoCloseable {

    private final MemorySegment far;

    public FarLandCalls() {
        MemorySegment made = TerrainModelAbi.sbg_far_land_create();
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        far = made.reinterpret(Arena.ofAuto(), TerrainModelAbi::sbg_far_land_destroy);
    }

    /** {@code sbg_far_land*}, for the world's profiles ({@code sbg_daedalus_profiles}). */
    public MemorySegment handle() {
        return far;
    }

    /** Lets the far terrain's calls wait (again). */
    public void open() {
        TerrainModelAbi.sbg_far_land_open(far);
    }

    /** Fails the calls that wait for a tile and every later one, until {@link #open}. */
    @Override
    public void close() {
        TerrainModelAbi.sbg_far_land_close(far);
    }
}
