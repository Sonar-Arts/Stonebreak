package com.stonebreak.world.voxel;

import com.stonebreak.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.ChestRegistry;
import com.openmason.engine.model.Facing;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Block meta in the world: block systems read and write their payload while the cell's facing and animation
 * state stay; a whole raw state (an echo) replaces the meta; every meta change reaches the listener (the
 * server's replication); a new block starts without meta; and a chest's viewers drive its lid.
 */
class BlockMetaWorldTest {

    private static final BlockPos POS = new BlockPos(3, 20, 5);
    private static final String GRID = "chest:grid=x";

    private World world;
    private final List<long[]> heard = new ArrayList<>();

    @BeforeEach
    void chestInAWorld() {
        world = World.createDetached(new WorldConfiguration(), 1L);
        world.setBlockAt(POS.x(), POS.y(), POS.z(), BlockType.CHEST);
        world.setBlockMetaListener((x, y, z) -> heard.add(new long[]{x, y, z}));
    }

    @AfterEach
    void close() {
        world.cleanup();
    }

    private String raw() {
        return world.getRawBlockStateAt(POS.x(), POS.y(), POS.z());
    }

    private String state() {
        return world.getBlockStateAt(POS.x(), POS.y(), POS.z());
    }

    @Test
    void blockSystemsSeeTheirPayloadAndKeepTheMeta() {
        world.setBlockStateAt(POS.x(), POS.y(), POS.z(), GRID);
        world.setBlockFacing(POS.x(), POS.y(), POS.z(), Facing.EAST);
        world.setBlockAnimState(POS.x(), POS.y(), POS.z(), "Open");

        assertEquals(GRID, state(), "the chest's own code reads its grid only");
        assertEquals(GRID + "^facing=EAST,anim=Open", raw());

        world.setBlockStateAt(POS.x(), POS.y(), POS.z(), "chest:grid=y"); // a slot edit persists
        assertEquals("chest:grid=y^facing=EAST,anim=Open", raw(), "a payload write keeps facing and lid");
        assertEquals(Facing.EAST, world.getBlockFacing(POS.x(), POS.y(), POS.z()));
        assertEquals("Open", world.getBlockAnimState(POS.x(), POS.y(), POS.z()));

        world.setBlockStateAt(POS.x(), POS.y(), POS.z(), null); // the block system clears its state
        assertNull(state());
        assertEquals("^facing=EAST,anim=Open", raw(), "the meta outlives the block system's state");
    }

    @Test
    void aWholeRawStateReplacesTheMeta() {
        world.setBlockStateAt(POS.x(), POS.y(), POS.z(), GRID + "^facing=EAST,anim=Open");
        world.setBlockStateAt(POS.x(), POS.y(), POS.z(), GRID + "^facing=WEST"); // an echo: no anim any more
        assertEquals(GRID + "^facing=WEST", raw());
        world.setBlockStateAt(POS.x(), POS.y(), POS.z(), GRID + "^"); // an echo of a cell without meta
        assertEquals(GRID, raw());
        world.setRawBlockStateAt(POS.x(), POS.y(), POS.z(), "^");
        assertNull(raw(), "'^' is no state at all");
    }

    @Test
    void everyMetaChangeIsHeardAndOnlyThose() {
        world.setBlockStateAt(POS.x(), POS.y(), POS.z(), GRID);
        assertTrue(heard.isEmpty(), "a payload write is the block system's own business");
        world.setBlockFacing(POS.x(), POS.y(), POS.z(), Facing.SOUTH);
        world.setBlockAnimState(POS.x(), POS.y(), POS.z(), "Open");
        world.setBlockAnimState(POS.x(), POS.y(), POS.z(), "Open"); // unchanged: nothing to send
        assertEquals(2, heard.size());
        assertEquals(POS.x(), heard.getFirst()[0]);
    }

    @Test
    void aNewBlockStartsWithoutTheOldMeta() {
        world.setBlockFacing(POS.x(), POS.y(), POS.z(), Facing.WEST);
        world.setBlockAt(POS.x(), POS.y(), POS.z(), BlockType.AIR);
        world.setBlockAt(POS.x(), POS.y(), POS.z(), BlockType.CHEST);
        assertNull(raw());
        assertNull(world.getBlockFacing(POS.x(), POS.y(), POS.z()));
    }

    @Test
    void thePlacementProposalSetsTheFacingBesideTheBlocksOwnState() {
        // What the client's BlockPlacer does: the block with its proposal, then the chest registry's grid.
        world.setBlockAt(POS.x(), POS.y(), POS.z(), BlockType.AIR);
        world.setBlockAt(POS.x(), POS.y(), POS.z(), BlockType.CHEST, true, "^facing=SOUTH");
        world.getChestRegistry().onBlockPlaced(world, POS.x(), POS.y(), POS.z());
        assertEquals(Facing.SOUTH, world.getBlockFacing(POS.x(), POS.y(), POS.z()));
        assertTrue(state().startsWith("chest:grid="));
    }

    @Test
    void theLidIsUpWhileAnyoneLooksIn() {
        ChestRegistry chests = world.getChestRegistry();
        chests.onBlockPlaced(world, POS.x(), POS.y(), POS.z());
        chests.setViewing(world, POS, 1, true);
        assertEquals(ChestRegistry.LID_OPEN, world.getBlockAnimState(POS.x(), POS.y(), POS.z()));
        chests.setViewing(world, POS, 2, true);
        chests.setViewing(world, POS, 1, false);
        assertEquals(ChestRegistry.LID_OPEN, world.getBlockAnimState(POS.x(), POS.y(), POS.z()), "player 2 still looks");
        chests.setViewing(world, POS, 2, false);
        assertEquals(ChestRegistry.LID_CLOSED, world.getBlockAnimState(POS.x(), POS.y(), POS.z()));

        chests.setViewing(world, POS, 3, true);
        chests.stopViewingAll(world, 3); // player 3 disconnects with the chest open
        assertEquals(ChestRegistry.LID_CLOSED, world.getBlockAnimState(POS.x(), POS.y(), POS.z()));
        assertEquals(0, chests.viewerCount(POS));
    }

    @Test
    void aLidSavedOpenComesBackDownWhenTheChestLoads() {
        world.getChestRegistry().onBlockPlaced(world, POS.x(), POS.y(), POS.z());
        world.setBlockAnimState(POS.x(), POS.y(), POS.z(), ChestRegistry.LID_OPEN);
        // The server started again: nobody looks in.
        try (com.stonebreak.blocks.container.Containers fresh = new com.stonebreak.blocks.container.Containers(world, null)) {
            com.stonebreak.abi.GameLibrary.check(com.stonebreak.abi.ContainersAbi.sbg_containers_cube(fresh.handle(), com.stonebreak.abi.WorldAbi.SBG_CUBE_INSTALLED,
                POS.x() >> 5, POS.y() >> 5, POS.z() >> 5));
        }
        assertEquals(ChestRegistry.LID_CLOSED, world.getBlockAnimState(POS.x(), POS.y(), POS.z()));
    }

    @Test
    void viewingIsIgnoredWhereNoChestStands() {
        BlockPos air = new BlockPos(POS.x() + 1, POS.y(), POS.z());
        world.getChestRegistry().setViewing(world, air, 1, true);
        assertNull(world.getBlockAnimState(air.x(), air.y(), air.z()));
        assertEquals(0, world.getChestRegistry().viewerCount(air));
    }
}
