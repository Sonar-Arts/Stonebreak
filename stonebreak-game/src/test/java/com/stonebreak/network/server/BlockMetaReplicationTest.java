package com.stonebreak.network.server;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.ChestRegistry;
import com.openmason.engine.model.Facing;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.ContainerViewC2S;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.world.World;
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

    @Test
    void facingAndTheChestLidReachTheOtherClient() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (ServerHarness server = ServerHarness.boot(home, "block-meta");
             HarnessClient ann = HarnessClient.join(server, "Ann");
             HarnessClient ben = HarnessClient.join(server, "Ben")) {
            ann.reportAtSpawn();
            assertTrue(ServerHarness.await(() -> {
                try {
                    return server.player("Ann").lastStateNs() != 0L;
                } catch (Exception e) {
                    return false;
                }
            }, HarnessClient.PROMPT), "the server has Ann's position");
            ServerPlayer annOnServer = server.player("Ann");
            BlockPos chest = new BlockPos((int) Math.floor(annOnServer.x()) + 1, (int) Math.floor(annOnServer.y()),
                    (int) Math.floor(annOnServer.z()));

            int seen = echoes(ben);
            assertTrue(server.onTick(() -> {
                World w = server.ctx().world();
                if (!w.setBlockAt(chest.x(), chest.y(), chest.z(), BlockType.CHEST)) return false;
                w.getChestRegistry().onBlockPlaced(w, chest.x(), chest.y(), chest.z());
                w.setBlockFacing(chest.x(), chest.y(), chest.z(), Facing.WEST);
                return true;
            }), "the server placed the chest");
            BlockStateS2C placed = echo(ben, seen, chest, BlockMeta.FACING, "WEST");
            assertTrue(BlockMeta.payload(placed.state()).startsWith("chest:grid="), "the grid rides with the facing");

            seen = echoes(ben);
            assertTrue(ann.send(new ContainerViewC2S(chest.x(), chest.y(), chest.z(),
                    ContainerActionC2S.ContainerKind.CHEST, true)));
            BlockStateS2C open = echo(ben, seen, chest, BlockMeta.ANIM, ChestRegistry.LID_OPEN);
            assertEquals(Facing.WEST, BlockMeta.facing(open.state()), "a lid change keeps the facing");
            assertEquals(1, (int) server.onTick(() -> server.ctx().world().getChestRegistry().viewerCount(chest)));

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
            assertEquals(0, (int) server.onTick(() -> server.ctx().world().getChestRegistry().viewerCount(chest)));
        }
    }

    @Test
    void aViewFromBeyondReachRaisesNothing() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (ServerHarness server = ServerHarness.boot(home, "block-meta-far");
             HarnessClient ann = HarnessClient.join(server, "Ann")) {
            ann.reportAtSpawn();
            assertTrue(ServerHarness.await(() -> {
                try {
                    return server.player("Ann").lastStateNs() != 0L;
                } catch (Exception e) {
                    return false;
                }
            }, HarnessClient.PROMPT));
            ServerPlayer annOnServer = server.player("Ann");
            BlockPos far = new BlockPos((int) Math.floor(annOnServer.x()) + 40, (int) Math.floor(annOnServer.y()),
                    (int) Math.floor(annOnServer.z()));
            assertTrue(server.onTick(() -> {
                World w = server.ctx().world();
                if (!w.setBlockAt(far.x(), far.y(), far.z(), BlockType.CHEST)) return false;
                w.getChestRegistry().onBlockPlaced(w, far.x(), far.y(), far.z());
                return true;
            }));
            assertTrue(ann.send(new ContainerViewC2S(far.x(), far.y(), far.z(),
                    ContainerActionC2S.ContainerKind.CHEST, true)));
            Thread.sleep(300);
            assertEquals(0, (int) server.onTick(() -> server.ctx().world().getChestRegistry().viewerCount(far)));
        }
    }
}
