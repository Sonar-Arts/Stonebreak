package com.stonebreak.player;

import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.stalagmite.Stalagmite;
import com.stonebreak.blocks.stalagmite.StalagmiteState;
import com.stonebreak.core.Game;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;

import java.lang.reflect.Field;
import java.util.Random;

/** Ground to try a player on, with everything a body can walk on, bump into, swim in and aim at; and the game's clock, set by hand. */
final class PlayerCourse {

    static final int EDGE = 24, FLOOR = 64;

    private static final BlockType[] STAIRS = named("STAIRS"), SLABS = named("SLAB"), WALLS = named("WALL");

    private PlayerCourse() {
    }

    private static BlockType[] named(String part) {
        return java.util.Arrays.stream(BlockType.values()).filter(t -> part.equals("STAIRS") ? t.isStairs() : part.equals("SLAB") ? t.isSlab() : t.isWall())
            .toArray(BlockType[]::new);
    }

    /** The same one for the same seed. */
    static World build(long seed) {
        World world = World.createDetached(new WorldConfiguration(4, 1), 1L);
        Random random = new Random(seed);
        for (int x = -2; x < EDGE + 2; x++) {
            for (int z = -2; z < EDGE + 2; z++) {
                boolean rim = x < 0 || z < 0 || x >= EDGE || z >= EDGE;
                for (int y = FLOOR - 4; y <= FLOOR + (rim ? 8 : 0); y++) world.setBlockRaw(x, y, z, BlockType.STONE);
            }
        }
        pool(world, random, 2, 2, 8);
        pool(world, random, 14, 13, 7);
        for (int i = 0; i < 260; i++) {
            int x = random.nextInt(EDGE), z = random.nextInt(EDGE), y = top(world, x, z) + 1;
            if (y > FLOOR + 4) continue;
            if (random.nextInt(6) == 0) y += 2; // over a head
            feature(world, random, x, y, z);
        }
        return world;
    }

    private static int top(World world, int x, int z) {
        int y = FLOOR + 6;
        while (world.getBlockAt(x, y, z) == BlockType.AIR) y--;
        return y;
    }

    private static void pool(World world, Random random, int x0, int z0, int size) {
        for (int x = x0; x < x0 + size; x++) {
            for (int z = z0; z < z0 + size; z++) {
                for (int y = FLOOR - 2; y <= FLOOR; y++) {
                    world.setBlockRaw(x, y, z, BlockType.WATER);
                    world.setWaterValueAt(x, y, z, y < FLOOR ? (random.nextInt(8) == 0 ? 8 : 0) : Math.min(7, x - x0));
                }
            }
        }
    }

    private static <T> T any(Random random, T[] of) {
        return of[random.nextInt(of.length)];
    }

    private static void feature(World world, Random random, int x, int y, int z) {
        String facing = any(random, new String[] {"NORTH", "WEST", "SOUTH", "EAST"});
        switch (random.nextInt(17)) {
            case 0, 1 -> world.setBlockAt(x, y, z, any(random, STAIRS), false, "^facing=" + facing);
            case 2, 3 -> world.setBlockAt(x, y, z, any(random, SLABS), false, any(random, new String[] {null, "half=top", "top=stonebreak:stone_brick_slab"}));
            case 4 -> world.setBlockAt(x, y, z, any(random, WALLS), false, "^facing=" + facing);
            case 5, 6 -> {
                world.setBlockAt(x, y, z, BlockType.SNOW);
                world.getSnowLayerManager().setSnowLayers(x, y, z, random.nextInt(1, 9));
            }
            case 7 -> world.setBlockAt(x, y, z, BlockType.OAK_DOOR, false, "door:state=" + (random.nextBoolean() ? "Open" : "Closed") + ";facing=" + facing);
            case 8, 13, 14 -> world.setBlockAt(x, y, z, BlockType.CACTUS);
            case 9 -> world.setBlockAt(x, y, z, any(random, new BlockType[] {BlockType.PALISADE, BlockType.LEAVES, BlockType.TILLED_DIRT, BlockType.CHEST}));
            case 10 -> world.setBlockAt(x, y, z, BlockType.TORCH_PLACED, false, "torch:state=Ground;facing=NORTH");
            case 11 -> Stalagmite.place(Stalagmite.of(world), x, y, z, new StalagmiteState(random.nextInt(1, 4), false, Facing.values()[random.nextInt(4)]));
            case 12 -> world.setBlockAt(x, y, z, any(random, new BlockType[] {BlockType.ROSE, BlockType.WHEAT_CROP, BlockType.BEDROLL, BlockType.ICE}));
            default -> world.setBlockAt(x, y, z, BlockType.STONE);
        }
    }

    /** The frame's length, and the seconds since the game began. */
    static void clock(float dt, float time) {
        Game game = Game.getInstance();
        Game.setDeltaTimeForTesting(dt);
        try {
            Field total = Game.class.getDeclaredField("totalTimeElapsed");
            total.setAccessible(true);
            total.setFloat(game, time);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
