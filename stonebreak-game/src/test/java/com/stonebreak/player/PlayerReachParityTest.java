package com.stonebreak.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_placer;
import com.stonebreak.abi.Scratch;
import com.stonebreak.blocks.BlockPlacing;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenBlockBreaker;
import com.stonebreak.frozen.FrozenBlockPlacementValidator;
import com.stonebreak.frozen.FrozenBlockPlacer;
import com.stonebreak.frozen.FrozenCamera;
import com.stonebreak.frozen.FrozenPhysicsState;
import com.stonebreak.frozen.FrozenPlacementSettling;
import com.stonebreak.frozen.FrozenRaycastEngine;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.player.combat.AttackController;
import com.stonebreak.player.interaction.BlockBreaker;
import com.stonebreak.player.interaction.BlockPlacer;
import com.stonebreak.player.interaction.RaycastEngine;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/** What the player aims at, breaks and places, in C++ against the Java it replaced. The old and the new one each have a world of their own, both alike. */
class PlayerReachParityTest {

    private static final int X = 8, Y = 80, Z = 8;

    @AfterEach
    void resetClock() {
        PlayerCourse.clock(1f / 60, 0f);
    }

    private static final class Old {
        final World world;
        final FrozenPhysicsState state = new FrozenPhysicsState();
        final FrozenCamera camera = new FrozenCamera();
        final Inventory inventory = new Inventory();
        final FrozenRaycastEngine rays;
        final FrozenBlockPlacer placer;
        final FrozenBlockBreaker breaker;

        Old(World world) {
            this.world = world;
            rays = new FrozenRaycastEngine(state, camera, world);
            placer = new FrozenBlockPlacer(state, rays, inventory, new FrozenBlockPlacementValidator(world), world);
            breaker = new FrozenBlockBreaker(rays, inventory, new AttackController(), world);
        }
    }

    private static final class New {
        final World world;
        final PhysicsState state = new PhysicsState();
        final Camera camera = new Camera();
        final Inventory inventory = new Inventory();
        final RaycastEngine rays;
        final BlockPlacer placer;
        final BlockBreaker breaker;

        New(World world) {
            this.world = world;
            rays = new RaycastEngine(state, camera, world);
            placer = new BlockPlacer(state, camera, rays, inventory, world);
            breaker = new BlockBreaker(rays, inventory, new AttackController(), world);
        }
    }

    /** Both stand with their eyes at a point and look at another. */
    private static void stand(Old a, New b, Vector3d eye, Vector3d at, boolean onGround) {
        double feet = eye.y - PlayerCharacter.get().eyeHeight();
        double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)), pitch = (float) Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        a.state.getPosition().set(eye.x, feet, eye.z);
        b.state.getPosition().set(eye.x, feet, eye.z);
        a.state.setOnGround(onGround);
        b.state.setOnGround(onGround);
        a.camera.setYaw(yaw);
        b.camera.setYaw(yaw);
        a.camera.setPitch(pitch);
        b.camera.setPitch(pitch);
    }

    private static void hold(Old a, New b, Item item, String state) {
        a.inventory.setHotbarSlot(0, new ItemStack(item, 5, state));
        b.inventory.setHotbarSlot(0, new ItemStack(item, 5, state));
        a.inventory.setSelectedHotbarSlotIndex(0);
        b.inventory.setSelectedHotbarSlotIndex(0);
    }

    private static String hand(Inventory inventory) {
        StringBuilder out = new StringBuilder();
        for (ItemStack s : inventory.getHotbarSlots()) if (s != null) out.append(s.getBlockTypeId()).append('x').append(s.getCount()).append(s.getState()).append(' ');
        return out.toString();
    }

    /** All there is in the cells about a place. */
    private static String around(World world, int x, int y, int z, int reach) {
        StringBuilder out = new StringBuilder();
        for (int cx = x - reach; cx <= x + reach; cx++) {
            for (int cy = y - reach; cy <= y + reach; cy++) {
                for (int cz = z - reach; cz <= z + reach; cz++) {
                    BlockType type = world.getBlockAt(cx, cy, cz);
                    if (type == BlockType.AIR) continue;
                    out.append(cx).append(' ').append(cy).append(' ').append(cz).append(' ').append(type.name()).append(' ')
                        .append(world.getRawBlockStateAt(cx, cy, cz)).append(' ').append(world.getWaterValueAt(cx, cy, cz)).append(' ')
                        .append(type == BlockType.SNOW ? world.getSnowLayers(cx, cy, cz) : 0).append('\n');
                }
            }
        }
        return out.toString();
    }

    /** The first line that is another one. */
    private static void sameCells(String before, String now, String where) {
        if (before.equals(now)) return;
        List<String> a = before.lines().toList(), b = now.lines().toList();
        assertEquals(a.stream().filter(l -> !b.contains(l)).limit(5).toList(), b.stream().filter(l -> !a.contains(l)).limit(5).toList(), where);
    }

    private static float[] floats(Vector3f v) {
        return new float[] {v.x, v.y, v.z};
    }

    private static void sameRays(Old a, New b, Random random, Map<String, Integer> count) {
        Vector3i hit = a.rays.raycast();
        assertEquals(hit, b.rays.raycast());
        count(count, "block", hit != null);
        if (hit != null) {
            MemorySegment now = b.rays.pick();
            Vector3i beside = a.rays.cellBesideHitSurface();
            try (Scratch s = Scratch.open()) {
                MemorySegment cell = s.ints(0, 0, 0);
                boolean has = PlayerAbi.sbg_ray_beside(now, cell) != 0;
                int[] c = cell.toArray(java.lang.foreign.ValueLayout.JAVA_INT);
                assertEquals(beside, has ? new Vector3i(c[0], c[1], c[2]) : null);
            }
        }
        assertEquals(a.rays.raycast(2.5f), b.rays.raycast(2.5f));
        Vector3i wet = a.rays.raycastIncludingWater();
        assertEquals(wet, b.rays.raycastIncludingWater());
        count(count, "water", wet != null && a.world.getBlockAt(wet.x, wet.y, wet.z) == BlockType.WATER);
        Vector3d eye = a.rays.eyeOrigin();
        assertEquals(eye, b.rays.eyeOrigin());
        Vector3f look = new Vector3f((float) random.nextGaussian(), (float) random.nextGaussian(), (float) random.nextGaussian());
        float far = random.nextFloat() * 30;
        for (boolean leaves : new boolean[] {false, true}) {
            float sight = a.rays.distanceToFirstSolid(eye, look, far, leaves), shot = a.rays.distanceThroughPlants(eye, look, far, leaves);
            assertEquals(Float.floatToRawIntBits(sight), Float.floatToRawIntBits(b.rays.distanceToFirstSolid(eye, look, far, leaves)), eye + " " + look);
            assertEquals(Float.floatToRawIntBits(shot), Float.floatToRawIntBits(b.rays.distanceThroughPlants(eye, look, far, leaves)), eye + " " + look);
            count(count, "plants", shot != sight);
            count(count, "leaves", leaves && sight != a.rays.distanceToFirstSolid(eye, look, far));
        }
        // From behind, as in third person.
        a.camera.setPosition(eye.x - look.x, eye.y + 1, eye.z - look.z);
        b.camera.setPosition(eye.x - look.x, eye.y + 1, eye.z - look.z);
        org.junit.jupiter.api.Assertions.assertArrayEquals(floats(a.rays.aimDirection()), floats(b.rays.aimDirection()), 0f);
        Vector3d tip = random.nextInt(20) == 0 ? null : new Vector3d(eye).add(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
        Vector3d from = a.rays.launchOrigin(tip);
        assertEquals(from, b.rays.launchOrigin(tip));
        count(count, "muzzle", tip != null && from.equals(eye));
    }

    private static void count(Map<String, Integer> count, String what, boolean did) {
        if (did) count.merge(what, 1, Integer::sum);
    }

    private static Vector3d inCourse(Random random) {
        return new Vector3d(random.nextDouble(PlayerCourse.EDGE), PlayerCourse.FLOOR + random.nextDouble(6), random.nextDouble(PlayerCourse.EDGE));
    }

    @Test
    void raysMeetTheSame() {
        Map<String, Integer> count = new TreeMap<>();
        for (int c = 0; c < 3; c++) {
            World world = PlayerCourse.build(50 + c);
            Old a = new Old(world);
            New b = new New(world);
            Random random = new Random(c);
            for (int i = 0; i < 4_000; i++) {
                stand(a, b, inCourse(random), inCourse(random), true);
                sameRays(a, b, random, count);
            }
            world.cleanup();
        }
        for (String what : new String[] {"block", "water", "plants", "leaves", "muzzle"}) assertTrue(count.getOrDefault(what, 0) > 50, what + " of " + count);
    }

    // ---- placing ------------------------------------------------------------------------------------------------------------------------

    private record Ground(BlockType block, String state, int level) {
    }

    private static List<Ground> grounds() {
        List<Ground> out = new ArrayList<>(List.of(new Ground(BlockType.STONE, null, 0), new Ground(BlockType.GRASS, null, 0), new Ground(BlockType.TILLED_DIRT, null, 0),
            new Ground(BlockType.SAND, null, 0), new Ground(BlockType.SNOW, null, 3), new Ground(BlockType.SNOW, null, 8), new Ground(BlockType.LEAVES, null, 0),
            new Ground(BlockType.PALISADE, "palisade:facing=EAST", 0), new Ground(BlockType.WATER, null, 0), new Ground(BlockType.WATER, null, 4)));
        BlockType slab = null, wall = null, stairs = null;
        for (BlockType t : BlockType.values()) {
            if (t.isSlab()) slab = t;
            if (t.fillsHalf() && t.isWall()) wall = t;
            if (t.isStairs()) stairs = t;
        }
        out.add(new Ground(slab, null, 0));
        out.add(new Ground(slab, "half=top", 0));
        out.add(new Ground(wall, "^facing=EAST", 0));
        out.add(new Ground(wall, null, 0));
        out.add(new Ground(stairs, "^facing=SOUTH", 0));
        return out;
    }

    private static void lay(World world, Ground ground, boolean flooded) {
        for (int x = X - 3; x <= X + 3; x++) {
            for (int y = Y - 3; y <= Y + 3; y++) {
                for (int z = Z - 3; z <= Z + 3; z++) {
                    world.setBlockAt(x, y, z, flooded ? BlockType.WATER : BlockType.AIR);
                    world.setBlockStateAt(x, y, z, null);
                }
            }
        }
        world.setBlockAt(X, Y, Z, ground.block, false, ground.state);
        if (ground.block == BlockType.SNOW) world.getSnowLayerManager().setSnowLayers(X, Y, Z, ground.level);
        if (ground.block == BlockType.WATER) world.setWaterValueAt(X, Y, Z, ground.level);
        world.setBlockAt(X, Y - 1, Z + 1, BlockType.STONE); // something for what stands beside it
    }

    /** One click with every block and every item that places one, on every ground, from all six sides. */
    private void clicks(int seed, int grounds, int rounds, Map<String, Integer> count) {
        World before = World.createDetached(new WorldConfiguration(4, 1), 1L), now = World.createDetached(new WorldConfiguration(4, 1), 1L);
        Old a = new Old(before);
        New b = new New(now);
        Random random = new Random(seed);
        List<Item> items = new ArrayList<>(List.of(BlockType.values()));
        items.add(ItemType.BLUEBERRY);
        items.add(ItemType.WHEAT_SEEDS);
        items.add(ItemType.getByObjectId("stonebreak:torch"));
        items.add(ItemType.STICK);
        List<Ground> all = grounds();
        double[][] sides = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int g = 0; g < grounds; g++) {
            for (Item item : items) {
                for (double[] side : sides) {
                    for (int r = 0; r < rounds; r++) {
                        Ground ground = all.get((g + random.nextInt(all.size())) % all.size());
                        boolean flooded = random.nextInt(8) == 0;
                        lay(before, ground, flooded);
                        lay(now, ground, flooded);
                        double far = 0.7 + random.nextDouble(2.5);
                        Vector3d at = new Vector3d(X + 0.15 + random.nextDouble(0.7), Y + 0.15 + random.nextDouble(0.7), Z + 0.15 + random.nextDouble(0.7));
                        Vector3d eye = new Vector3d(X + 0.5 + side[0] * far + random.nextGaussian() * 0.5, Y + 0.5 + side[1] * far + random.nextGaussian() * 0.5,
                            Z + 0.5 + side[2] * far + random.nextGaussian() * 0.5);
                        stand(a, b, eye, at, random.nextInt(3) != 0);
                        hold(a, b, item, null);
                        String was = around(before, X, Y, Z, 3);
                        a.placer.placeBlock();
                        b.placer.placeBlock();
                        String is = around(before, X, Y, Z, 3), where = item.getName() + " on " + ground + " from " + eye + " at " + at;
                        sameCells(is, around(now, X, Y, Z, 3), where);
                        assertEquals(hand(a.inventory), hand(b.inventory), where);
                        boolean placed = !is.equals(was);
                        count(count, "placed", placed);
                        count(count, "refused", !placed);
                        count(count, "half", placed && (is.contains("top=") || is.contains("other=")));
                        count(count, "upper", placed && is.contains("half=top"));
                        count(count, "side torch", placed && is.contains("torch:state=Side"));
                        count(count, "door", placed && is.contains("door:"));
                        count(count, "hanging", placed && is.contains("hanging=true"));
                        count(count, "layer", placed && item == BlockType.SNOW && is.split("SNOW", -1).length == was.split("SNOW", -1).length);
                        count(count, "on full snow", placed && item == BlockType.SNOW && ground.level == 8);
                        count(count, "planted", placed && (item == ItemType.BLUEBERRY || item == ItemType.WHEAT_SEEDS));
                        count(count, "source", placed && item == BlockType.WATER && ground.block == BlockType.WATER);
                    }
                }
            }
        }
        before.cleanup();
        now.cleanup();
    }

    @Test
    void aClickPlacesTheSame() {
        Map<String, Integer> count = new TreeMap<>();
        clicks(1, 1, 1, count);
        assertTrue(count.get("placed") > 100 && count.get("refused") > 50, count.toString());
    }

    @Test
    @Tag("data")
    void everyClickPlacesTheSame() {
        Map<String, Integer> count = new TreeMap<>();
        for (int seed = 0; seed < 2; seed++) clicks(seed, 15, 4, count);
        System.out.println(count);
        for (String what : new String[] {"placed", "refused", "half", "upper", "side torch", "door", "hanging", "layer", "on full snow", "planted", "source"}) {
            assertTrue(count.getOrDefault(what, 0) > 5, what + " of " + count);
        }
    }

    @Test
    void bucketsTakeAndGiveTheSame() {
        World before = PlayerCourse.build(70), now = PlayerCourse.build(70);
        Old a = new Old(before);
        New b = new New(now);
        Random random = new Random(4);
        int changed = 0;
        for (int i = 0; i < 3_000; i++) {
            stand(a, b, inCourse(random), inCourse(random), random.nextBoolean());
            hold(a, b, ItemType.WOODEN_BUCKET, random.nextBoolean() ? ItemType.BUCKET_STATE_WATER : random.nextBoolean() ? ItemType.BUCKET_STATE_EMPTY : null);
            String had = hand(a.inventory);
            a.placer.placeBlock();
            b.placer.placeBlock();
            assertEquals(hand(a.inventory), hand(b.inventory));
            if (!had.equals(hand(a.inventory))) changed++;
            if (i % 100 == 99) sameCells(around(before, 12, PlayerCourse.FLOOR, 12, 12), around(now, 12, PlayerCourse.FLOOR, 12, 12), "click " + i);
        }
        assertTrue(changed > 100, changed + " buckets");
        before.cleanup();
        now.cleanup();
    }

    /** What {@code ServerBlockHandler} and others ask by itself: may it be there. */
    @Test
    void aBlockFitsWhereItDid() {
        World world = PlayerCourse.build(71);
        FrozenBlockPlacementValidator old = new FrozenBlockPlacementValidator(world);
        Random random = new Random(5);
        BlockType[] all = BlockType.values();
        int fits = 0, not = 0;
        for (int i = 0; i < 40_000; i++) {
            BlockType type = all[random.nextInt(all.length)];
            Vector3i at = new Vector3i(random.nextInt(PlayerCourse.EDGE), PlayerCourse.FLOOR - 1 + random.nextInt(6), random.nextInt(PlayerCourse.EDGE));
            Vector3d feet = new Vector3d(at.x + 0.5 + random.nextGaussian(), at.y + random.nextGaussian() * 2, at.z + 0.5 + random.nextGaussian());
            boolean stands = random.nextBoolean();
            boolean was = old.validatePlacement(at, feet, type, stands).canPlace();
            try (Scratch s = Scratch.open()) {
                MemorySegment placer = s.bytes(sbg_placer.BYTES).fill((byte) 0);
                for (int k = 0; k < 3; k++) sbg_placer.set_feet(placer, k, feet.get(k));
                sbg_placer.set_on_ground(placer, stands ? 1 : 0);
                assertEquals(was ? 1 : 0, PlayerAbi.sbg_place_fits(world.handle(), placer, s.ints(at.x, at.y, at.z), type.getId()), type.name() + " " + at + " " + feet);
            }
            if (was) fits++;
            else not++;
        }
        assertTrue(fits > 2_000 && not > 2_000, fits + " fit, " + not + " do not");
        world.cleanup();
    }

    /** The server's word on it, whatever a client proposes. */
    @Test
    void theServerSettlesTheSame() {
        World before = PlayerCourse.build(72), now = PlayerCourse.build(72);
        Random random = new Random(6);
        BlockType[] all = BlockType.values();
        List<BlockType> special = List.of(BlockType.OAK_DOOR, BlockType.PALISADE, BlockType.TORCH_PLACED, BlockType.BLUEBERRY_BUSH, BlockType.LIMESTONE_STALAGMITE, BlockType.LEAVES);
        String[] says = {"", "", "door:state=Open;facing=EAST", "door:", "palisade:facing=WEST", "torch:state=Side;facing=NORTH", "torch:state=Side;facing=EAST",
            "torch:state=Ground;facing=NORTH", "stalagmite:size=3;hanging=true;facing=SOUTH", "half=top", "^facing=EAST", "^facing=NORTH", "half=top^facing=WEST", "nonsense"};
        int refused = 0, echoed = 0, faced = 0;
        for (int i = 0; i < 20_000; i++) {
            int x = random.nextInt(PlayerCourse.EDGE), y = PlayerCourse.FLOOR - 1 + random.nextInt(4), z = random.nextInt(PlayerCourse.EDGE);
            BlockType there = before.getBlockAt(x, y, z), type = random.nextBoolean() ? special.get(random.nextInt(special.size())) : all[random.nextInt(all.length)];
            if (type == BlockType.AIR) continue;
            String had = before.getRawBlockStateAt(x, y, z), proposed = says[random.nextInt(says.length)];
            int water = before.getWaterValueAt(x, y, z), layers = before.getSnowLayers(x, y, z);
            double px = x + random.nextGaussian() * 3, pz = z + random.nextGaussian() * 3;
            float yaw = (float) random.nextGaussian() * 300;
            BlockType prev = random.nextInt(4) == 0 ? BlockType.WATER : random.nextInt(8) == 0 ? type : BlockType.AIR;
            before.setBlockAt(x, y, z, type);
            now.setBlockAt(x, y, z, type);
            FrozenPlacementSettling old = new FrozenPlacementSettling();
            boolean stays = old.settle(new FrozenPlacementSettling.Placer(px, pz, yaw), new FrozenPlacementSettling.Edit(x, y, z, proposed), type, prev, before);
            BlockPlacing.Settled is = BlockPlacing.settle(now, x, y, z, type, prev, proposed, px, pz, yaw);
            String where = type.name() + " \"" + proposed + "\" over " + prev.name();
            assertEquals(!stays, is.refused(), where);
            if (stays) {
                if (is.state() != null) now.setBlockStateAt(x, y, z, is.state());
                if (is.facing() != null) now.setBlockFacing(x, y, z, is.facing());
                assertEquals(before.getRawBlockStateAt(x, y, z), now.getRawBlockStateAt(x, y, z), where);
                assertEquals(old.echoed, is.told(), where);
                if (old.echoed) echoed++;
                if (is.facing() != null) faced++;
            } else {
                refused++;
            }
            for (World w : new World[] {before, now}) {
                w.setBlockAt(x, y, z, there);
                w.setRawBlockStateAt(x, y, z, had);
                if (there == BlockType.WATER) w.setWaterValueAt(x, y, z, water);
                if (there == BlockType.SNOW) w.getSnowLayerManager().setSnowLayers(x, y, z, layers);
            }
        }
        assertTrue(refused > 500 && echoed > 2_000 && faced > 500, refused + " refused, " + echoed + " echoed, " + faced + " faced");
        before.cleanup();
        now.cleanup();
    }

    // ---- breaking -----------------------------------------------------------------------------------------------------------------------

    @Test
    void blocksBreakTheSame() {
        World before = PlayerCourse.build(73), now = PlayerCourse.build(73);
        Old a = new Old(before);
        New b = new New(now);
        Random random = new Random(7);
        List<ItemType> tools = java.util.Arrays.stream(ItemType.values()).filter(ItemType::isTool).toList();
        List<BlockType> halves = List.of(BlockType.getByObjectId("stonebreak:oak_slab"), BlockType.getByObjectId("stonebreak:oak_wall"));
        int broke = 0, high = 0, dropped = 0;
        for (int i = 0; i < 250; i++) {
            Vector3d at = inCourse(random), eye = new Vector3d(at).add(random.nextGaussian(), 1 + random.nextDouble(), random.nextGaussian());
            if (i % 2 == 0) { // two different halves
                BlockType low = random.nextBoolean() ? halves.get(0) : halves.get(1);
                String other = low.isSlab() ? "top=stonebreak:stone_brick_slab" : "other=stonebreak:stone_brick_wall^facing=" + (random.nextBoolean() ? "EAST" : "SOUTH");
                for (World w : new World[] {before, now}) w.setBlockAt((int) at.x, (int) at.y, (int) at.z, low, false, other);
            }
            stand(a, b, eye, at, true);
            hold(a, b, random.nextInt(4) == 0 ? BlockType.DIRT : tools.get(random.nextInt(tools.size())), null);
            String was = around(before, (int) at.x, (int) at.y, (int) at.z, 5);
            for (int f = 0; f < 120; f++) {
                PlayerCourse.clock(1f / (20 + random.nextInt(4) * 40), 0f);
                if (random.nextInt(60) != 0) { // or the button slips
                    a.breaker.startBreaking();
                    b.breaker.startBreaking();
                } else {
                    dropped++;
                }
                if (random.nextInt(60) == 0) {
                    float turn = (float) random.nextGaussian() * 10;
                    a.camera.processMouseMovement(turn, 0);
                    b.camera.processMouseMovement(turn, 0);
                }
                same(a, b);
                if (a.breaker.isBreakingHighHalf()) high++;
                a.breaker.update();
                b.breaker.update();
                same(a, b);
            }
            a.breaker.stopBreaking();
            b.breaker.stopBreaking();
            String is = around(before, (int) at.x, (int) at.y, (int) at.z, 5);
            sameCells(is, around(now, (int) at.x, (int) at.y, (int) at.z, 5), "break " + i);
            if (!is.equals(was)) broke++;
        }
        assertTrue(broke > 50 && high > 20 && dropped > 50, broke + " broke, " + high + " high, " + dropped + " dropped");
        before.cleanup();
        now.cleanup();
    }

    private static void same(Old a, New b) {
        assertEquals(a.breaker.getBreakingBlock(), b.breaker.getBreakingBlock());
        assertEquals(Float.floatToRawIntBits(a.breaker.getBreakingProgress()), Float.floatToRawIntBits(b.breaker.getBreakingProgress()));
        assertEquals(a.breaker.isBreakingHighHalf(), b.breaker.isBreakingHighHalf());
    }
}
