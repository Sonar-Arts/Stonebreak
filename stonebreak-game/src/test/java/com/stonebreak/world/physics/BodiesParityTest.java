package com.stonebreak.world.physics;

import com.openmason.engine.physics.FluidSample;
import com.openmason.engine.physics.PhysicsWorld;
import com.openmason.engine.physics.RayHit;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.stalagmite.Stalagmite;
import com.stonebreak.blocks.stalagmite.StalagmiteState;
import com.stonebreak.frozen.FrozenBlockOpacity;
import com.stonebreak.frozen.FrozenStonebreakBlockTable;
import com.stonebreak.frozen.FrozenWorldPhysics;
import com.stonebreak.world.World;
import com.stonebreak.world.lighting.BlockOpacity;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.StonebreakBlockTable;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the blocks are to the physics and to the mesher, in C++ against the Java it replaced. */
class BodiesParityTest {

    private static final int EDGE = 20, LOW = 64;

    /** Every block in random company, with random states, water levels and layers of snow. */
    private static World mess(long seed) {
        World world = World.createDetached(new WorldConfiguration(4, 1), 1L);
        Random random = new Random(seed);
        BlockType[] all = BlockType.values();
        String[] states = {null, "^facing=EAST", "^facing=SOUTH", "half=top", "facing=WEST", "^facing=WEST", "top=stonebreak:stone_slab", "other=stonebreak:stone_wall",
            "door:state=Open;facing=EAST", "palisade:facing=SOUTH"};
        for (int x = 0; x < EDGE; x++) {
            for (int z = 0; z < EDGE; z++) {
                for (int y = LOW; y < LOW + EDGE; y++) {
                    if (random.nextInt(3) == 0) continue;
                    BlockType type = random.nextInt(4) == 0 ? BlockType.WATER : all[random.nextInt(all.length)];
                    world.setBlockRaw(x, y, z, type);
                    if (type == BlockType.WATER) world.setWaterValueAt(x, y, z, random.nextInt(17));
                    else if (type == BlockType.SNOW) world.getSnowLayerManager().putRaw(x, y, z, random.nextInt(1, 9));
                    else if (random.nextBoolean()) world.setRawBlockStateAt(x, y, z, states[random.nextInt(states.length)]);
                }
            }
        }
        for (int i = 0; i < 12; i++) {
            int x = random.nextInt(EDGE), z = random.nextInt(EDGE), y = LOW + 4 + random.nextInt(EDGE - 8);
            Stalagmite.place(Stalagmite.of(world), x, y, z, new StalagmiteState(random.nextInt(1, 4), random.nextBoolean(),
                com.openmason.engine.model.Facing.values()[random.nextInt(4)]));
        }
        return world;
    }

    private static boolean same(PhysicsWorld a, PhysicsWorld b, double ox, double oy, double oz, double dx, double dy, double dz, int mask, int fluids) {
        RayHit x = new RayHit(), y = new RayHit();
        boolean hit = a.raycast(ox, oy, oz, dx, dy, dz, 40, mask, fluids, x);
        assertEquals(hit, b.raycast(ox, oy, oz, dx, dy, dz, 40, mask, fluids, y));
        if (hit) assertEquals(text(x), text(y));
        return hit;
    }

    /** All of its public numbers. */
    private static String text(Object of) {
        StringBuilder out = new StringBuilder();
        for (var f : of.getClass().getFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            try {
                out.append(f.getName()).append('=').append(f.get(of)).append(' ');
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
        return out.toString();
    }

    @Test
    void everyCellIsTheSameToTheEngine() {
        World world = mess(7);
        FrozenWorldPhysics old = FrozenWorldPhysics.create(world);
        PhysicsWorld was = old.engine(), is = world.physics().engine();
        int[] masks = {WorldPhysics.PLAYER_MASK, WorldPhysics.MOB_MASK, WorldPhysics.PICK_MASK, WorldPhysics.PROJECTILE_MASK, WorldPhysics.LEAVES, WorldPhysics.LOG,
            WorldPhysics.SHOT, WorldPhysics.SIGHT_THROUGH_PLANTS_MASK, WorldPhysics.DOOR_CELL, WorldPhysics.SOLID};
        Random random = new Random(8);
        int hits = 0, currents = 0;
        for (int x = -1; x <= EDGE; x++) {
            for (int z = -1; z <= EDGE; z++) {
                for (int y = LOW - 1; y <= LOW + EDGE; y++) {
                    String where = x + " " + y + " " + z + " " + world.getBlockAt(x, y, z).name() + " " + world.getRawBlockStateAt(x, y, z);
                    for (int mask : masks) assertEquals(was.cellTop(x, y, z, mask), is.cellTop(x, y, z, mask), where + " mask " + mask);
                    assertEquals(was.cellTop(x, y, z, x + 0.1, z + 0.6, x + 0.3, z + 0.9, WorldPhysics.SOLID),
                        is.cellTop(x, y, z, x + 0.1, z + 0.6, x + 0.3, z + 0.9, WorldPhysics.SOLID), where);
                    FluidSample a = new FluidSample(), b = new FluidSample();
                    // Twice: in Java, a fluid that was defined while the cache filled went through the memory of the answer.
                    was.measureFluid(x + 0.5, y, z + 0.5, 1.8f, 0.3f, y, 1.8f, WorldPhysics.WATER, a);
                    was.measureFluid(x + 0.5, y, z + 0.5, 1.8f, 0.3f, y, 1.8f, WorldPhysics.WATER, a);
                    is.measureFluid(x + 0.5, y, z + 0.5, 1.8f, 0.3f, y, 1.8f, WorldPhysics.WATER, b);
                    assertEquals(text(a), text(b), where);
                    if (a.flowX != 0) currents++;
                }
            }
        }
        for (int i = 0; i < 20_000; i++) {
            double dx = random.nextGaussian(), dy = random.nextGaussian(), dz = random.nextGaussian(), l = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (same(was, is, random.nextDouble(EDGE), LOW + random.nextDouble(EDGE), random.nextDouble(EDGE), dx / l, dy / l, dz / l, masks[i % masks.length], i % 2)) hits++;
        }
        assertTrue(hits > 10_000 && currents > 500, hits + " hits, " + currents + " currents");
        old.close();
        world.cleanup();
    }

    /** A stubbed world has no native cells: they are asked for one at a time, and the answers are the same. */
    @Test
    void askedOneByOneTheCellsAreTheSame() {
        World world = mess(9);
        WorldPhysics asked = WorldPhysics.overAccessors(world);
        PhysicsWorld a = asked.engine(), b = world.physics().engine();
        for (int x = 0; x < EDGE; x++) {
            for (int z = 0; z < EDGE; z++) {
                for (int y = LOW; y < LOW + EDGE; y++) {
                    for (int mask : new int[]{WorldPhysics.SOLID, WorldPhysics.PICK, WorldPhysics.SHOT}) assertEquals(a.cellTop(x, y, z, mask), b.cellTop(x, y, z, mask));
                }
            }
        }
        asked.close();
        world.cleanup();
    }

    @Test
    void theMesherIsToldTheSame() {
        Random random = new Random(5);
        for (int round = 0; round < 20; round++) {
            Boolean[] cube = round == 0 ? null : new Boolean[random.nextInt(StonebreakBlockTable.maxId() + 1)];
            boolean[] relief = round == 1 ? null : new boolean[random.nextInt(StonebreakBlockTable.maxId() + 1)];
            if (cube != null) for (int i = 0; i < cube.length; i++) cube[i] = random.nextInt(3) == 0 ? null : (Boolean) random.nextBoolean();
            if (relief != null) for (int i = 0; i < relief.length; i++) relief[i] = random.nextBoolean();
            assertArrayEquals(FrozenStonebreakBlockTable.flags(cube, relief), StonebreakBlockTable.flags(cube, relief));
        }
        for (BlockType type : BlockType.values()) assertEquals(FrozenBlockOpacity.isOpaque(type), BlockOpacity.isOpaque(type), type.name());
    }

    /** The unseen faces: the same quads come out of a cube in which everything stands beside everything. */
    @Test
    void theSameFacesGoUnseen() {
        World world = mess(11);
        CubeWorld other = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y, 0, null);
        FrozenStonebreakBlockTable.apply(other);
        long quads = 0;
        for (var cube : world.getLoadedCubes()) {
            var p = cube.pos();
            other.decode(p.x(), p.y(), p.z(), world.voxels().encode(p.x(), p.y(), p.z(), CubeWorld.PARTS_SAVED));
        }
        for (var cube : world.getLoadedCubes()) {
            var p = cube.pos();
            byte[] is = mesh(world.voxels(), p), was = mesh(other, p);
            assertArrayEquals(was, is, p.toString());
            quads += is.length;
        }
        assertTrue(quads > 50_000, "little was drawn: " + quads);
        other.close();
        world.cleanup();
    }

    /** The lists of a mesh (one for the thread) as bytes. */
    private static byte[] mesh(CubeWorld world, com.openmason.engine.voxel.world.CubePos p) {
        var mesh = world.meshCube(p.x(), p.y(), p.z(), 0);
        var out = new java.io.ByteArrayOutputStream();
        for (var list : java.util.List.of(mesh.opaque(), mesh.cutout(), mesh.translucent(), mesh.hostCells())) {
            out.writeBytes(list.toArray(java.lang.foreign.ValueLayout.JAVA_BYTE));
        }
        return out.toByteArray();
    }
}
