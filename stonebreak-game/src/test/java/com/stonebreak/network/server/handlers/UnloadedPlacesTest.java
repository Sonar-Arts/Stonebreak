package com.stonebreak.network.server.handlers;

import com.openmason.engine.net.ConnectionRegistry;
import com.openmason.engine.net.ServerConnection;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.SnowLayerC2S;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.world.World;
import com.stonebreak.world.SnowLayerManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What a client says about a place that is not loaded is answered as air, without {@link World#getBlockAt}: that one asks
 * the land's generator there, on the thread that ticks (#482). With a real generator: {@code FarAwayPlacesTest}.
 */
class UnloadedPlacesTest {

    private static final int X = 1_000_000, Y = 70, Z = -2_000_000;

    private final World world = mock(World.class);
    private final ServerWorldContext ctx = new ServerWorldContext(mock(ConnectionRegistry.class));
    private final ServerBlockHandler blocks = new ServerBlockHandler(new ServerChunkHandler());
    private ServerPlayer guest;

    @BeforeEach
    void nothingIsLoaded() {
        when(world.isUnloaded(anyLong(), anyLong(), anyLong())).thenReturn(true);
        when(world.getBlockAt(anyLong(), anyLong(), anyLong())).thenThrow(new AssertionError("asked for land that is not loaded"));
        when(world.getSnowLayerManager()).thenReturn(mock(SnowLayerManager.class));
        ServerLevel level = mock(ServerLevel.class);
        when(level.world()).thenReturn(world);
        ctx.setServerLevel(level);
        guest = new ServerPlayer(mock(ServerConnection.class), 7);
        guest.updateState(0.5f, 64f, 0.5f, 0f, 0f);
    }

    @Test
    void aRefusedEditIsAnsweredWithAir() {
        blocks.handleBlockChange(guest, new BlockChangeC2S(X, Y, Z, (short) BlockType.STONE.getId(), (short) 0), ctx);

        verify(guest.connection()).send(eq(new BlockChangeS2C(X, Y, Z, (short) BlockType.AIR.getId())), anyBoolean());
    }

    @Test
    void snowUseAndContainersAskNothing() {
        blocks.handleSnowLayer(guest, new SnowLayerC2S(X, Y, Z, (byte) 2, 1), ctx);
        blocks.handleBlockToggle(guest, new BlockToggleC2S(X, Y, Z, 2), ctx);
        ServerCraftingHandler.returnLegacyGrid(guest, X, Y, Z, ctx);
        assertFalse(new ContainerActionProcessor(new com.stonebreak.crafting.SmeltingManager()).apply(guest,
                new ContainerActionC2S(X, Y, Z, ContainerActionC2S.ContainerKind.CHEST, ContainerActionC2S.Region.FURNACE_OUT, (byte) 0,
                        ContainerActionC2S.Region.NONE, (byte) -1, ContainerActionC2S.Action.TAKE_ALL, (short) 0, false, 3), ctx));
    }

    @Test
    void aPlaceThatIsLoadedIsStillAsked() {
        World there = mock(World.class);
        when(there.getBlockAt(1, 2, 3)).thenReturn(BlockType.STONE);

        assertEquals(BlockType.STONE, World.blockThere(there, 1, 2, 3));
        assertEquals(BlockType.AIR, World.blockThere(world, 1, 2, 3));
    }
}
