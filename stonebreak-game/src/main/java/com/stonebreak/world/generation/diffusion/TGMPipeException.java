package com.stonebreak.world.generation.diffusion;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.TerrainModelAbi;

/**
 * TGMPipe could not produce a tile: it failed to start, crashed past its restart
 * budget, or reported an error for the tile. Deliberately unchecked and never caught on the
 * production chunk-generation path — there is no fallback to noise generation; a chunk that
 * cannot get its tile must fail loudly, not silently substitute different terrain.
 */
public class TGMPipeException extends RuntimeException {
    public TGMPipeException(String message) {
        super(message);
    }

    public TGMPipeException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * {@code result} of a call into libstonebreak that waits for tiles ({@code stonebreak/terrain_model.h}), unless it failed.
     *
     * @throws TGMPipeException              when there is no tile
     * @throws TileRequestCancelledException when nobody wants it any more
     * @throws IllegalStateException         when the call itself was wrong
     */
    public static int check(int result) {
        if (result >= 0 || result == GameAbi.SBG_NONE) return result;
        String why = GameLibrary.error();
        throw result == TerrainModelAbi.SBG_TILE_CANCELLED ? new TileRequestCancelledException(why)
            : result == TerrainModelAbi.SBG_TILE_FAILED ? new TGMPipeException(why) : new IllegalStateException(why);
    }
}
