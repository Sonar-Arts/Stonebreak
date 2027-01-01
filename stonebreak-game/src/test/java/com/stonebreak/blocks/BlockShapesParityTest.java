package com.stonebreak.blocks;

import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.anim.AnimatedBlockShapes;
import com.stonebreak.blocks.drops.BlockDropTables;
import com.stonebreak.blocks.multipart.MultipartRegistry;
import com.stonebreak.blocks.multipart.MultipartShape;
import com.stonebreak.blocks.stairs.StairShape;
import com.stonebreak.blocks.stalagmite.Stalagmite;
import com.stonebreak.blocks.stalagmite.StalagmiteShape;
import com.stonebreak.blocks.stalagmite.StalagmiteState;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.frozen.FrozenAnimatedBlockShapes;
import com.stonebreak.frozen.FrozenBlockDropTables;
import com.stonebreak.frozen.FrozenBlockShape;
import com.stonebreak.frozen.FrozenBrokenDrops;
import com.stonebreak.frozen.FrozenMultipartRegistry;
import com.stonebreak.frozen.FrozenMultipartShape;
import com.stonebreak.frozen.FrozenStairShape;
import com.stonebreak.frozen.FrozenStalagmite;
import com.stonebreak.frozen.FrozenStalagmiteShape;
import com.stonebreak.frozen.FrozenStalagmiteState;
import com.stonebreak.frozen.FrozenTorchBlock;
import com.stonebreak.frozen.FrozenTorchState;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.World;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The space blocks take, what holds what, and what they drop: libstonebreak against the Java before it (#479), to the last bit. */
class BlockShapesParityTest {

    private static String text(List<float[]> boxes) {
        return boxes.stream().map(Arrays::toString).toList().toString();
    }

    @Test
    void stepsOfStairsSlabsAndWalls() {
        Random r = new Random(1);
        for (BlockType type : BlockType.values()) {
            if (!type.collidesByModel()) continue;
            FrozenStairShape was = FrozenStairShape.of(type);
            StairShape is = StairShape.of(type);
            for (int f = -1; f < 4; f++) {
                Facing facing = f < 0 ? null : Facing.values()[f];
                assertEquals(text(was.cellBoxes(facing)), text(is.cellBoxes(facing)), type + " " + facing);
                for (int i = 0; i < 100; i++) {
                    float x = r.nextFloat() * 1.4f - 0.2f, z = r.nextFloat() * 1.4f - 0.2f, w = r.nextFloat() * 0.6f, d = r.nextInt(4) == 0 ? 0f : r.nextFloat() * 0.6f;
                    assertEquals(was.maxHeightIn(facing, x, z, x + w, z + d), is.maxHeightIn(facing, x, z, x + w, z + d), type + " " + facing);
                }
            }
        }
    }

    @Test
    void shapesOfTheNeighbours() {
        int found = 0;
        for (BlockType type : BlockType.values()) {
            FrozenMultipartShape was = FrozenMultipartRegistry.of(type);
            MultipartShape is = MultipartRegistry.of(type);
            assertEquals(was == null, is == null, type.name());
            if (was == null) continue;
            found++;
            assertEquals(was.parts().toString(), is.parts().toString());
            assertEquals(was.partStates(), is.partStates());
            assertEquals(was.atomCount(), is.atomCount());
            assertEquals(was.hasBoxes(), is.hasBoxes());
            for (int a = 0; a < is.atomCount(); a++) {
                assertEquals(was.atomSide(a) + " " + was.atomTest(a) + Arrays.toString(was.atomIds(a)), is.atomSide(a) + " " + is.atomTest(a) + Arrays.toString(is.atomIds(a)));
            }
            for (int p = 0; p < is.parts().size(); p++) assertEquals(was.partCare(p) + " " + was.partWant(p), is.partCare(p) + " " + is.partWant(p));
            for (int turns = 0; turns < 4; turns++) {
                for (int m = 0; m < was.maskCount(); m++) assertArrayEquals(was.boxes(m, turns), is.boxes(m, turns), type + " mask " + m);
            }
        }
        assertEquals(FrozenMultipartRegistry.all().stream().map(FrozenMultipartShape::owner).toList(), MultipartRegistry.all().stream().map(MultipartShape::owner).toList());
        assertTrue(found > 3, "only " + found);
    }

    @Test
    void stalagmitesAndAnimatedBlocks() {
        for (int size = 1; size <= 3; size++) {
            for (Facing f : Facing.values()) {
                for (boolean hanging : new boolean[]{false, true}) {
                    assertEquals(text(FrozenStalagmiteShape.placedBoxes(new FrozenStalagmiteState(size, hanging, f))),
                        text(StalagmiteShape.placedBoxes(new StalagmiteState(size, hanging, f))));
                }
            }
        }
        for (BlockType type : BlockType.values()) {
            if (!type.hasClips()) continue;
            List<String> states = new ArrayList<>(com.stonebreak.blocks.registry.BlockRegistry.getInstance().getById(type.getId()).orElseThrow().sboData().states()
                .stream().map(s -> s.name()).toList());
            states.add("NoSuchState");
            for (String state : states) {
                assertArrayEquals(FrozenAnimatedBlockShapes.settledModelAabb(type, state), AnimatedBlockShapes.settledModelAabb(type, state), type + " " + state);
                for (String raw : new String[]{null, state, "x:state=" + state + ";y=1", "^anim=" + state, "door:state=Open^anim=" + state + ",facing=EAST"}) {
                    assertEquals(FrozenAnimatedBlockShapes.plainRenderState(type, raw), AnimatedBlockShapes.plainRenderState(type, raw), type + " " + raw);
                }
            }
        }
    }

    /** A small world of what has a shape of its own, in random states. */
    private static final class Cells {
        static final int SIZE = 8;
        final Map<Vector3i, BlockType> blocks = new HashMap<>();
        final Map<Vector3i, String> states = new HashMap<>();
        final World world = Mockito.mock(World.class, call -> {
            Object[] a = call.getArguments();
            Vector3i at = a.length >= 3 && a[0] instanceof Number x && a[1] instanceof Number y && a[2] instanceof Number z ? new Vector3i(x.intValue(), y.intValue(), z.intValue()) : null;
            return switch (call.getMethod().getName()) {
                case "getBlockAt" -> blocks.getOrDefault(at, at.y < 0 ? null : BlockType.AIR);
                case "getRawBlockStateAt" -> states.get(at);
                case "getBlockStateAt" -> BlockMeta.payload(states.get(at));
                case "getSnowHeight" -> 0.125f * (1 + Math.floorMod(at.x + at.z, 8));
                default -> Mockito.RETURNS_DEFAULTS.answer(call);
            };
        });

        Cells(Random r) {
            BlockType[] kinds = {BlockType.AIR, BlockType.STONE, BlockType.SNOW, BlockType.TILLED_DIRT, BlockType.PALISADE, BlockType.VULTURE_NEST, BlockType.OAK_STAIRS, BlockType.LEAVES,
                BlockType.TORCH_PLACED, BlockType.OAK_DOOR, BlockType.WATER, BlockType.LIMESTONE_STALAGMITE, BlockType.ROSE,
                BlockStateParityTest.HALVES[r.nextInt(BlockStateParityTest.HALVES.length)], BlockStateParityTest.HALVES[r.nextInt(BlockStateParityTest.HALVES.length)]};
            for (int x = 0; x < SIZE; x++) for (int y = 0; y < SIZE; y++) for (int z = 0; z < SIZE; z++) {
                BlockType type = kinds[r.nextInt(kinds.length)];
                blocks.put(new Vector3i(x, y, z), type);
                String state = r.nextInt(6) == 0 ? BlockStateParityTest.random(r) : own(type, r);
                if (state != null) states.put(new Vector3i(x, y, z), state);
            }
        }

        private static String own(BlockType type, Random r) {
            Facing f = Facing.values()[r.nextInt(4)];
            if (type == BlockType.TORCH_PLACED) return (r.nextInt(3) == 0 ? TorchState.ground() : TorchState.side(f)).toStateString();
            if (type == BlockType.PALISADE) return "palisade:facing=" + f;
            if (type.fillsHalf() && r.nextInt(3) == 0) return BlockMeta.withFacing((type.isSlab() ? "top=" : "other=") + type.objectId(), f);
            return r.nextInt(3) == 0 ? null : BlockMeta.withFacing(null, f);
        }
    }

    @Test
    void howHighACellIsAndWhatHoldsATorch() {
        Random r = new Random(4);
        for (int round = 0; round < 4; round++) {
            World world = new Cells(r).world;
            for (int i = 0; i < 2500; i++) {
                int x = r.nextInt(Cells.SIZE), y = r.nextInt(Cells.SIZE + 1) - 1, z = r.nextInt(Cells.SIZE);
                String where = world.getBlockAt(x, y, z) + " " + world.getRawBlockStateAt(x, y, z);
                assertEquals(FrozenBlockShape.collisionHeight(world, x, y, z), BlockShape.collisionHeight(world, x, y, z), where);
                double x0 = x + r.nextDouble() * 1.6 - 0.6, z0 = z + r.nextDouble() * 1.6 - 0.6, x1 = x0 + r.nextDouble() * 0.7, z1 = z0 + r.nextDouble() * 0.7;
                assertEquals(FrozenBlockShape.collisionHeight(world, x, y, z, x0, z0, x1, z1), BlockShape.collisionHeight(world, x, y, z, x0, z0, x1, z1), where);

                boolean gone = r.nextBoolean();
                assertEquals(FrozenTorchBlock.findUnsupported(world, x, y, z, gone), TorchBlock.findUnsupported(world, x, y, z, gone), where);
                String torch = r.nextBoolean() ? "torch:state=Side;facing=" + Facing.values()[r.nextInt(4)] : null;
                assertEquals(FrozenTorchBlock.isSupported(world, x, y, z, FrozenTorchState.parse(torch)), TorchBlock.isSupported(world, x, y, z, TorchState.parse(torch)), where);
                Vector3i hit = new Vector3i(x, y, z), at = new Vector3i(x + r.nextInt(3) - 1, y + r.nextInt(3) - 1, z);
                FrozenTorchState was = FrozenTorchBlock.placementState(world, hit, at);
                TorchState is = TorchBlock.placementState(world, hit, at);
                assertEquals(was == null ? null : was.toStateString(), is == null ? null : is.toStateString(), where);
            }
        }
    }

    /** One column of cells, for both sides. */
    private static final class Column implements Stalagmite.Cells, FrozenStalagmite.Cells {
        final BlockType[] blocks = new BlockType[16];
        final String[] states = new String[16];

        Column() {
            Arrays.fill(blocks, BlockType.AIR);
        }

        @Override public BlockType block(int x, int y, int z) { return y >= 0 && y < 16 ? blocks[y] : BlockType.STONE; }
        @Override public String state(int x, int y, int z) { return y >= 0 && y < 16 ? states[y] : null; }
        @Override public void set(int x, int y, int z, BlockType block, String state) {
            blocks[y] = block;
            states[y] = block == BlockType.AIR ? null : state;
        }
        String text() { return Arrays.toString(blocks) + Arrays.toString(states); }
    }

    @Test
    void stalagmitesStandGrowAndFallAlike() {
        Random r = new Random(5);
        for (int round = 0; round < 300; round++) {
            Column a = new Column(), b = new Column();
            for (int step = 0; step < 30; step++) {
                int y = r.nextInt(16);
                int what = r.nextInt(5);
                if (what == 0) {
                    int size = 1 + r.nextInt(3);
                    boolean hanging = r.nextBoolean();
                    if (y + (hanging ? -size : size) < -1 || y + (hanging ? -size : size) > 16) continue;
                    Facing f = Facing.values()[r.nextInt(4)];
                    FrozenStalagmite.place(a, 0, y, 0, new FrozenStalagmiteState(size, hanging, f));
                    Stalagmite.place(b, 0, y, 0, new StalagmiteState(size, hanging, f));
                } else if (what == 1) {
                    if (y == 0 || y == 15) continue;
                    assertEquals(FrozenStalagmite.canGrow(a, 0, y, 0), Stalagmite.canGrow(b, 0, y, 0));
                    int next = FrozenStalagmite.anchorY(a, 0, y, 0);
                    if (next < 3 || next > 12) continue;
                    assertEquals(FrozenStalagmite.grow(a, 0, y, 0), Stalagmite.grow(b, 0, y, 0));
                } else {
                    boolean one = a.blocks[y] == BlockType.LIMESTONE_STALAGMITE;
                    a.set(0, y, 0, BlockType.AIR, null);
                    b.set(0, y, 0, BlockType.AIR, null);
                    var was = FrozenStalagmite.breakAt(a, 0, y, 0, one);
                    var is = Stalagmite.breakAt(b, 0, y, 0, one);
                    assertEquals(was.removed() + " " + was.fallenAnchors(), is.removed() + " " + is.fallenAnchors());
                }
                assertEquals(a.text(), b.text());
                for (int k = 0; k < 16; k++) assertEquals(FrozenStalagmite.anchorY(a, 0, k, 0), Stalagmite.anchorY(b, 0, k, 0));
            }
        }
    }

    @Test
    void whatEveryBlockDropsWithEveryTool() {
        Random seeds = new Random(6);
        List<ItemType> tools = new ArrayList<>(Arrays.asList(ItemType.values()).stream().filter(ItemType::isTool).toList());
        tools.add(null);
        tools.add(ItemType.STICK);
        String[] states = {null, "blueberry_bush:state=Berries_Ripe", "blueberry_bush:state=Mature;grow=5", "wheat_crop:state=Ripe", "wheat_crop:state=Tall", "Lit"};
        for (BlockType type : BlockType.values()) {
            for (ItemType tool : tools) {
                for (int i = 0; i < 6; i++) {
                    long seed = seeds.nextLong();
                    Random a = new Random(seed), b = new Random(seed);
                    String state = states[i];
                    var was = FrozenBrokenDrops.of(type, state, tool, i, a);
                    var is = BlockDropTables.broken(type, state, tool, i, b);
                    assertEquals(was.stream().map(d -> d.item() + " " + d.count()).toList(), is.stream().map(d -> d.item() + " " + d.count()).toList(), type + " " + tool + " " + state);
                    var table = FrozenBlockDropTables.roll(type, tool, a);
                    var now = BlockDropTables.roll(type, tool, b);
                    assertEquals(table == null ? null : table.toString(), now == null ? null : now.toString(), type + " " + tool);
                    assertEquals(a.nextLong(), b.nextLong(), "as many dice were thrown for " + type);
                }
            }
        }
    }
}
