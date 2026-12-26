package com.stonebreak.network.server.handlers;

import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.server.ServerConnection;
import com.stonebreak.mobs.cow.Cow;
import com.stonebreak.network.EntityStream;
import com.stonebreak.network.EntityStream.Kind;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Interest math for per-player entity replication: Chebyshev chunk-radius membership,
 * matching the view shape chunk streaming uses. The enter radius is the player's view
 * distance; the exit radius adds two chunks of hysteresis.
 */
class EntityInterestTest {

    private static List<EntityStream.Event> seen(ServerPlayer sp) {
        ArgumentCaptor<Packet> captor = ArgumentCaptor.forClass(Packet.class);
        verify(sp.connection(), atLeast(0)).send(captor.capture(), anyBoolean());
        return EntityStream.read(captor.getAllValues());
    }

    private static ServerPlayer player(ServerWorldContext ctx, double x, double z, int radiusChunks) {
        ServerPlayer sp = new ServerPlayer(mock(ServerConnection.class), 1);
        sp.markHandshakeDone();
        sp.setViewDistanceChunks(radiusChunks);
        sp.updateState(x, 64, z, 0f, 0f);
        when(ctx.players()).thenReturn(List.of(sp));
        return sp;
    }

    /** Whether a player at (px, pz) is told of an entity that appears at (ex, ez). */
    private static boolean withinChunkRadius(double ex, double ez, double px, double pz, int radiusChunks) {
        ServerWorldContext ctx = mock(ServerWorldContext.class);
        ServerPlayer sp = player(ctx, px, pz, radiusChunks);
        assertEquals(radiusChunks, sp.viewDistanceChunks(), "the view distance under test is a legal one");
        new ServerEntityHandler().onEntitySpawned(new Cow(mock(World.class), new Vector3d(ex, 64, ez)), ctx);
        return !seen(sp).isEmpty();
    }

    @Test
    void sameChunkIsAlwaysWithinAnyRadius() {
        assertTrue(withinChunkRadius(5f, 5f, 12f, 12f, MIN_VIEW));
    }

    @Test
    void chebyshevShapeUsesMaxAxisNotEuclidean() {
        // Player chunk (0,0); entity chunk (5,5): Chebyshev distance 5 (Euclidean ~7.1).
        assertTrue(withinChunkRadius(5 * 16f, 5 * 16f, 0f, 0f, 5));
        assertFalse(withinChunkRadius(5 * 16f, 5 * 16f, 0f, 0f, 4));
    }

    @Test
    void boundaryIsInclusive() {
        // Entity exactly `radius` chunks away is IN interest.
        assertTrue(withinChunkRadius(8 * 16f, 0f, 0f, 0f, 8));
        assertFalse(withinChunkRadius(9 * 16f, 0f, 0f, 0f, 8));
    }

    @Test
    void negativeCoordinatesFloorToTheCorrectChunk() {
        // x = -0.5 is chunk -1, not chunk 0 (floorDiv semantics): from chunk MIN_VIEW - 1 it is
        // MIN_VIEW chunks away, from the next chunk one more.
        assertTrue(withinChunkRadius(-0.5f, -0.5f, (MIN_VIEW - 1) * 16f + 0.5f, -8f, MIN_VIEW));
        assertFalse(withinChunkRadius(-0.5f, 0f, MIN_VIEW * 16f + 0.5f, 0f, MIN_VIEW));
        assertTrue(withinChunkRadius(0.5f, 0f, MIN_VIEW * 16f + 0.5f, 0f, MIN_VIEW));
    }

    @Test
    void positionsWithinTheSameChunkDoNotChangeDistance() {
        // Anywhere inside chunk 5 vs anywhere inside chunk 0 is always distance 5.
        assertTrue(withinChunkRadius(80.1f, 0f, 15.9f, 0f, 5));
        assertFalse(withinChunkRadius(95.9f, 0f, 0.1f, 0f, 4));
    }

    @Test
    void exitHysteresisRadiusIsWiderThanEnter() {
        int view = 8;
        ServerWorldContext ctx = mock(ServerWorldContext.class);
        ServerPlayer sp = player(ctx, 0, 0, view);
        ServerEntityHandler handler = new ServerEntityHandler();
        Cow cow = new Cow(mock(World.class), new Vector3d(view * 16, 64, 0));
        handler.onEntitySpawned(cow, ctx);
        for (int past = 1; past <= 3; past++) { // chunks past the enter radius
            cow.setPosition((view + past) * 16f, 64f, 0f);
            handler.tick(ctx);
            handler.tick(ctx); // the crossing is judged on the next pass
            boolean gone = seen(sp).stream().anyMatch(e -> e.kind() == Kind.DESPAWN);
            assertEquals(past == 3, gone, past + " chunks past the view distance");
        }
    }

    /** The smallest view distance a player can have. */
    private static final int MIN_VIEW = smallestView();

    private static int smallestView() {
        ServerPlayer sp = new ServerPlayer(mock(ServerConnection.class), 1);
        sp.setViewDistanceChunks(0);
        return sp.viewDistanceChunks();
    }
}
