package com.stonebreak.world.generation.diffusion;

import com.stonebreak.world.generation.NativeCubeGenerator;
import com.stonebreak.world.generation.diffusion.tgmpipe.TGMPipe;

import java.util.concurrent.CompletableFuture;

/**
 * Column profiles as the far terrain asks for them. Its workers call the native generator, whose profile upcalls run on the
 * same threads: here they take the priority of their distance ({@link TGMPipe#lodPriority}) - nearest first, after the
 * chunks being generated - and stop waiting for tiles once {@link #close} was called, so that the LOD can end while the
 * terrain, which a server may share, goes on. Everybody else's calls pass through.
 */
public final class FarLandCalls implements AutoCloseable {

    private volatile CompletableFuture<Void> closed = new CompletableFuture<>();

    /** Lets the far terrain's calls wait (again). */
    public void open() {
        closed = new CompletableFuture<>();
    }

    /** Fails the calls that wait for a tile and every later one, until {@link #open}. */
    @Override
    public void close() {
        closed.completeExceptionally(new TileRequestCancelledException("the far terrain is closed"));
    }

    public NativeCubeGenerator.ColumnProfiles profiles(NativeCubeGenerator.ColumnProfiles of) {
        return new NativeCubeGenerator.ColumnProfiles() {
            @Override
            public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof, byte[] biome,
                                byte[] riverFlow, short[] carve) {
                throw new UnsupportedOperationException("asked for with surface channels");
            }

            @Override
            public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof, byte[] biome,
                                byte[] riverFlow, short[] carve, byte[] surface) {
                int distance = NativeCubeGenerator.lodDistance();
                if (distance < 0) {
                    return of.fill(cx, cz, height, water, riverFloor, riverRoof, biome, riverFlow, carve, surface);
                }
                return DiffusionTileCache.deferred(TGMPipe.lodPriority(distance), closed,
                    () -> of.fill(cx, cz, height, water, riverFloor, riverRoof, biome, riverFlow, carve, surface));
            }
        };
    }
}
