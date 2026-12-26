package com.stonebreak.network.server.handlers;

import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.server.ConnectionRegistry;
import com.openmason.engine.net.server.ServerConnection;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The server's side of two slabs or walls in one cell, over a real world: what is paid, what drops, and what is refused. */
class HalfEditServerTest {

    private static final int X = 2, Y = 11, Z = 4;
    private static final long MINUTE = 60_000_000_000L;

    private TestWorld world;
    private ServerWorldContext ctx;
    private ServerBlockHandler handler;
    private ServerPlayer player;
    private MockedStatic<DropUtil> dropUtil;
    /** The single blocks dropped, in order. */
    private final List<BlockType> drops = new ArrayList<>();
    private long now = 1_000_000_000L;

    private BlockType oak;
    private BlockType brick;

    @BeforeEach
    void setUp() {
        ItemType.values();
        oak = BlockType.getByObjectId("stonebreak:oak_slab");
        brick = BlockType.getByObjectId("stonebreak:brick_slab");
        world = new TestWorld(new WorldConfiguration(4, 1), 1L, true);
        ServerLevel level = mock(ServerLevel.class);
        when(level.world()).thenReturn(world);
        when(level.entityManager()).thenReturn(mock(EntityManager.class));
        ctx = new ServerWorldContext(mock(ConnectionRegistry.class));
        ctx.setServerLevel(level);
        ServerChunkHandler chunkHandler = new ServerChunkHandler();
        chunkHandler.onSessionStart();
        handler = new ServerBlockHandler(chunkHandler);
        player = new ServerPlayer(mock(ServerConnection.class), 7);
        player.updateState(X + 0.5f, Y + 1, Z + 0.5f, 0f, 0f);
        ctx.addPlayer(player);
        // The real drop rules, recorded where a block drop would spawn.
        dropUtil = mockStatic(DropUtil.class, Mockito.CALLS_REAL_METHODS);
        dropUtil.when(() -> DropUtil.createBlockDrop(any(), any(), any(), any())).thenAnswer(inv -> {
            drops.add(inv.getArgument(2));
            return null;
        });
    }

    @AfterEach
    void tearDown() {
        dropUtil.close();
        world.cleanup();
    }

    private void lay(HalfCell cell) {
        assertTrue(cell.write(world, X, Y, Z));
    }

    private HalfCell cell() {
        return HalfCell.at(world, X, Y, Z);
    }

    private void send(HalfCell before, HalfCell after) {
        handler.handleBlockChange(player, new BlockChangeC2S(X, Y, Z, (short) after.block().getId(),
                (short) before.block().getId(), new HalfEdit(before, after).toString()), ctx, now);
    }

    private void breakWhole(BlockType clientSaw) {
        handler.handleBlockChange(player, new BlockChangeC2S(X, Y, Z, (short) BlockType.AIR.getId(),
                (short) clientSaw.getId()), ctx, now);
    }

    /** The start of a break and long enough mining for any slab. */
    private void mine() {
        handler.handleBreakStart(player, new BlockBreakStartC2S(X, Y, Z), now);
        now += MINUTE;
    }

    private int held() {
        return player.inventory().slot(player.inventory().selectedHotbarSlot()).getCount();
    }

    private String lastStateSent() {
        ArgumentCaptor<Packet> sent = ArgumentCaptor.forClass(Packet.class);
        verify(player.connection(), atLeast(0)).send(sent.capture(), anyBoolean());
        String last = null;
        for (Packet p : sent.getAllValues()) {
            if (p instanceof BlockStateS2C s) last = s.state();
        }
        return last;
    }

    @Test
    void aSlabGoesOnAnotherAndCostsOne() {
        lay(HalfCell.slabs(oak, null));
        player.inventory().setSlot(player.inventory().selectedHotbarSlot(), new ItemStack(brick, 5));

        send(HalfCell.slabs(oak, null), HalfCell.slabs(oak, brick));

        assertEquals(HalfCell.slabs(oak, brick), cell());
        assertEquals(4, held());
        assertEquals(List.of(), drops);
    }

    @Test
    void aStackIsRefusedWithoutTheSlabOrOnACellThatIsNotAsTheClientSawIt() {
        lay(HalfCell.slabs(oak, null));
        player.inventory().setSlot(player.inventory().selectedHotbarSlot(), new ItemStack(oak, 5));
        send(HalfCell.slabs(oak, null), HalfCell.slabs(oak, brick));
        assertEquals(HalfCell.slabs(oak, null), cell(), "holds no brick slab");
        assertEquals("^", lastStateSent(), "the client's upper slab is taken back");

        lay(HalfCell.slabs(oak, brick)); // another player was first
        send(HalfCell.slabs(oak, null), HalfCell.slabs(oak, oak));
        assertEquals(HalfCell.slabs(oak, brick), cell());
        assertEquals(HalfCell.slabs(oak, brick).state() + "^", lastStateSent());
        assertEquals(5, held(), "nothing was paid");
    }

    @Test
    void aMixedStackDropsOnlyTheSlabAimedAt() {
        lay(HalfCell.slabs(oak, brick));
        mine();
        send(HalfCell.slabs(oak, brick), HalfCell.slabs(oak, null));
        assertEquals(HalfCell.slabs(oak, null), cell());
        assertEquals(List.of(brick), drops);

        lay(HalfCell.slabs(oak, brick));
        mine();
        send(HalfCell.slabs(oak, brick), HalfCell.slabs(null, brick));
        assertEquals(HalfCell.slabs(null, brick), cell(), "the upper slab stays where it is");
        assertEquals(List.of(brick, oak), drops);

        mine();
        breakWhole(brick);
        assertEquals(BlockType.AIR, world.getBlockAt(X, Y, Z));
        assertEquals(List.of(brick, oak, brick), drops);
    }

    @Test
    void aPairDropsBothAtOnce() {
        lay(HalfCell.slabs(oak, oak));
        mine();
        breakWhole(oak);
        assertEquals(BlockType.AIR, world.getBlockAt(X, Y, Z));
        assertEquals(List.of(oak, oak), drops);
        breakWhole(oak);
        assertEquals(2, drops.size(), "breaking it again drops nothing");
    }

    @Test
    void aBreakIsTimedAndCannotTakeASlabTheClientDidNotSee() {
        lay(HalfCell.slabs(oak, brick));
        send(HalfCell.slabs(oak, brick), HalfCell.slabs(oak, null));
        assertEquals(HalfCell.slabs(oak, brick), cell(), "never started");

        mine();
        breakWhole(oak); // the client saw one oak slab
        assertEquals(HalfCell.slabs(oak, brick), cell());

        // Finished early: it waits for its time, then applies once.
        handler.handleBreakStart(player, new BlockBreakStartC2S(X, Y, Z), now);
        send(HalfCell.slabs(oak, brick), HalfCell.slabs(oak, null));
        assertEquals(HalfCell.slabs(oak, brick), cell());
        assertEquals(List.of(), drops);
        handler.tick(ctx, now + MINUTE);
        assertEquals(HalfCell.slabs(oak, null), cell());
        assertEquals(List.of(brick), drops);
    }

    @Test
    void wallsShareACellByTheSameRules() {
        BlockType oakWall = BlockType.getByObjectId("stonebreak:oak_wall");
        BlockType brickWall = BlockType.getByObjectId("stonebreak:brick_wall");
        for (HalfCell.Axis axis : List.of(HalfCell.Axis.X, HalfCell.Axis.Z)) {
            drops.clear();
            HalfCell high = new HalfCell(axis, null, oakWall), mixed = new HalfCell(axis, brickWall, oakWall);
            lay(high);
            player.inventory().setSlot(player.inventory().selectedHotbarSlot(), new ItemStack(brickWall, 5));
            send(high, mixed); // fills the low half: the cell's block becomes the brick wall
            assertEquals(mixed, cell());
            assertEquals(4, held());

            mine();
            send(mixed, high);
            assertEquals(high, cell());
            assertEquals(List.of(brickWall), drops);

            lay(new HalfCell(axis, oakWall, oakWall));
            mine();
            breakWhole(oakWall);
            assertEquals(BlockType.AIR, world.getBlockAt(X, Y, Z));
            assertEquals(List.of(brickWall, oakWall, oakWall), drops);
        }
    }

    @Test
    void aSlabGoesInTheHalfThePlacerAimedAtAndNoOtherStateIsTaken() {
        player.inventory().setSlot(player.inventory().selectedHotbarSlot(), new ItemStack(oak, 5));
        place(HalfCell.UPPER_ONLY);
        assertEquals(HalfCell.slabs(null, oak), cell());
        world.setBlockAt(X, Y, Z, BlockType.AIR);
        place("");
        assertEquals(HalfCell.slabs(oak, null), cell());
        world.setBlockAt(X, Y, Z, BlockType.AIR);
        place(HalfCell.slabs(oak, brick).state()); // two for the price of one
        assertEquals(HalfCell.slabs(oak, null), cell());
        assertEquals(2, held());
    }

    private void place(String state) {
        handler.handleBlockChange(player, new BlockChangeC2S(X, Y, Z, (short) oak.getId(),
                (short) BlockType.AIR.getId(), state), ctx, now);
    }

    @Test
    void aTorchStandsOnAStackAndFallsWhenItIsHalved() {
        BlockType torch = TorchBlock.block();
        TorchState ground = TorchState.forPlacementNormal(0, 1, 0);
        assertNotNull(ground);
        lay(HalfCell.slabs(oak, null));
        assertNull(TorchBlock.validatePlacement(world, X, Y + 1, Z, ground.toStateString()));
        lay(HalfCell.slabs(oak, brick));
        assertNotNull(TorchBlock.validatePlacement(world, X, Y + 1, Z, ground.toStateString()));
        world.setBlockAt(X, Y + 1, Z, torch, false, ground.toStateString());

        mine();
        send(HalfCell.slabs(oak, brick), HalfCell.slabs(oak, null));

        assertEquals(BlockType.AIR, world.getBlockAt(X, Y + 1, Z));
    }
}
