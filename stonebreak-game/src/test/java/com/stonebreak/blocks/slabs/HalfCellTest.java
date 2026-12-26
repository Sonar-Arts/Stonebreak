package com.stonebreak.blocks.slabs;

import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockShape;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.blocks.stairs.StairShape;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.physics.WorldPhysics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What two halves of a slab cell hold, how that is stored, and what placing and breaking make of it. */
class HalfCellTest {

    private static List<BlockType> slabs;
    private static BlockType oak;
    private static BlockType brick;
    private static BlockType oakWall;
    private static BlockType brickWall;

    @BeforeAll
    static void load() {
        ItemType.values();
        slabs = Arrays.stream(BlockType.values()).filter(BlockType::isSlab).toList();
        oak = BlockType.getByObjectId("stonebreak:oak_slab");
        brick = BlockType.getByObjectId("stonebreak:brick_slab");
        oakWall = BlockType.getByObjectId("stonebreak:oak_wall");
        brickWall = BlockType.getByObjectId("stonebreak:brick_wall");
        assertEquals(12, slabs.size());
    }

    @Test
    void everyCellReadsBackFromTheBlockAndStateItIsStoredAs() {
        for (BlockType a : slabs) {
            for (HalfCell cell : List.of(HalfCell.slabs(a, null), HalfCell.slabs(null, a))) {
                assertEquals(cell, HalfCell.of(cell.block(), cell.state()));
            }
            for (BlockType b : slabs) {
                HalfCell cell = HalfCell.slabs(a, b);
                assertEquals(a, cell.block());
                assertEquals(cell, HalfCell.of(cell.block(), cell.state()));
                // The mesher looks the model up by this projection of the state.
                assertEquals(cell.state(), BlockRenderState.meshVariantKey(cell.state()));
            }
        }
        assertNull(HalfCell.of(BlockType.STONE, null));
        assertEquals(HalfCell.slabs(oak, null), HalfCell.of(oak, "top=stonebreak:gone_slab"), "a slab that no longer exists");
        assertEquals(HalfCell.slabs(oak, null), HalfCell.of(oak, "top=stonebreak:stone"), "no slab");
    }

    @Test
    void aWallStandsInTheHalfItsModelIsDrawnInAndTwoReadBackAlongEitherAxis() {
        List<BlockType> walls = Arrays.stream(BlockType.values()).filter(b -> b.isWall() && b.fillsHalf()).toList();
        assertEquals(12, walls.size());
        for (Facing facing : Facing.values()) {
            String placed = SboFacing.propose(null, facing); // as the placer writes it, before the server's echo
            HalfCell cell = HalfCell.of(oakWall, placed);
            assertArrayEquals(StairShape.of(oakWall).cellBoxes(facing).get(0), cell.box(), 1e-6f, facing.name());
            assertEquals(cell, HalfCell.of(oakWall, cell.state()));
            assertEquals(facing.quarterTurns(), BlockMeta.quarterTurns(cell.state()));
            for (BlockType a : walls) {
                HalfCell full = HalfCell.of(a, SboFacing.propose(null, facing)).filledBy(brickWall);
                assertTrue(full.isFull());
                assertEquals(full, HalfCell.of(full.block(), full.state()));
                assertArrayEquals(new float[]{0, 0, 0, 1, 1, 1}, full.box());
            }
        }
        HalfCell mixed = new HalfCell(HalfCell.Axis.X, oakWall, brickWall);
        assertEquals(new HalfCell(HalfCell.Axis.X, oakWall, null), mixed.broken(true));
        assertArrayEquals(new float[]{0, 0, 0, 0.5f, 1, 1}, mixed.breakBox(false));
        assertTrue(new HalfCell(HalfCell.Axis.Z, oakWall, oakWall).broken(true).isEmpty());
        // Drops read the payload alone, without the facing: both walls must still be there.
        for (HalfCell.Axis axis : List.of(HalfCell.Axis.X, HalfCell.Axis.Z)) {
            HalfCell pair = new HalfCell(axis, oakWall, brickWall);
            assertTrue(HalfCell.of(pair.block(), BlockMeta.payload(pair.state())).isFull());
        }
        assertEquals(new HalfEdit(new HalfCell(HalfCell.Axis.X, null, brickWall), mixed),
                HalfEdit.parse(new HalfEdit(new HalfCell(HalfCell.Axis.X, null, brickWall), mixed).toString()));
    }

    @Test
    void onlyASlabGoesWithASlabAndOnlyAStraightWallWithAWall() {
        BlockType corner = BlockType.getByObjectId("stonebreak:oak_corner_wall");
        HalfCell slab = HalfCell.slabs(oak, null), wall = new HalfCell(HalfCell.Axis.Z, oakWall, null);
        assertNull(HalfCell.of(corner, null));
        for (BlockType no : List.of(oakWall, corner, BlockType.STONE)) assertNull(slab.filledBy(no), no.name());
        for (BlockType no : List.of(oak, corner, BlockType.STONE)) assertNull(wall.filledBy(no), no.name());
        assertNull(HalfEdit.parse("half:Y:" + oakWall.getId() + ",0>" + oakWall.getId() + "," + oakWall.getId()));
        assertNull(HalfEdit.parse("half:X:" + oak.getId() + ",0>" + oak.getId() + "," + oak.getId()));
        assertNull(HalfEdit.parse("half:X:" + corner.getId() + ",0>" + corner.getId() + "," + oakWall.getId()));
    }

    @Test
    void aPairComesOffTogetherAndAMixedStackOneSlabAtATime() {
        assertTrue(HalfCell.slabs(oak, oak).broken(true).isEmpty());
        assertTrue(HalfCell.slabs(oak, oak).broken(false).isEmpty());
        assertEquals(HalfCell.slabs(oak, null), HalfCell.slabs(oak, brick).broken(true));
        assertEquals(HalfCell.slabs(null, brick), HalfCell.slabs(oak, brick).broken(false));
        assertTrue(HalfCell.slabs(null, brick).broken(false).isEmpty(), "a lone slab breaks wherever it is aimed at");
        assertArrayEquals(new float[]{0, 0, 0, 1, 1, 1}, HalfCell.slabs(oak, oak).breakBox(true));
        assertArrayEquals(new float[]{0, 0.5f, 0, 1, 1, 1}, HalfCell.slabs(oak, brick).breakBox(true));
        assertArrayEquals(new float[]{0, 0, 0, 1, 0.5f, 1}, HalfCell.slabs(oak, brick).breakBox(false));
    }

    @Test
    void anEditSurvivesTheWireAndNothingButPlacingOneOrBreakingOneIsAnEdit() {
        HalfCell lower = HalfCell.slabs(oak, null), mixed = HalfCell.slabs(oak, brick), pair = HalfCell.slabs(oak, oak);
        for (HalfEdit edit : List.of(new HalfEdit(lower, mixed), new HalfEdit(lower, pair),
                new HalfEdit(HalfCell.slabs(null, brick), mixed), new HalfEdit(mixed, lower),
                new HalfEdit(mixed, HalfCell.slabs(null, brick)))) {
            assertEquals(edit, HalfEdit.parse(edit.toString()));
            assertTrue(edit.toString().length() <= BlockChangeC2S.MAX_STATE_CHARS);
        }
        assertEquals(brick, new HalfEdit(lower, mixed).block());
        assertEquals(oak, new HalfEdit(HalfCell.slabs(null, brick), mixed).block());
        assertEquals(brick, new HalfEdit(mixed, lower).block());
        assertEquals(oak, new HalfEdit(mixed, HalfCell.slabs(null, brick)).block());

        int o = oak.getId(), b = brick.getId(), stone = BlockType.STONE.getId();
        for (String bad : new String[]{null, "", "Ground", "half:Y:", "half:Y:" + o + ",0", "half:Y:x,0>0,0",
                "half:Y:" + o + ",0>" + b + ",0", // swapped, not added
                "half:Y:" + o + ",0>0," + o, // moved
                "half:Y:" + o + ",0>" + b + "," + b, // both changed
                "half:Y:" + o + "," + o + ">" + o + ",0", // half a pair
                "half:Y:" + o + "," + b + ">0,0", // an ordinary break
                "half:Y:0,0>" + o + "," + b, "half:Y:0,0>" + o + ",0",
                "half:Y:" + o + ",0>" + o + "," + stone, "half:Y:" + o + ",0>" + o + ",0"}) {
            assertNull(HalfEdit.parse(bad), bad);
        }
    }

    @Test
    void stackedSlabsAreAWholeBlockToStandOn() {
        TestWorld world = new TestWorld(new WorldConfiguration(4, 1), 1L, true);
        try {
            HalfCell[] cells = {HalfCell.slabs(oak, null), HalfCell.slabs(oak, brick), HalfCell.slabs(oak, oak), HalfCell.slabs(null, brick)};
            float[] tops = {0.5f, 1f, 1f, 1f};
            for (int i = 0; i < cells.length; i++) {
                int x = 2 + 2 * i;
                assertTrue(cells[i].write(world, x, 11, 4));
                assertEquals(cells[i], HalfCell.at(world, x, 11, 4));
                assertEquals(tops[i], BlockShape.collisionHeight(world, x, 11, 4), 1e-6f);
                assertEquals(tops[i], world.physics().cellTop(x, 11, 4, x + 0.1f, 4.1f, x + 0.9f, 4.9f, WorldPhysics.SOLID), 1e-6f);
            }
            assertEquals(oak, HalfCell.blockAt(world, 4.5, 11.4, 4.5));
            assertEquals(brick, HalfCell.blockAt(world, 4.5, 11.9, 4.5));
            // Taking the upper slab off clears the state and the collision with it.
            assertTrue(cells[1].broken(true).write(world, 4, 11, 4));
            assertNull(world.getRawBlockStateAt(4, 11, 4));
            assertEquals(0.5f, world.physics().cellTop(4, 11, 4, 4.1f, 4.1f, 4.9f, 4.9f, WorldPhysics.SOLID), 1e-6f);
            assertFalse(HalfCell.at(world, 4, 11, 4).isFull());

            // Two walls are a whole block; without one, its half is open again.
            HalfCell walls = new HalfCell(HalfCell.Axis.X, oakWall, brickWall);
            assertTrue(walls.write(world, 2, 11, 8));
            assertEquals(1f, BlockShape.collisionHeight(world, 2, 11, 8, 2.7, 8.4, 2.9, 8.6), 1e-6f);
            assertEquals(oakWall, HalfCell.blockAt(world, 2.2, 11.9, 8.5));
            assertEquals(brickWall, HalfCell.blockAt(world, 2.8, 11.9, 8.5));
            assertTrue(walls.broken(true).write(world, 2, 11, 8));
            assertEquals(0f, BlockShape.collisionHeight(world, 2, 11, 8, 2.7, 8.4, 2.9, 8.6), 1e-6f);
            assertEquals(0f, world.physics().cellTop(2, 11, 8, 2.7f, 8.4f, 2.9f, 8.6f, WorldPhysics.SOLID), 1e-6f);
            assertEquals(1f, world.physics().cellTop(2, 11, 8, 2.1f, 8.4f, 2.3f, 8.6f, WorldPhysics.SOLID), 1e-6f);
        } finally {
            world.cleanup();
        }
    }
}
