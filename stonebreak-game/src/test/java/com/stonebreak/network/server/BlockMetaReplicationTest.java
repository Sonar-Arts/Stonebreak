package com.stonebreak.network.server;

import com.openmason.engine.cenda.CendaKernels;
import com.stonebreak.util.BlockPos;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.ChestRegistry;
import com.openmason.engine.model.Facing;
import com.stonebreak.network.packet.handshake.WelcomeS2C;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.ContainerViewC2S;
import com.stonebreak.network.packet.player.PlayerPositionS2C;
import com.stonebreak.network.packet.world.BlockStateS2C;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Block meta over a real server and two TCP clients ({@link ServerHarness}): a facing the server sets and every
 * animation state it sets reach the OTHER client as whole raw states; a chest's lid follows its viewers - up when
 * Ann opens it, down when she closes it, and down when she disconnects with it open.
 */
@Timeout(value = 90, unit = TimeUnit.SECONDS)
@Tag("integration")
class BlockMetaReplicationTest {

    @TempDir
    Path home;

    @BeforeAll
    static void native_() {
        assumeTrue(CendaKernels.isAvailable(), "the world runs on the native engine");
    }

    /** Awaits a state echo at {@code p} carrying {@code key}={@code value} that arrives AFTER {@code seen} echoes. */
    private static BlockStateS2C echo(HarnessClient b, int seen, BlockPos p, String key, String value)
            throws InterruptedException {
        java.util.function.Predicate<BlockStateS2C> match = s -> s.x() == p.x() && s.y() == p.y() && s.z() == p.z()
                && value.equals(BlockMeta.get(s.state(), key));
        assertTrue(ServerHarness.await(() -> {
            java.util.List<BlockStateS2C> all = b.received(BlockStateS2C.class);
            return all.subList(Math.min(seen, all.size()), all.size()).stream().anyMatch(match);
        }, HarnessClient.PROMPT), "never saw " + key + "=" + value + " at " + p);
        java.util.List<BlockStateS2C> all = b.received(BlockStateS2C.class);
        return all.subList(seen, all.size()).stream().filter(match).reduce((x, y) -> y).orElseThrow();
    }

    private static int echoes(HarnessClient b) {
        return b.received(BlockStateS2C.class).size();
    }

    /** The server it is played on; the native one in {@link NativeBlockMetaTest}. */
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return ServerHarness.boot(home, world, limits);
    }

    RunningServer boot(Path home, String world) throws Exception {
        return boot(home, world, RunningServer.Limits.USUAL);
    }

    /** What only the Java server can be asked: who looks into the chest. */
    private static void assertViewers(int expected, RunningServer server, BlockPos chest) throws Exception {
        if (server instanceof ServerHarness java) {
            assertEquals(expected, (int) java.onTick(() -> java.ctx().world().getChestRegistry().viewerCount(chest)));
        }
    }

    /** The player puts a chest beside the spawn, looking along {@code yaw}. */
    private static BlockPos chestBeside(RunningServer server, HarnessClient who, String name, float yaw) throws Exception {
        server.give(name, "stonebreak:chest", 1);
        WelcomeS2C w = who.await(WelcomeS2C.class, HarnessClient.PROMPT).orElseThrow();
        return who.putBeside(w.spawnX(), w.spawnY(), w.spawnZ(), yaw, BlockType.CHEST);
    }

    @Test
    void facingAndTheChestLidReachTheOtherClient() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (RunningServer server = boot(home, "block-meta");
             HarnessClient ann = HarnessClient.join(server, "Ann");
             HarnessClient ben = HarnessClient.join(server, "Ben")) {
            int seen = echoes(ben);
            BlockPos chest = chestBeside(server, ann, "Ann", 0f); // looking along +X, so its front comes to look west
            BlockStateS2C placed = echo(ben, seen, chest, BlockMeta.FACING, "WEST");
            assertTrue(BlockMeta.payload(placed.state()).startsWith("chest:grid="), "the grid rides with the facing");

            seen = echoes(ben);
            assertTrue(ann.send(new ContainerViewC2S(chest.x(), chest.y(), chest.z(),
                    ContainerActionC2S.ContainerKind.CHEST, true)));
            BlockStateS2C open = echo(ben, seen, chest, BlockMeta.ANIM, ChestRegistry.LID_OPEN);
            assertEquals(Facing.WEST, BlockMeta.facing(open.state()), "a lid change keeps the facing");
            assertViewers(1, server, chest);

            seen = echoes(ben);
            assertTrue(ann.send(new ContainerViewC2S(chest.x(), chest.y(), chest.z(),
                    ContainerActionC2S.ContainerKind.CHEST, false)));
            echo(ben, seen, chest, BlockMeta.ANIM, ChestRegistry.LID_CLOSED);

            // Opened again, then Ann drops out with it open: the server lowers it for everyone.
            seen = echoes(ben);
            assertTrue(ann.send(new ContainerViewC2S(chest.x(), chest.y(), chest.z(),
                    ContainerActionC2S.ContainerKind.CHEST, true)));
            echo(ben, seen, chest, BlockMeta.ANIM, ChestRegistry.LID_OPEN);
            seen = echoes(ben);
            ann.close();
            echo(ben, seen, chest, BlockMeta.ANIM, ChestRegistry.LID_CLOSED);
            assertViewers(0, server, chest);
        }
    }

    @Test
    void aViewFromBeyondReachRaisesNothing() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (RunningServer server = boot(home, "block-meta-far");
             HarnessClient ann = HarnessClient.join(server, "Ann")) {
            BlockPos far = chestBeside(server, ann, "Ann", 0f);
            WelcomeS2C w = ann.await(WelcomeS2C.class, HarnessClient.PROMPT).orElseThrow();
            for (int walked = 10; walked <= 40; walked += 10) {
                ann.standAt(w.spawnX() - walked, w.spawnY(), w.spawnZ(), 0f);
                Thread.sleep(300); // as fast as a player may be
            }
            int seen = echoes(ann);
            assertTrue(ann.send(new ContainerViewC2S(far.x(), far.y(), far.z(),
                    ContainerActionC2S.ContainerKind.CHEST, true)));
            Thread.sleep(500);
            assertTrue(ann.received(PlayerPositionS2C.class).isEmpty(), "the walk was no faster than is allowed");
            assertTrue(ann.received(BlockStateS2C.class).stream().skip(seen)
                    .noneMatch(s -> ChestRegistry.LID_OPEN.equals(BlockMeta.get(s.state(), BlockMeta.ANIM))), "the lid stays down");
            assertViewers(0, server, far);

            // From beside it the same packet opens it.
            for (int walked = 30; walked >= 0; walked -= 10) {
                ann.standAt(w.spawnX() - walked, w.spawnY(), w.spawnZ(), 0f);
                Thread.sleep(300);
            }
            assertTrue(ann.send(new ContainerViewC2S(far.x(), far.y(), far.z(),
                    ContainerActionC2S.ContainerKind.CHEST, true)));
            echo(ann, seen, far, BlockMeta.ANIM, ChestRegistry.LID_OPEN);
        }
    }
}
