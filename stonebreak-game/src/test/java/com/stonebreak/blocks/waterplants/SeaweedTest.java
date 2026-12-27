package com.stonebreak.blocks.waterplants;

import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.server.ConnectionRegistry;
import com.openmason.engine.net.server.ServerConnection;
import com.openmason.engine.physics.FluidSample;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.waterSystem.WaterSim;
import com.stonebreak.blocks.waterSystem.WorldFlowWorld;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.network.server.handlers.ServerBlockHandler;
import com.stonebreak.network.server.handlers.ServerChunkHandler;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.physics.WorldPhysics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** Seaweed in a real pool (sand at y 10, water y 11-14): where it grows, what comes loose, and that its cell stays water. */
class SeaweedTest {

    private static final int X = 4, Z = 4, FLOOR = 10, SURFACE = 14;
    private static final long MINUTE = 60_000_000_000L;

    private TestWorld world;
    private MockedStatic<DropUtil> dropUtil;
    private final List<BlockType> drops = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ItemType.values();
        world = new TestWorld(new WorldConfiguration(4, 1), 1L, true);
        for (int x = 1; x < 8; x++) {
            for (int z = 1; z < 8; z++) {
                boolean wall = x == 1 || x == 7 || z == 1 || z == 7;
                world.setBlockAt(x, FLOOR, z, BlockType.SAND);
                for (int y = FLOOR + 1; y <= SURFACE; y++) {
                    world.setBlockAt(x, y, z, wall ? BlockType.STONE : BlockType.WATER);
                }
            }
        }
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

    private void grow(int height) {
        for (int i = 1; i <= height; i++) {
            assertTrue(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X, FLOOR + i, Z), "piece " + i);
            world.setBlockAt(X, FLOOR + i, Z, BlockType.SEAWEED);
        }
    }

    private BlockType at(int y) {
        return world.getBlockAt(X, y, Z);
    }

    @Test
    void growsFromASoftOrStoneFloorUnderWaterAndNeverBreaksTheSurface() {
        assertFalse(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X, FLOOR + 2, Z), "floats");
        grow(3);
        assertFalse(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X, SURFACE, Z), "nothing but air over the surface cell");
        assertFalse(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X, SURFACE + 1, Z), "out of the water");
        world.setBlockAt(X + 1, FLOOR, Z, BlockType.STONE);
        assertTrue(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X + 1, FLOOR + 1, Z), "stone");
        world.setBlockAt(X + 1, FLOOR, Z, BlockType.STONE_BRICKS);
        assertFalse(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X + 1, FLOOR + 1, Z), "masonry");
        world.setWaterValueAt(X - 1, FLOOR + 1, Z, 3);
        assertFalse(WaterPlants.canPlantAt(world, BlockType.SEAWEED, X - 1, FLOOR + 1, Z), "running water");
        assertEquals(List.of(), drops);
    }

    @Test
    void breakingAPieceTakesEverythingAboveItAndLeavesTheWater() {
        grow(3);
        world.setBlockAt(X, FLOOR + 2, Z, BlockType.AIR); // the break itself: its own drop is the server handler's
        assertEquals(BlockType.SEAWEED, at(FLOOR + 1), "what stood below stays");
        for (int y = FLOOR + 2; y <= SURFACE; y++) {
            assertEquals(BlockType.WATER, at(y), "y " + y);
            assertTrue(world.isWaterSourceAt(X, y, Z), "y " + y);
        }
        assertEquals(List.of(BlockType.SEAWEED), drops);
    }

    @Test
    void losingTheFloorOrTheWaterOverItLetsItGo() {
        grow(3);
        world.setBlockAt(X, FLOOR, Z, BlockType.AIR);
        assertEquals(3, drops.size(), "the whole plant");
        assertEquals(BlockType.WATER, at(FLOOR + 1));

        drops.clear();
        world.setBlockAt(X, FLOOR, Z, BlockType.GRAVEL);
        grow(3);
        world.setBlockAt(X, SURFACE, Z, BlockType.STONE);
        assertEquals(List.of(BlockType.SEAWEED), drops, "only the piece it covers");
        assertEquals(BlockType.SEAWEED, at(FLOOR + 2));
        assertEquals(BlockType.WATER, at(FLOOR + 3));
    }

    @Test
    void itsCellIsStillWaterToSwimmersRaysAndCurrents() {
        grow(2);
        assertTrue(world.isPositionUnderwater(X, FLOOR + 1, Z));
        assertTrue(world.isWaterSourceAt(X, FLOOR + 1, Z));
        WorldPhysics physics = world.physics();
        FluidSample water = physics.measureFluid(X + 0.5, FLOOR + 1.0, Z + 0.5, 1f, 0.3f, FLOOR + 1.0, 1f);
        assertEquals(1f, water.submersion, 1e-4f, "a body in the plant is as wet as beside it");
        assertTrue(physics.isOpen(X, FLOOR + 1, Z, WorldPhysics.PLAYER_MASK), "swum through");
        assertFalse(physics.isOpen(X, FLOOR + 1, Z, WorldPhysics.PICK), "but it can be aimed at");

        WaterSim sim = new WaterSim(new WorldFlowWorld(world));
        sim.onCubeInstalled(0, 0, 0);
        sim.advanceTicks(200);
        assertEquals(BlockType.SEAWEED, at(FLOOR + 1));
        assertEquals(BlockType.SEAWEED, at(FLOOR + 2));
        assertEquals(List.of(), drops, "still water washes nothing away");
    }

    @Test
    void theServerEchoesTheWaterABreakLeavesAndRefusesABadPlanting() {
        ServerLevel level = mock(ServerLevel.class);
        when(level.world()).thenReturn(world);
        when(level.entityManager()).thenReturn(mock(EntityManager.class));
        ServerWorldContext ctx = new ServerWorldContext(mock(ConnectionRegistry.class));
        ctx.setServerLevel(level);
        ServerChunkHandler chunks = new ServerChunkHandler();
        chunks.onSessionStart();
        ServerBlockHandler handler = new ServerBlockHandler(chunks);
        List<Packet> wire = new ArrayList<>();
        ServerConnection connection = mock(ServerConnection.class);
        when(connection.send(any(), anyBoolean())).thenAnswer(inv -> wire.add(inv.getArgument(0)));
        ServerPlayer player = new ServerPlayer(connection, 7);
        player.updateState(X + 0.5f, FLOOR + 1, Z + 0.5f, 0f, 0f);
        player.cubeView().markSent(new CubePos(0, 0, 0), 0L, 0, 0);
        ctx.addPlayer(player);
        int slot = player.inventory().selectedHotbarSlot();
        player.inventory().setSlot(slot, new ItemStack(BlockType.SEAWEED, 5));
        short seaweed = (short) BlockType.SEAWEED.getId(), water = (short) BlockType.WATER.getId();

        handler.handleBlockChange(player, new BlockChangeC2S(X, FLOOR + 1, Z, seaweed, water), ctx, 1L);
        assertEquals(BlockType.SEAWEED, at(FLOOR + 1));
        assertEquals(4, player.inventory().slot(slot).getCount());

        handler.handleBlockChange(player, new BlockChangeC2S(X, FLOOR + 3, Z, seaweed, water), ctx, 1L);
        assertEquals(BlockType.WATER, at(FLOOR + 3), "it would float");
        assertEquals(4, player.inventory().slot(slot).getCount(), "nothing was paid");

        handler.tick(ctx);
        wire.clear();
        handler.handleBreakStart(player, new BlockBreakStartC2S(X, FLOOR + 1, Z), 3L);
        handler.handleBlockChange(player, new BlockChangeC2S(X, FLOOR + 1, Z, (short) 0, seaweed), ctx, 3L + MINUTE);
        handler.tick(ctx);
        assertEquals(BlockType.WATER, at(FLOOR + 1));
        assertEquals(List.of(BlockType.SEAWEED), drops);
        assertEquals(List.of((int) water), wire.stream().filter(BlockChangeS2C.class::isInstance)
                .map(p -> (int) ((BlockChangeS2C) p).blockTypeId()).toList(), "never air: the client's cell would dry");
    }
}
