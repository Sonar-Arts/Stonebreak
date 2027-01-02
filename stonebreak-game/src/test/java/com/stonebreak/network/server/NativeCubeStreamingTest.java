package com.stonebreak.network.server;

import com.openmason.engine.voxel.world.CubeStream;
import com.openmason.engine.voxel.world.LodPolicy;
import com.openmason.engine.voxel.world.StreamCenter;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ToolMiningRules;
import com.stonebreak.network.client.ClientCubeStreamer;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.CubeDataS2C;
import com.stonebreak.network.server.CubeStreamingIntegrationTest.Rig;
import com.stonebreak.world.World;
import com.stonebreak.world.fastlod.OctreeLod;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static com.stonebreak.network.server.CubeStreamingIntegrationTest.VIEW_CHUNKS;
import static com.stonebreak.network.server.CubeStreamingIntegrationTest.VIEW_VERTICAL;
import static com.stonebreak.network.server.CubeStreamingIntegrationTest.frameUntil;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * What {@link CubeStreamingIntegrationTest} checks, on the native server: the land comes to the Java client's world as the server has it, edits reach
 * everybody, lost records and diverged cubes are repaired. What the server has is read from the disk after it has stopped. Without a counterpart:
 * a write the server makes without telling anybody ({@code setBlockRaw}) and how many cubes it believes a client holds; neither can be had from outside.
 */
@Tag("integration")
@Tag("data")
@Timeout(value = 180, unit = TimeUnit.SECONDS)
class NativeCubeStreamingTest {

    @TempDir
    Path home;

    @BeforeEach
    void natives() {
        assumeTrue(CubeStream.isAvailable(), "cv_stream unavailable");
        assumeTrue(NativeTerrain.isAvailable(), "worldgen natives");
    }

    private static boolean ready(Rig rig) {
        return rig.world.isColumnReadyAt(rig.spawnX, rig.spawnZ);
    }

    /** Nothing on its way for a second. */
    private static void settle(List<Rig> rigs) throws InterruptedException {
        long[] quietSince = {System.nanoTime()}, seen = {-1};
        frameUntil(rigs, () -> {
            long now = 0;
            for (Rig r : rigs) now += r.streamer.cubesInstalled() + (r.streamer.queuedRecords() > 0 || !r.world.streamStats().workIdle() ? System.nanoTime() : 0);
            if (now != seen[0]) {
                seen[0] = now;
                quietSince[0] = System.nanoTime();
            }
            return System.nanoTime() - quietSince[0] > 1_000_000_000L;
        }, "everything to arrive");
    }

    private static void assertSaved(SavedWorld saved, Rig rig, String whose) throws InterruptedException {
        SavedWorld.Compared c = saved.compare(rig.world);
        System.out.println("compared with " + whose + "'s world: " + c.cubes() + " cubes (" + c.saved() + " of them in the store), " + c.cells() + " cells, "
                + c.states() + " states");
        assertEquals(List.of(), c.differences(), whose);
        assertTrue(c.cubes() > 50 && c.saved() > 0, "there was something to compare: " + c);
    }

    @Test
    void cubesStreamToTwoClientsAndEditsReplicate() throws Exception {
        try (NativeServer server = NativeServer.boot(home, "cubes");
             Rig ann = new Rig(server, "Ann"); Rig ben = new Rig(server, "Ben")) {
            List<Rig> both = List.of(ann, ben);
            frameUntil(both, () -> ready(ann) && ready(ben), "the spawn column READY on both clients");
            long x = ann.spawnX + 1, z = ann.spawnZ;
            long top = ann.world.topY(x, z);

            // Far above the surface: known air from the column record, no cube needed.
            long sky = Math.min(WorldConfiguration.MAX_Y - 1, top + 200);
            assertTrue(!ann.world.isLoaded(x, sky, z) && ann.world.isKnown(x, sky, z), "known air above the top");

            // A block placed on the ground, and the one under it broken.
            server.give("Ann", "stonebreak:cobblestone", 10);
            ann.net.send(new BlockChangeC2S((int) x, (int) top, (int) z, (short) BlockType.COBBLESTONE.getId(), (short) 0));
            frameUntil(both, () -> ann.world.getBlockAt(x, top, z) == BlockType.COBBLESTONE && ben.world.getBlockAt(x, top, z) == BlockType.COBBLESTONE,
                    "the placed block on both clients");
            long by = ann.world.topY(x, z + 1) - 1;
            BlockType ground = ann.world.getBlockAt(x, by, z + 1);
            ann.net.send(new BlockBreakStartC2S((int) x, (int) by, (int) z + 1));
            long done = System.nanoTime() + (long) (ToolMiningRules.breakSeconds(new ItemStack(BlockType.AIR.getId(), 0), ground) * 1e9);
            frameUntil(both, () -> System.nanoTime() > done, "the mining");
            ann.net.send(new BlockChangeC2S((int) x, (int) by, (int) z + 1, (short) 0, (short) ground.getId()));
            frameUntil(both, () -> ann.world.getBlockIdAt(x, by, z + 1) == 0 && ben.world.getBlockIdAt(x, by, z + 1) == 0, "the broken block on both clients");

            // Building in known air, above the column's top with no cube there: the server makes one, and the clients fetch it.
            long ay = top + 40;
            ann.net.standAt(ann.spawnX + 0.5, ay, z + 0.5, 0f);
            ann.net.send(new BlockChangeC2S((int) x, (int) ay, (int) z, (short) BlockType.COBBLESTONE.getId(), (short) 0));
            frameUntil(both, () -> ann.world.getBlockAt(x, ay, z) == BlockType.COBBLESTONE && ben.world.getBlockAt(x, ay, z) == BlockType.COBBLESTONE,
                    "the sky block on both clients");

            // A client's copy that differs (a lost packet) is repaired by the audit of its hashes, in a cube nobody has just edited.
            long ty = top - 40;
            int truth = ben.world.getBlockIdAt(x, ty, z);
            ann.world.setBlockAt(x, ty, z, truth == BlockType.GRAVEL.getId() ? BlockType.SAND : BlockType.GRAVEL, false);
            long auditAt = System.nanoTime() + 2_600_000_000L; // past the server's grace after sending it
            frameUntil(both, () -> System.nanoTime() > auditAt, "the audit grace");
            ann.streamer.sendAudit(ann.world, ann.net::send, -1);
            frameUntil(both, () -> ann.world.getBlockIdAt(x, ty, z) == truth, "the audit's answer");

            settle(both);
            assertEquals(server.players().stream().sorted().toList(), List.of("Ann", "Ben"));
            assertNull(server.failure());
            server.close();
            try (SavedWorld saved = new SavedWorld(home, "cubes")) {
                assertSaved(saved, ann, "Ann");
                assertSaved(saved, ben, "Ben");
                ben.world.setBlockAt(x, ty, z, BlockType.BRICKS_BLOCK, false);
                assertEquals(1, saved.compare(ben.world).differences().size(), "the comparison sees a single cell");
                assertEquals(saved.world.topY(x, z), ann.world.topY(x, z), "the column's top");
                List<String> names = saved.world.blockStates().names();
                assertEquals(names, ann.world.blockStates().names().subList(0, names.size()), "the names of the states, in the server's order");
            }
        }
    }

    /** As there: the record of a column a client has let go comes with the first cube that goes back into it. */
    @Test
    void columnRecordComesBackAfterTheClientDroppedIt() throws Exception {
        try (NativeServer server = NativeServer.boot(home, "record-drop"); Rig ann = new Rig(server, "Ann")) {
            List<Rig> one = List.of(ann);
            long x = ann.spawnX, z = ann.spawnZ;
            frameUntil(one, () -> ready(ann), "the spawn column READY");
            long top = ann.world.topY(x, z), lowY = top - 192;
            int surface = ann.world.getBlockIdAt(x, top - 1, z);
            List<StreamCenter> low = List.of(new StreamCenter(x, lowY, z, VIEW_CHUNKS * WorldConfiguration.CHUNK_SIZE, VIEW_VERTICAL, World.BAND_BELOW,
                    World.BAND_ABOVE));
            ann.net.standAt(x + 0.5, lowY, z + 0.5, 0f);
            ann.world.setStreamCenters(low);
            settle(one);
            dropEverything(ann, x >> 5, z >> 5);

            ClientCubeStreamer.setRecordScanForTests(false);
            try {
                ann.world.setStreamCenters(low);
                frameUntil(one, () -> ready(ann) && ann.world.topY(x, z) == top && ann.world.isLoaded(x, top - 1, z), "the column's real top and surface",
                        30_000_000_000L);
            } finally {
                ClientCubeStreamer.setRecordScanForTests(true);
            }
            assertEquals(surface, ann.world.getBlockIdAt(x, top - 1, z));
            assertNull(server.failure());
        }
    }

    /** As there: a cube without its column's record makes the client ask for the record. */
    @Test
    void clientAsksForTheRecordOfABareColumn() throws Exception {
        try (NativeServer server = NativeServer.boot(home, "bare-column"); Rig ann = new Rig(server, "Ann")) {
            List<Rig> one = List.of(ann);
            long x = ann.spawnX, z = ann.spawnZ, cx = x >> 5, cz = z >> 5;
            frameUntil(one, () -> ready(ann), "the spawn column READY");
            long top = ann.world.topY(x, z), cy = (top - 1) >> 5;
            CubeDataS2C.CubeRecord surface = ann.net.received(CubeDataS2C.class).stream().flatMap(d -> d.cubes().stream())
                    .filter(c -> c.cx() == cx && c.cy() == cy && c.cz() == cz).findFirst().orElseThrow();
            List<StreamCenter> view = ann.world.streamCenters();
            settle(one);
            dropEverything(ann, cx, cz);

            ann.streamer.accept(new CubeDataS2C(List.of(), List.of(surface)));
            ann.world.setStreamCenters(view);
            ann.frame();
            assertTrue(ann.world.voxels().topRange(cx, cz).known(), "the bare cube made the column known");
            assertEquals(1, ann.streamer.columnRecordsWanted(), "and the client noticed the record is missing");
            frameUntil(one, () -> ann.streamer.columnRecordsWanted() == 0 && ready(ann) && ann.world.topY(x, z) == top,
                    "the record asked for and the column whole again");
            assertTrue(ann.streamer.columnRecordsRecovered() >= 1);
            assertNull(server.failure());
        }
    }

    private static void dropEverything(Rig rig, long cx, long cz) throws InterruptedException {
        rig.world.setStreamCenters(List.of());
        frameUntil(List.of(rig), () -> rig.world.getLoadedCubeCount() == 0 && !rig.world.voxels().topRange(cx, cz).known(), "the client dropping everything");
        long told = System.nanoTime() + 500_000_000L; // what it unloaded goes out with the next client ticks
        frameUntil(List.of(rig), () -> System.nanoTime() > told, "the server hearing of it");
    }

    @Test
    void viewerAboveTheWorldStillLoadsTheSurfaceBand() throws Exception {
        long highY = WorldConfiguration.MAX_Y + 360;
        try (NativeServer server = NativeServer.boot(home, "above-world")) {
            server.ask("cheats on", "Cheats are on."::equals); // he may climb as fast as he likes
            try (Rig ann = new Rig(HarnessClient.join(server, "Ann"), highY)) {
                ann.net.standAt(ann.spawnX + 0.5, highY, ann.spawnZ + 0.5, 0f);
                frameUntil(List.of(ann), () -> ready(ann), "the spawn column READY for a viewer at y " + highY);
                String line = server.ask("list", l -> l.startsWith("Ann  at "));
                assertTrue(line.contains(" " + highY + " "), "the server took the report from above the world: " + line);
                assertNull(server.failure());
            }
        }
    }

    /** As there: what a client saw of a remote server's land it still has in a later session, before a cube arrives. */
    @Test
    void theFarTerrainOfARemoteClient() throws Exception {
        Path lodDir = home.resolve("remote-lod");
        LodPolicy policy = OctreeLod.policy(48, 400, 0);
        try (NativeServer server = NativeServer.boot(home.resolve("world"), "far"); Rig ann = new Rig(server, "Ann")) {
            OctreeLod lod = OctreeLod.create(ann.world, null, lodDir);
            ann.world.attachOctreeLod(lod);
            Set<List<Long>> drawn = new HashSet<>();
            OctreeLod.NodeSink sink = CubeStreamingIntegrationTest.footprints(drawn);
            frameUntil(List.of(ann), () -> {
                lod.tick(ann.spawnX, ann.spawnY, ann.spawnZ, policy, 0, sink);
                return ready(ann) && ann.world.streamStats().workIdle() && lod.isSettled();
            }, "the far terrain around the client's cubes");
            assertTrue(lod.stats().gridsSampledTotal() > 0, "land the server never sent");
            CubeStreamingIntegrationTest.assertCovered(ann, drawn);
            assertTrue(lod.stats().nodesSavedTotal() > 0, "what it saw is kept");
            assertNull(server.failure());
        }
        assertTrue(Files.size(lodDir.resolve("explored.bin")) < 1024, "one bit per column seen");
    }
}
