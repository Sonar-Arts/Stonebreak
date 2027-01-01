package com.stonebreak.blocks.campfire;

import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.Containers;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.crafting.SmeltingRecipeLoader;
import com.stonebreak.items.ItemType;
import com.stonebreak.util.BlockPos;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mockStatic;

/** Cooking on a campfire, and the state string that carries it with the world. */
class CampfireStateTest {

    private static final SmeltingManager SMELTING = new SmeltingManager();
    private static final BlockPos POS = new BlockPos(3, 64, -7);

    private World world;
    private Containers containers;
    private CampfireRegistry fires;
    private CampfireState fire;

    @BeforeAll
    static void loadRecipes() {
        SmeltingRecipeLoader.loadFromSBOs(SMELTING);
    }

    @BeforeEach
    void light() {
        world = World.createDetached(new WorldConfiguration(), 1L);
        world.setBlockAt(POS.x(), POS.y(), POS.z(), BlockType.CAMPFIRE);
        containers = new Containers(world, SMELTING);
        fires = containers.fires();
        fires.onBlockPlaced(world, POS.x(), POS.y(), POS.z());
        fire = fires.get(POS);
    }

    @AfterEach
    void close() {
        containers.close();
        world.cleanup();
    }

    /** What a save or a client reads of the fire as it is now. */
    private CampfireState readBack() {
        return CampfireState.parse(POS, fire.toStateString());
    }

    @Test
    void rawMeatComesOffCookedAfterTheCookTime() {
        assertTrue(fires.cook(world, POS, ItemType.RAW_BEEF));
        try (MockedStatic<DropUtil> drops = mockStatic(DropUtil.class)) {
            containers.tick(CampfireState.COOK_SECONDS - 0.5f);
            drops.verifyNoInteractions();
            assertEquals(1, fire.contents().size(), "not done yet");
            containers.tick(1.0f);
            drops.verify(() -> DropUtil.createItemDrop(any(), any(), argThat(s -> s.getItem() == ItemType.COOKED_BEEF && s.getCount() == 1), isNull()));
        }
        assertTrue(fire.contents().isEmpty(), "the spot is free again");
        assertEquals("campfire:state=Lit", world.getBlockStateAt(POS.x(), POS.y(), POS.z()));
        assertSame(fire, fires.get(POS));
    }

    @Test
    void onlyCookableThingsGoOnAndOnlyFourAtATime() {
        assertFalse(fires.cook(world, POS, ItemType.STICK), "a stick does not cook");
        assertFalse(fires.cook(world, POS, ItemType.COOKED_MUTTON), "cooked meat does not cook again");
        for (int i = 0; i < CampfireState.SLOTS; i++) {
            assertTrue(fires.cook(world, POS, ItemType.RAW_CHICKEN));
        }
        assertFalse(fire.hasFreeSpot());
        assertFalse(fires.cook(world, POS, ItemType.RAW_CHICKEN));
    }

    @Test
    void theStateStringKeepsTheCookingAndTheCampAndDrawsAsLit() {
        String raw = "campfire:state=Lit;cook=" + ItemType.RAW_GOOSE.getId() + "@3.0;camp=abc-DEF_123";
        assertEquals(CampfireState.LIT, BlockRenderState.meshVariantKey(raw), "payload never changes the clip");
        CampfireState read = CampfireState.parse(POS, raw);
        assertEquals(raw, read.toStateString());
        assertEquals(1, read.contents().size());
        assertEquals(3.0f, read.progressAt(0));

        fires.cook(world, POS, ItemType.RAW_GOOSE);
        containers.tick(3.0f);
        assertEquals(3.0f, readBack().progressAt(0), 0.05f);
    }

    @Test
    void foodKeepsItsSpotWhenANeighbourComesOff() {
        fires.cook(world, POS, ItemType.RAW_BEEF);
        containers.tick(2.0f);
        fires.cook(world, POS, ItemType.RAW_CHICKEN);
        containers.tick(CampfireState.COOK_SECONDS - 2.0f); // the beef is done

        CampfireState back = readBack();
        assertEquals(0, back.itemAt(0), "the beef's stone is bare");
        assertEquals(ItemType.RAW_CHICKEN.getId(), back.itemAt(1), "the chicken stays on its own stone");
        assertEquals(CampfireState.COOK_SECONDS - 2.0f, back.progressAt(1), 0.05f);
        assertTrue(fires.cook(world, POS, ItemType.RAW_BEEF));
        assertEquals(ItemType.RAW_BEEF.getId(), fire.itemAt(0), "new food takes the first bare stone");
    }

    @Test
    void aPlainFireCarriesNoCamp() {
        assertEquals("campfire:state=Lit", new CampfireState(POS).toStateString());
        assertEquals("campfire:state=Lit", CampfireState.parse(POS, null).toStateString());
    }
}
