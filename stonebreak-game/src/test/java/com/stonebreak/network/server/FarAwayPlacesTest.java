package com.stonebreak.network.server;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.SnowLayerC2S;
import com.stonebreak.world.generation.NativeTerrain;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A guest may name any place in a packet. Where nothing is loaded the server has to answer without asking the land's
 * generator, which would make that land on the thread that ticks: some packets held the whole world still (#482).
 */
@Tag("data")
class FarAwayPlacesTest {

    private static final int PLACES = 60;

    @Test
    void packetsAboutLandThatIsNotLoadedDoNotHoldTheServer(@TempDir Path home) throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable() && NativeTerrain.isAvailable(), "worldgen natives");
        try (ServerHarness server = ServerHarness.boot(home, "far"); HarnessClient guest = HarnessClient.join(server, "Guest")) {
            guest.reportAtSpawn();
            int last = 0;
            long start = System.nanoTime();
            for (int i = 1; i <= PLACES; i++) {
                int x = i * 50_021, z = -i * 70_001;
                guest.send(new SnowLayerC2S(x, 70, z, (byte) 2, 0));
                guest.send(new BlockToggleC2S(x + 9_000, 70, z, 0));
                guest.send(new ContainerActionC2S(x, 70, z + 9_000, ContainerActionC2S.ContainerKind.CHEST, ContainerActionC2S.Region.PLAYER_HOTBAR,
                        (byte) 0, ContainerActionC2S.Region.NONE, (byte) -1, ContainerActionC2S.Action.TAKE_ALL, (short) 0, false, i));
                last = x + 18_000;
                guest.send(new BlockChangeC2S(last, 70, z, (short) BlockType.AIR.getId(), (short) 0));
            }
            int answered = last;
            boolean all = guest.await(BlockChangeS2C.class, b -> b.x() == answered, Duration.ofSeconds(120)).isPresent();
            long millis = (System.nanoTime() - start) / 1_000_000;
            System.out.println("[far] " + 4 * PLACES + " packets answered: " + all + " after " + millis + " ms");
            assertTrue(all && millis < 3_000, () -> "answered " + all + " after " + millis + " ms");
        }
    }
}
