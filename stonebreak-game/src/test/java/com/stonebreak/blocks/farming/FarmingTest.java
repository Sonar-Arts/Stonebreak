package com.stonebreak.blocks.farming;

import com.openmason.engine.net.server.ConnectionRegistry;
import com.openmason.engine.net.server.ServerConnection;
import com.openmason.engine.voxel.stamp.StampMeshProcessor;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockShape;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.waterSystem.WorldFlowWorld;
import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.RecipeLoader;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.network.server.handlers.ServerBlockHandler;
import com.stonebreak.network.server.handlers.ServerChunkHandler;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.growth.SoilHydration;
import com.stonebreak.world.growth.WheatGrowthSystem;
import com.stonebreak.world.growth.WorldSaplingWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** From grass to a harvest: tilling, planting, growing, and what comes loose, on a real world. */
class FarmingTest {

    private static final int X = 4, Y = 10, Z = 4;
    private static final int LONGEST_STAGE = 2 * 60 * 20;

    private TestWorld world;
    private MockedStatic<DropUtil> dropUtil;
    private final Map<Item, Integer> drops = new HashMap<>();

    @BeforeEach
    void setUp() {
        ItemType.values();
        world = new TestWorld(new WorldConfiguration(4, 1), 1L, true);
        world.setBlockAt(X, Y, Z, BlockType.GRASS);
        dropUtil = mockStatic(DropUtil.class, Mockito.CALLS_REAL_METHODS);
        dropUtil.when(() -> DropUtil.createBlockDrop(any(), any(), any(), any())).thenAnswer(inv ->
                drops.merge(inv.getArgument(2), 1, Integer::sum));
        dropUtil.when(() -> DropUtil.createItemDrop(any(), any(), any(ItemStack.class), any())).thenAnswer(inv -> {
            ItemStack s = inv.getArgument(2);
            return drops.merge(s.getItem(), s.getCount(), Integer::sum);
        });
        dropUtil.when(() -> DropUtil.createItemDrop(any(), any(), any(ItemType.class), anyInt(), any())).thenAnswer(inv ->
                drops.merge(inv.getArgument(2), inv.getArgument(3), Integer::sum));
    }

    @AfterEach
    void tearDown() {
        dropUtil.close();
        world.cleanup();
    }

    private BlockType at(int y) {
        return world.getBlockAt(X, y, Z);
    }

    private WheatStage stage() {
        return WheatStage.parse(world.getBlockStateAt(X, Y + 1, Z));
    }

    private void plant() {
        assertTrue(Farmland.till(world, X, Y, Z));
        assertTrue(Farmland.canPlantAt(world, X, Y + 1, Z));
        world.setBlockAt(X, Y + 1, Z, BlockType.WHEAT_CROP);
    }

    private void ripen() {
        world.getWheatGrowth().advanceTicks(5 * LONGEST_STAGE);
        assertEquals(WheatStage.RIPE, stage());
    }

    @Test
    void aHoeWorksOnSoilUnderOpenAirOnly() {
        for (BlockType soil : new BlockType[]{BlockType.DIRT, BlockType.GRASS, BlockType.DRY_GRASS,
                BlockType.SWAMPY_GRASS, BlockType.SNOWY_DIRT}) {
            world.setBlockAt(X, Y, Z, soil);
            assertTrue(Farmland.till(world, X, Y, Z), soil.name());
            assertEquals(BlockType.TILLED_DIRT, at(Y));
        }
        assertFalse(Farmland.till(world, X, Y, Z), "already tilled");
        world.setBlockAt(X, Y, Z, BlockType.STONE);
        assertFalse(Farmland.till(world, X, Y, Z));
        world.setBlockAt(X, Y, Z, BlockType.GRASS);
        world.setBlockAt(X, Y + 1, Z, BlockType.WILDGRASS);
        assertFalse(Farmland.till(world, X, Y, Z), "something grows there");
        assertTrue(Farmland.isHoe(ItemType.WOODEN_HOE) && Farmland.isHoe(ItemType.STONE_HOE));
        assertFalse(Farmland.isHoe(ItemType.STONE_SHOVEL) || Farmland.isHoe(null));
    }

    @Test
    void tilledDirtIsALittleLowAndBecomesDirtUnderABlock() {
        Farmland.till(world, X, Y, Z);
        assertEquals(15f / 16f, BlockShape.collisionHeight(world, X, Y, Z));
        assertFalse(world.physics().isOpen(X, Y, Z, com.stonebreak.world.physics.WorldPhysics.PLAYER_MASK));
        world.setBlockAt(X, Y + 1, Z, BlockType.STONE);
        assertEquals(BlockType.DIRT, at(Y));
    }

    @Test
    void seedsGrowOnTilledDirtAndNowhereElse() {
        assertFalse(Farmland.canPlantAt(world, X, Y + 1, Z), "grass");
        Farmland.till(world, X, Y, Z);
        assertTrue(Farmland.canPlantAt(world, X, Y + 1, Z));
        world.setBlockAt(X, Y + 1, Z, BlockType.WATER);
        assertFalse(Farmland.canPlantAt(world, X, Y + 1, Z), "under water");
    }

    @Test
    void wheatGrowsThroughEveryStageAndThenWaits() {
        plant();
        for (WheatStage expected : WheatStage.values()) {
            assertEquals(expected, stage());
            int left = world.getWheatGrowth().remainingAt(X, Y + 1, Z);
            if (expected == WheatStage.RIPE) {
                assertEquals(-1, left);
            } else {
                assertTrue(left >= 60 * 20 && left <= LONGEST_STAGE, expected + ": " + left);
                world.getWheatGrowth().advanceTicks(left);
            }
        }
        world.getWheatGrowth().advanceTicks(LONGEST_STAGE);
        assertEquals(WheatStage.RIPE, stage());
        assertEquals(0, world.getWheatGrowth().getTrackedCount());
    }

    @Test
    void growthGoesOnWhereItWasAfterAReload() {
        plant();
        world.getWheatGrowth().advanceTicks(200);
        int left = world.getWheatGrowth().remainingAt(X, Y + 1, Z);
        WheatGrowthSystem reloaded = new WheatGrowthSystem(new WorldSaplingWorld(world), new Random(1));
        reloaded.onCubeInstalled(world.getCube(0, 0, 0));
        assertEquals(left, reloaded.remainingAt(X, Y + 1, Z));
    }

    /** Longer than soil at the edge of the water's reach needs to soak through. */
    private static final int SOAKED = 3 * 7 * 60 + 200;

    /** How many ticks sooner than its timer the first stage ends, on soil the water around it had time to soak. */
    private int ticksSavedByWater() {
        assertTrue(Farmland.till(world, X, Y, Z));
        world.getSoilHydration().advanceTicks(SOAKED);
        world.setBlockAt(X, Y + 1, Z, BlockType.WHEAT_CROP);
        int planned = world.getWheatGrowth().remainingAt(X, Y + 1, Z);
        int took = 0;
        while (stage() == WheatStage.SPROUT) {
            world.getWheatGrowth().advanceTicks(1);
            took++;
        }
        world.setBlockAt(X, Y + 1, Z, BlockType.AIR);
        world.setBlockAt(X, Y, Z, BlockType.DIRT);
        // Twice as fast, in steps of ten seconds: half the time, give or take half a step.
        if (took < planned) {
            assertEquals(planned / 2.0, took, 100.0, took + " of " + planned);
        }
        return planned - took;
    }

    @Test
    void waterWithinSevenBlocksDoublesTheGrowth() {
        assertEquals(0, ticksSavedByWater(), "dry");
        int[][] near = {{7, 0, 0}, {-7, 0, 7}, {0, 1, -7}, {1, 0, 0}};
        int[][] far = {{8, 0, 0}, {0, 0, -8}, {2, 2, 0}, {2, -1, 0}};
        for (int[] w : near) {
            world.setBlockAt(X + w[0], Y + w[1], Z + w[2], BlockType.WATER);
            assertTrue(ticksSavedByWater() > 0, java.util.Arrays.toString(w));
            world.setBlockAt(X + w[0], Y + w[1], Z + w[2], BlockType.AIR);
        }
        world.setBlockAt(X + 2, Y, Z, BlockType.WATER);
        world.setWaterValueAt(X + 2, Y, Z, 3);
        assertEquals(0, ticksSavedByWater(), "flowing water");
        world.setBlockAt(X + 2, Y, Z, BlockType.AIR);
        for (int[] w : far) {
            world.setBlockAt(X + w[0], Y + w[1], Z + w[2], BlockType.WATER);
            assertEquals(0, ticksSavedByWater(), java.util.Arrays.toString(w));
            world.setBlockAt(X + w[0], Y + w[1], Z + w[2], BlockType.AIR);
        }
    }

    private SoilMoisture moisture(int x) {
        return SoilMoisture.parse(world.getBlockStateAt(x, Y, Z));
    }

    @Test
    void waterSoaksInSlowlyFromTheNearestSoilOutward() {
        for (int x = X; x < X + 9; x++) {
            world.setBlockAt(x, Y, Z, BlockType.GRASS);
            Farmland.till(world, x, Y, Z);
        }
        SoilHydration hydration = world.getSoilHydration();
        hydration.advanceTicks(SOAKED);
        assertEquals(SoilMoisture.DRY, moisture(X), "no water");

        world.setBlockAt(X - 1, Y, Z, BlockType.WATER);
        java.util.List<SoilMoisture> nearest = new java.util.ArrayList<>(List.of(SoilMoisture.DRY));
        int[] wetAt = new int[9];
        for (int tick = 1; tick <= SOAKED; tick++) {
            hydration.advanceTicks(1);
            if (moisture(X) != nearest.getLast()) {
                nearest.add(moisture(X));
            }
            for (int i = 0; i < 9; i++) {
                if (wetAt[i] == 0 && moisture(X + i) == SoilMoisture.WET) {
                    wetAt[i] = tick;
                }
            }
        }
        assertEquals(List.of(SoilMoisture.values()), nearest, "one look after the other");
        for (int i = 0; i < 7; i++) {
            assertEquals(180.0 * (i + 1), wetAt[i], 125.0, "distance " + (i + 1));
            assertTrue(i == 0 || wetAt[i] > wetAt[i - 1], "nearest first");
        }
        assertEquals(0, wetAt[7] + wetAt[8], "out of reach");

        // It picks up where it was after a reload, and dries out step by step.
        SoilHydration reloaded = new SoilHydration(new WorldSaplingWorld(world));
        reloaded.onCubeInstalled(world.getCube(0, 0, 0));
        reloaded.advanceTicks(200);
        assertEquals(SoilMoisture.WET, moisture(X + 6));
        world.setBlockAt(X - 1, Y, Z, BlockType.AIR);
        reloaded.advanceTicks(250);
        assertEquals(SoilMoisture.MOIST, moisture(X));
        reloaded.advanceTicks(600);
        assertEquals(SoilMoisture.DRY, moisture(X));
    }

    @Test
    void youngWheatGivesItsSeedBackAndRipeWheatAHarvest() {
        Vector3d where = new Vector3d(X, Y + 1, Z);
        for (WheatStage s : WheatStage.values()) {
            drops.clear();
            DropUtil.handleBlockBroken(world, where, BlockType.WHEAT_CROP, s.toStateString(), null, 0, null);
            if (s == WheatStage.RIPE) {
                assertEquals(1, drops.get(ItemType.WHEAT));
                assertTrue(drops.get(ItemType.WHEAT_SEEDS) >= 1 && drops.get(ItemType.WHEAT_SEEDS) <= 3);
            } else {
                assertEquals(Map.of(ItemType.WHEAT_SEEDS, 1), drops, s.name());
            }
        }
    }

    @Test
    void wheatComesLooseWithItsSoilAndWashesAway() {
        plant();
        ripen();
        world.setBlockAt(X, Y, Z, BlockType.AIR);
        assertEquals(BlockType.AIR, at(Y + 1));
        assertEquals(1, drops.get(ItemType.WHEAT), "what breaking it ripe gives");
        assertEquals(0, world.getWheatGrowth().getTrackedCount());

        drops.clear();
        world.setBlockAt(X, Y, Z, BlockType.DIRT);
        plant();
        new WorldFlowWorld(world).dropFragile(X, Y + 1, Z, BlockType.WHEAT_CROP);
        assertEquals(Map.of(ItemType.WHEAT_SEEDS, 1), drops);
    }

    @Test
    void wildGrassGivesAFewSeedsAndItselfOnlyToShears() {
        Vector3d where = new Vector3d(X, Y + 1, Z);
        for (int i = 0; i < 1000; i++) {
            DropUtil.handleBlockBroken(world, where, BlockType.WILDGRASS, i % 2 == 0 ? null : ItemType.STONE_HOE, 0);
        }
        int seeds = drops.remove(ItemType.WHEAT_SEEDS);
        assertTrue(seeds > 50 && seeds < 160, "about one in ten: " + seeds);
        assertEquals(Map.of(), drops, "no grass");

        for (int i = 0; i < 50; i++) {
            DropUtil.handleBlockBroken(world, where, BlockType.WILDGRASS, ItemType.SHEARS, 0);
        }
        assertEquals(Map.of(BlockType.WILDGRASS, 50), drops);

        drops.clear();
        for (int i = 0; i < 50; i++) {
            new WorldFlowWorld(world).dropFragile(X, Y + 1, Z, BlockType.WILDGRASS);
        }
        assertFalse(drops.containsKey(BlockType.WILDGRASS), "water is not shears");
        new WorldFlowWorld(world).dropFragile(X, Y + 1, Z, BlockType.ROSE);
        assertEquals(1, drops.get(BlockType.ROSE), "flowers still drop themselves");
        new WorldFlowWorld(world).dropFragile(X, Y + 1, Z, BlockType.TORCH_PLACED);
        assertEquals(1, drops.get(ItemType.getByObjectId("stonebreak:torch")), "and a torch its item");
    }

    @Test
    void theServerTillsWithAHoeAndTakesOneSeed() {
        ServerLevel level = mock(ServerLevel.class);
        when(level.world()).thenReturn(world);
        when(level.entityManager()).thenReturn(mock(EntityManager.class));
        ServerWorldContext ctx = new ServerWorldContext(mock(ConnectionRegistry.class));
        ctx.setServerLevel(level);
        ServerChunkHandler chunks = new ServerChunkHandler();
        chunks.onSessionStart();
        ServerBlockHandler handler = new ServerBlockHandler(chunks);
        ServerPlayer player = new ServerPlayer(mock(ServerConnection.class), 7);
        player.updateState(X + 1.5f, Y + 1, Z + 0.5f, 0f, 0f);
        player.cubeView().markSent(new CubePos(0, 0, 0), 0L, 0, 0);
        ctx.addPlayer(player);
        int slot = player.inventory().selectedHotbarSlot();
        BlockToggleC2S till = new BlockToggleC2S(X, Y, Z);
        BlockChangeC2S sow = new BlockChangeC2S(X, Y + 1, Z, (short) BlockType.WHEAT_CROP.getId(), (short) 0);

        player.inventory().setSlot(slot, new ItemStack(ItemType.STONE_SHOVEL, 1));
        handler.handleBlockToggle(player, till, ctx);
        assertEquals(BlockType.GRASS, at(Y), "not a hoe");

        player.inventory().setSlot(slot, new ItemStack(ItemType.WHEAT_SEEDS, 5));
        handler.handleBlockChange(player, sow, ctx, 1L);
        assertEquals(BlockType.AIR, at(Y + 1), "not tilled");
        assertEquals(5, player.inventory().slot(slot).getCount(), "nothing was paid");

        player.inventory().setSlot(slot, new ItemStack(ItemType.WOODEN_HOE, 1));
        handler.handleBlockToggle(player, till, ctx);
        assertEquals(BlockType.TILLED_DIRT, at(Y));

        player.inventory().setSlot(slot, new ItemStack(ItemType.WHEAT_SEEDS, 5));
        handler.handleBlockChange(player, sow, ctx, 1L);
        assertEquals(BlockType.WHEAT_CROP, at(Y + 1));
        assertEquals(WheatStage.SPROUT, stage());
        assertEquals(4, player.inventory().slot(slot).getCount());
    }

    @Test
    void hoesAreCrafted() {
        CraftingManager crafting = new CraftingManager();
        RecipeLoader.loadFromSBOs(crafting);
        assertEquals(ItemType.WOODEN_HOE, craftHoe(crafting, BlockType.PINE_WOOD_PLANKS));
        assertEquals(ItemType.STONE_HOE, craftHoe(crafting, BlockType.COBBLESTONE));
    }

    private static Item craftHoe(CraftingManager crafting, Item head) {
        ItemStack h = new ItemStack(head, 1), stick = new ItemStack(ItemType.getByObjectId("stonebreak:stick"), 1);
        ItemStack out = crafting.craftItem(Arrays.asList(Arrays.asList(h, h, null), Arrays.asList(null, stick, null),
                Arrays.asList(null, stick, null)));
        assertNotNull(out, head.toString());
        return out.getItem();
    }

    @Test
    void everyStageHasAModelOfItsOwn() throws Exception {
        StampCache cache = new StampCache();
        assertTrue(new StampMeshProcessor().process(BlockType.WHEAT_CROP,
                com.stonebreak.rendering.sbo.SboBlockModels.of(
                        new SBOParser().parse(Path.of("src/main/resources/sbo/blocks/SB_Wheat_Crop.sbo"))),
                (block, face) -> new float[]{0f, 0f, 1f, 1f}, (block, face) -> face, cache));
        for (WheatStage s : List.of(WheatStage.values()).subList(1, WheatStage.values().length)) {
            Object model = cache.get(BlockType.WHEAT_CROP, com.stonebreak.blocks.BlockRenderState.meshVariantKey(s.toStateString()));
            assertNotNull(model, s.name());
            assertNotSame(cache.get(BlockType.WHEAT_CROP), model, s.name());
        }
    }
}
