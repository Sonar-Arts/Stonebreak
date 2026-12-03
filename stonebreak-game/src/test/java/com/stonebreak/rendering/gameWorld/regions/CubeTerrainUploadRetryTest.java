package com.stonebreak.rendering.gameWorld.regions;

import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStream;
import com.openmason.engine.voxel.world.CubeWorld;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The failed-upload bookkeeping of {@link CubeTerrain} (2026-12-03): a cube whose mesh could not be uploaded is
 * asked for again after a backoff that doubles per failure, a successful upload clears it, and a cube the stream
 * no longer has is forgotten. GL-free: the uploads themselves are not part of it.
 */
class CubeTerrainUploadRetryTest {

    private static final CubePos POS = new CubePos(3, 1, -2);
    private static final long T0 = 1_000_000_000L;

    @Test
    void aSuccessfulUploadClearsTheRetry() {
        CubeTerrain terrain = new CubeTerrain();
        terrain.noteUpload(POS, true, T0);
        assertEquals(1, terrain.failedUploadCount());
        terrain.noteUpload(POS, false, T0 + 1);
        assertEquals(0, terrain.failedUploadCount());
    }

    @Test
    void retriesWaitForTheBackoffAndForgetCubesTheStreamDoesNotHave() {
        assumeTrue(CubeStream.isAvailable(), "cv_stream unavailable");
        try (CubeWorld world = CubeWorld.create(-384, 640, 0, null);
             CubeStream stream = CubeStream.createRemote(world, 1, CubeStream.MESH_SMOOTH_LIGHTING)) {
            CubeTerrain terrain = new CubeTerrain();
            terrain.noteUpload(POS, true, T0);
            terrain.noteUpload(POS, true, T0);   // second failure: the backoff doubles

            terrain.retryDue(stream, T0 + CubeTerrain.RETRY_FIRST_NS + 1);
            assertEquals(1, terrain.failedUploadCount(), "not due before the doubled backoff");

            // Due: the stream is asked; it holds no such cube, so there is nothing left to retry.
            terrain.retryDue(stream, T0 + 2 * CubeTerrain.RETRY_FIRST_NS + 1);
            assertEquals(0, terrain.failedUploadCount());
        }
    }

    @Test
    void withoutAStreamEveryRetryIsDropped() {
        CubeTerrain terrain = new CubeTerrain();
        terrain.noteUpload(POS, true, T0);
        terrain.retryDue(null, T0);
        assertEquals(0, terrain.failedUploadCount());
    }
}
