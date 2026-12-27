package com.stonebreak.network.server;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.network.packet.chat.ChatMessageS2C;
import com.stonebreak.network.packet.player.PlayerSleepS2C;
import com.stonebreak.network.packet.player.PlayerStateC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.TimeSyncS2C;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The bed end to end, over a real server and TCP clients ({@link ServerHarness}): the shipped SBO is the block the
 * rules expect, right-clicking it (the block-toggle intent) by day is refused, one of two players asleep leaves the
 * night alone, and both asleep moves the server's clock to the next morning, which every client is told at once.
 */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@Tag("integration")
class BedSleepIntegrationTest {

    private static final long DAY = 5;

    @TempDir
    Path home;

    @BeforeAll
    static void native_() {
        assumeTrue(CendaKernels.isAvailable(), "the world runs on the native engine");
    }

    @Test
    void theShippedBedIsAWalkThroughFacingBlock() {
        assertNotNull(BlockType.BED, "sbo/blocks/SB_Bed.sbo registers stonebreak:bed");
        assertEquals(71, BlockType.BED.getId());
        assertFalse(BlockType.BED.isSolid(), "walk-through, like the bedroll");
        assertTrue(SboFacing.enabled(BlockType.BED), "its foot turns toward the placer");
    }

    /** Waits until the server has {@code name}'s position, and answers its record. */
    private static ServerPlayer settled(ServerHarness server, String name) throws Exception {
        assertTrue(ServerHarness.await(() -> {
            try {
                return server.player(name).lastStateNs() != 0L;
            } catch (Exception e) {
                return false;
            }
        }, HarnessClient.PROMPT), "the server has " + name + "'s position");
        return server.player(name);
    }

    /** A bed one block from {@code sp}, and the server's clock at {@code tickOfDay} of {@link #DAY}. */
    private static BlockPos bedBeside(ServerHarness server, ServerPlayer sp, long tickOfDay) throws Exception {
        BlockPos bed = new BlockPos((int) Math.floor(sp.x()) + 1, (int) Math.floor(sp.y()), (int) Math.floor(sp.z()));
        assertTrue(server.onTick(() -> {
            World w = server.ctx().world();
            server.ctx().serverLevel().timeOfDay().setTicks(DAY * TimeOfDay.TICKS_PER_DAY + tickOfDay);
            return w.setBlockAt(bed.x(), bed.y(), bed.z(), BlockType.BED);
        }), "the server placed the bed");
        return bed;
    }

    private static long serverTime(ServerHarness server) throws Exception {
        return server.onTick(() -> server.ctx().serverLevel().timeOfDay().getTotalTicks());
    }

    /** What a real client does when it hears it is asleep: step into the bed's cell and report from there. */
    private static void lieIn(HarnessClient client, BlockPos bed) {
        assertTrue(client.send(new PlayerStateC2S(bed.x() + 0.5, bed.y(), bed.z() + 0.5, 0f, 0f,
                (short) PlayerStateFlags.ON_GROUND)));
    }

    private static boolean told(HarnessClient client, String text) throws InterruptedException {
        return client.await(ChatMessageS2C.class, m -> m.text().contains(text), HarnessClient.PROMPT).isPresent();
    }

    @Test
    void aBedIsRefusedByDay() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (ServerHarness server = ServerHarness.boot(home, "bed-day");
             HarnessClient ann = HarnessClient.join(server, "Ann")) {
            ann.reportAtSpawn();
            BlockPos bed = bedBeside(server, settled(server, "Ann"), TimeOfDay.NOON);
            assertTrue(ann.send(new BlockToggleC2S(bed.x(), bed.y(), bed.z())));
            assertTrue(told(ann, "only sleep at night"));
            assertEquals(DAY, serverTime(server) / TimeOfDay.TICKS_PER_DAY, "the day did not move");
        }
    }

    @Test
    @Tag("slow")
    void theNightPassesOnlyWhenEveryPlayerSleeps() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (ServerHarness server = ServerHarness.boot(home, "bed-night");
             HarnessClient ann = HarnessClient.join(server, "Ann");
             HarnessClient ben = HarnessClient.join(server, "Ben")) {
            ann.reportAtSpawn();
            ben.reportAtSpawn();
            ServerPlayer annOnServer = settled(server, "Ann");
            settled(server, "Ben");
            BlockPos bed = bedBeside(server, annOnServer, TimeOfDay.MIDNIGHT);

            // Ann alone: announced to both, and the night stays (well past the fall-asleep delay).
            assertTrue(ann.send(new BlockToggleC2S(bed.x(), bed.y(), bed.z())));
            assertTrue(told(ben, "Ann is sleeping (1/2)"));
            // Every client learns whose body lies in which bed, turned to the bed's facing (none set: its front, 0).
            PlayerSleepS2C asleep = ben.await(PlayerSleepS2C.class, PlayerSleepS2C::sleeping, HarnessClient.PROMPT)
                    .orElseThrow(() -> new AssertionError("Ben never heard Ann lie down"));
            assertEquals(server.player("Ann").playerId(), asleep.playerId());
            assertEquals(bed, new BlockPos(asleep.bedX(), asleep.bedY(), asleep.bedZ()));
            assertEquals(0f, asleep.yaw());
            lieIn(ann, bed);
            Thread.sleep(SleepCoordinator.FALL_ASLEEP_TICKS * 50L + 1500);
            long waiting = serverTime(server);
            assertEquals(DAY, waiting / TimeOfDay.TICKS_PER_DAY, "one of two asleep keeps the night");
            assertTrue(SleepCoordinator.canSleepAt(waiting % TimeOfDay.TICKS_PER_DAY));

            // Ben too: the clock jumps to dawn of the next day, and both clients hear it without waiting
            // for the periodic sample.
            long morning = (DAY + 1) * TimeOfDay.TICKS_PER_DAY;
            assertTrue(ben.send(new BlockToggleC2S(bed.x(), bed.y(), bed.z())));
            assertTrue(told(ann, "Ben is sleeping (2/2)"));
            lieIn(ben, bed);
            for (HarnessClient client : new HarnessClient[]{ann, ben}) {
                assertTrue(client.await(TimeSyncS2C.class,
                        t -> t.worldTimeTicks() >= morning && t.worldTimeTicks() < morning + TimeOfDay.SUNRISE,
                        HarnessClient.PROMPT).isPresent(), "the morning reaches every client");
                assertTrue(told(client, "Good morning"));
            }
            int annId = server.player("Ann").playerId();
            assertTrue(ben.await(PlayerSleepS2C.class, s -> !s.sleeping() && s.playerId() == annId,
                    HarnessClient.PROMPT).isPresent(), "morning stands every body up");
            long now = serverTime(server);
            assertEquals(DAY + 1, now / TimeOfDay.TICKS_PER_DAY, "sleeping advanced the day");
            assertTrue(now % TimeOfDay.TICKS_PER_DAY < TimeOfDay.SUNRISE, "and it is dawn");

            // Nobody is left asleep: by day the bed refuses again.
            assertTrue(ann.send(new BlockToggleC2S(bed.x(), bed.y(), bed.z())));
            assertTrue(told(ann, "only sleep at night"));
        }
    }
}
