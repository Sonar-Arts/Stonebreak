package com.stonebreak.frozen;


import java.util.concurrent.CompletableFuture;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * One tile asked of the terrain pipeline: {@code world} = the handshake world ({@code FrozenDaedalusScale.worldIndex}), lower
 * {@code priority} first. Completing {@code future} from outside withdraws the request before its build starts.
 */
public record FrozenTileRequest(long seed, int tileX, int tileZ, int lod, int priority, int world,
                   CompletableFuture<FrozenTile> future) {

    @Override
    public String toString() {
        return "tile (" + tileX + "," + tileZ + ") lod " + lod + " seed " + seed + " world " + world;
    }
}
