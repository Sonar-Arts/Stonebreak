package com.stonebreak.vehicles;

import com.stonebreak.abi.VehiclesAbi;
import com.stonebreak.abi.VehiclesAbi.sbg_stroke;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenVehicles;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The dinghy against the Java it was ({@link FrozenVehicles}): every value of every tick, to the last bit. */
class BoatParityTest {

    private static final int EDGE = 28, FLOOR = 64;
    private static final float[] ODD = {0f, -0f, 1f, -1f, 0.5f, -0.5f, 2f, -3f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 1e-7f, 0.25f, -0.25f, 0.75f};

    private static BlockType[] shaped() {
        return Arrays.stream(BlockType.values()).filter(t -> t.isStairs() || t.isSlab() || t.isWall() || t == BlockType.STONE || t == BlockType.ICE
            || t == BlockType.PALISADE || t == BlockType.CACTUS || t == BlockType.OAK_DOOR || t == BlockType.ROSE).toArray(BlockType[]::new);
    }

    /** A lake with runs, falls and shallows, banks of everything, and things that stand in it and hang over it. */
    static World lake(long seed) {
        World world = World.createDetached(new WorldConfiguration(4, 1), 1L);
        Random random = new Random(seed);
        BlockType[] shaped = shaped();
        for (int x = -2; x < EDGE + 2; x++) {
            for (int z = -2; z < EDGE + 2; z++) {
                boolean rim = x < 0 || z < 0 || x >= EDGE || z >= EDGE;
                boolean land = rim || x < 4 || z > EDGE - 5;
                for (int y = FLOOR - 5; y <= FLOOR + (rim ? 7 : 0); y++) world.setBlockRaw(x, y, z, BlockType.STONE);
                if (land) continue;
                int deep = 1 + random.nextInt(3);
                boolean runs = x > 15;
                for (int y = FLOOR - deep; y <= FLOOR; y++) {
                    world.setBlockRaw(x, y, z, BlockType.WATER);
                    world.setWaterValueAt(x, y, z, y < FLOOR ? (random.nextInt(9) == 0 ? 8 : 0) : runs ? Math.min(7, x - 15) : 0);
                }
            }
        }
        String[] ways = {"NORTH", "WEST", "SOUTH", "EAST"};
        for (int i = 0; i < 130; i++) {
            int x = random.nextInt(EDGE), z = random.nextInt(EDGE), y = FLOOR + random.nextInt(3);
            if (random.nextInt(8) == 0) {
                world.setBlockAt(x, y, z, BlockType.SNOW);
                world.getSnowLayerManager().setSnowLayers(x, y, z, random.nextInt(1, 9));
            } else {
                world.setBlockAt(x, y, z, shaped[random.nextInt(shaped.length)], false, "^facing=" + ways[random.nextInt(4)]);
            }
        }
        return world;
    }

    static void same(FrozenVehicles.Entity old, com.stonebreak.mobs.entities.Entity now, String where) {
        assertEquals(bits(old.getX(), old.getY(), old.getZ()), bits(now.getX(), now.getY(), now.getZ()), where);
        Vector3f a = old.getVelocity(), b = now.getVelocity();
        assertEquals(bits(a.x, a.y, a.z, old.getYaw(), old.getHealth(), old.getSubmersion(), old.getAge()),
            bits(b.x, b.y, b.z, now.getYaw(), now.getHealth(), now.getSubmersion(), now.getAge()), where);
        assertEquals(old.isOnGround() + " " + old.isInWater() + " " + old.isAlive(), now.isOnGround() + " " + now.isInWater() + " " + now.isAlive(), where);
    }

    static String bits(double... v) {
        StringBuilder s = new StringBuilder();
        for (double d : v) s.append(Long.toHexString(Double.doubleToRawLongBits(d))).append('(').append(d).append(") ");
        return s.toString();
    }

    static String bits(float... v) {
        StringBuilder s = new StringBuilder();
        for (float d : v) s.append(Integer.toHexString(Float.floatToRawIntBits(d))).append('(').append(d).append(") ");
        return s.toString();
    }

    private static void row(Dinghy boat, FrozenVehicles.OarInput oars, float power, float dt) {
        EntityHost.check(VehiclesAbi.sbg_boat_row(boat.handle(), oars.left(), oars.right(), power, dt));
    }

    @Test
    void aRowedAndADriftingBoatMoveAsEver() {
        int afloat = 0, aground = 0, falling = 0, walls = 0, ceilings = 0, carried = 0, ticks = 0;
        for (int w = 0; w < 4; w++) {
            World world = lake(900 + w);
            Random r = new Random(w);
            for (int n = 0; n < 14; n++) {
                Vector3d at = new Vector3d(1 + r.nextDouble() * (EDGE - 2), FLOOR + 1 + r.nextDouble() * 3, 1 + r.nextDouble() * (EDGE - 2));
                float yaw = (r.nextFloat() - 0.5f) * 900;
                FrozenVehicles.Dinghy old = new FrozenVehicles.Dinghy(world, at, yaw);
                Dinghy now = new Dinghy(world, at, yaw);
                boolean drifts = n % 3 == 0;
                FrozenVehicles.OarInput oars = FrozenVehicles.OarInput.IDLE;
                float power = 1;
                for (int t = 0; t < 260; t++) {
                    float dt = r.nextInt(40) == 0 ? 0f : r.nextInt(4) == 0 ? r.nextFloat() * 0.2f : 0.05f;
                    if (r.nextInt(25) == 0) {
                        oars = FrozenVehicles.OarInput.fromKeys(r.nextInt(3) > 0, r.nextInt(4) == 0, r.nextBoolean(), r.nextBoolean());
                        power = FrozenVehicles.DinghyPhysics.rowingPower(1 + r.nextInt(40));
                    }
                    if (r.nextInt(60) == 0) { // knocked about
                        Vector3f push = new Vector3f((r.nextFloat() - 0.5f) * 16, (r.nextFloat() - 0.3f) * 14, (r.nextFloat() - 0.5f) * 16);
                        old.setVelocity(push);
                        now.setVelocity(push);
                    }
                    float before = old.getVelocity().y;
                    if (drifts) {
                        old.update(dt);
                        now.update(dt);
                        assertEquals(bits(old.speedOverWater()), bits(now.speedOverWater()));
                    } else {
                        FrozenVehicles.DinghyPhysics.step(world, old, oars, power, dt);
                        row(now, oars, power, dt);
                    }
                    same(old, now, "world " + w + " boat " + n + " tick " + t + " at " + old.getPosition());
                    Vector3f v = old.getVelocity();
                    ticks++;
                    if (old.getSubmersion() > 0) afloat++;
                    else if (old.isOnGround()) aground++;
                    else falling++;
                    if (v.x == 0 || v.z == 0) walls++;
                    if (before > 1 && v.y == 0 && !old.isOnGround()) ceilings++;
                    if (drifts && old.getSubmersion() > 0 && old.getX() > 16 && v.x != 0) carried++;
                }
            }
        }
        assertEquals(4 * 14 * 260, ticks);
        String seen = "afloat " + afloat + ", aground " + aground + ", falling " + falling + ", walls " + walls + ", ceilings " + ceilings + ", carried " + carried;
        assertTrue(afloat > 2000 && aground > 500 && falling > 200 && walls > 300 && ceilings > 5 && carried > 200, seen);
    }

    @Test
    void oarsPullAndAreSeenToRowAsEver() {
        for (int k = 0; k < 16; k++) {
            FrozenVehicles.OarInput old = FrozenVehicles.OarInput.fromKeys((k & 1) != 0, (k & 2) != 0, (k & 4) != 0, (k & 8) != 0);
            OarInput now = OarInput.fromKeys((k & 1) != 0, (k & 2) != 0, (k & 4) != 0, (k & 8) != 0);
            same(old, now);
        }
        for (float a : ODD) for (float b : ODD) same(new FrozenVehicles.OarInput(a, b), new OarInput(a, b));
        for (int a = -128; a < 128; a++) same(FrozenVehicles.OarInput.decode((byte) a, (byte) (a * 7)), OarInput.decode((byte) a, (byte) (a * 7)));
        for (int s = -50; s < 80; s++) assertEquals(FrozenVehicles.DinghyPhysics.rowingPower(s), VehiclesAbi.sbg_boat_power(s));

        Random r = new Random(4);
        int inStep = 0, resting = 0;
        try (Arena arena = Arena.ofConfined()) {
            var values = arena.allocate(sbg_stroke.BYTES, 8);
            FrozenVehicles.OarStroke old = new FrozenVehicles.OarStroke();
            OarStroke now = new OarStroke(values);
            float left = 0, right = 0;
            for (int t = 0; t < 20_000; t++) {
                if (r.nextInt(40) == 0) {
                    left = ODD[r.nextInt(6)];
                    right = r.nextInt(3) == 0 ? left : ODD[r.nextInt(6)];
                }
                float dt = r.nextInt(50) == 0 ? r.nextFloat() * 2 : r.nextFloat() * 0.05f;
                old.update(new FrozenVehicles.OarInput(left, right), dt);
                now.update(new OarInput(left, right), dt);
                assertEquals(bits(FrozenVehicles.phases(old)),
                    bits(now.leftPhase(), now.rightPhase(), now.leftAmount(), sbg_stroke.get_amount(values, 1)), "tick " + t);
                for (String part : new String[] {"oar_l", "oar_r", "hull", null}) {
                    Vector3f a = old.extraRotationDeg(part), b = now.extraRotationDeg(part);
                    if (a == null) {
                        assertNull(b);
                        resting++;
                    } else {
                        assertEquals(bits(a.x, a.y, a.z), bits(b.x, b.y, b.z));
                    }
                }
                if (left != 0 && left == right) inStep++;
            }
        }
        assertTrue(inStep > 3000 && resting > 41_000, inStep + " " + resting);
    }

    private static void same(FrozenVehicles.OarInput old, OarInput now) {
        assertEquals(bits(old.left(), old.right(), old.thrust(), old.turnRight()), bits(now.left(), now.right(), now.thrust(), now.turnRight()));
        assertEquals(old.encodeLeft() + " " + old.encodeRight() + " " + old.isIdle(), now.encodeLeft() + " " + now.encodeRight() + " " + now.isIdle());
    }

    @Test
    void theHullIsHitWhereItWas() {
        Random r = new Random(11);
        int hits = 0, inside = 0, along = 0;
        for (int i = 0; i < 30_000; i++) {
            Vector3d at = new Vector3d((r.nextDouble() - 0.5) * 1e5, 64 + r.nextDouble() * 9, (r.nextDouble() - 0.5) * 1e5);
            float yaw = r.nextInt(4) == 0 ? 90f * r.nextInt(-4, 5) : (r.nextFloat() - 0.5f) * 800;
            FrozenVehicles.Dinghy old = new FrozenVehicles.Dinghy(null, at, yaw);
            Dinghy now = new Dinghy(null, at, yaw);
            double near = r.nextInt(6) == 0 ? 0.5 : 8;
            Vector3d from = new Vector3d(at).add((r.nextDouble() - 0.5) * near, (r.nextDouble() - 0.3) * near, (r.nextDouble() - 0.5) * near);
            Vector3f to = r.nextInt(5) == 0 ? new Vector3f(r.nextInt(-1, 2), r.nextInt(-1, 2), r.nextInt(-1, 2))
                : new Vector3f((float) (at.x - from.x), (float) (at.y - from.y), (float) (at.z - from.z)).add(r.nextFloat() - 0.5f, r.nextFloat() - 0.5f, r.nextFloat() - 0.5f);
            float a = old.rayIntersect(from, to), b = now.rayIntersect(from, to);
            assertEquals(bits(a), bits(b), "ray " + i);
            if (a < Float.MAX_VALUE) hits++;
            if (a == 0) inside++;
            if (to.x == 0 || to.y == 0 || to.z == 0) along++;
            for (int seat = 0; seat < 2; seat++) {
                Vector3d p = old.seatPosition(seat, new Vector3d()), q = now.seatPosition(seat, new Vector3d());
                assertEquals(bits(p.x, p.y, p.z, old.seatYaw(seat)), bits(q.x, q.y, q.z, now.seatYaw(seat)));
            }
        }
        assertTrue(hits > 8000 && hits < 28_000 && inside > 500 && along > 3000, hits + " " + inside + " " + along);
    }

    @Test
    void hitsAndWhatClientsAreToldAreAsEver() {
        Random r = new Random(12);
        String[] states = {"2,1;p7;e31", "0,0;-;-", "", ";", "1,1", " 2 , -1 ;p3", "+1,-2;e4;e5", "x,1;-;p1", "1,2,3;p1;p2", "200,1;-;-", "-128,127;p-1;e-3", "1,1;;;;", "2;p1;p2", "9,9;pp;e"};
        int broken = 0;
        for (int i = 0; i < 300; i++) {
            FrozenVehicles.Dinghy old = new FrozenVehicles.Dinghy(null, new Vector3d(1, 2, 3), 0f);
            Dinghy now = new Dinghy(null, new Vector3d(1, 2, 3), 0f);
            if (r.nextBoolean()) {
                int hits = r.nextInt(-2, 6);
                old.setHits(hits);
                now.setHits(hits);
            }
            for (int t = 0; t < 30; t++) {
                float dt = r.nextFloat() * 0.2f;
                old.update(dt);
                now.update(dt);
                if (r.nextInt(3) == 0) {
                    boolean a = old.hit();
                    assertEquals(a, now.hit());
                    if (a) broken++;
                }
                if (r.nextInt(3) == 0) {
                    float yaw = r.nextFloat() * 90, left = ODD[r.nextInt(ODD.length)], right = ODD[r.nextInt(ODD.length)];
                    old.applyDriverMove(t, 64.5, -t, yaw, new FrozenVehicles.OarInput(left, right));
                    now.applyDriverMove(t, 64.5, -t, yaw, new OarInput(left, right));
                }
                if (r.nextInt(3) == 0) {
                    String state = states[r.nextInt(states.length)];
                    old.applyNetworkState(state);
                    now.applyNetworkState(state);
                    old.applyNetworkState(null);
                    now.applyNetworkState(null);
                }
                old.updateClientVisuals(dt);
                now.updateClientVisuals(dt);
                same(old, now, "boat " + i + " tick " + t);
                same(old.getOars(), now.getOars());
                assertEquals(old.networkVisualState(), now.networkVisualState());
                for (int seat = 0; seat < 2; seat++) assertEquals(old.seatToken(seat), now.seatToken(seat));
                Vector3f a = old.getStroke().extraRotationDeg("oar_l"), b = now.getStroke().extraRotationDeg("oar_l");
                assertEquals(a == null ? "" : bits(a.x, a.y, a.z), b == null ? "" : bits(b.x, b.y, b.z));
            }
        }
        assertTrue(broken > 100, "" + broken);
    }

    @Test
    void aBoatIsPutDownWhereItWas() {
        World world = lake(77);
        EntityManager boats = new EntityManager(world);
        int water = 0, land = 0, none = 0;
        for (int x = 0; x < EDGE; x++) {
            for (int z = 0; z < EDGE; z++) {
                for (int y = FLOOR - 3; y < FLOOR + 4; y++) {
                    Vector3i hit = new Vector3i(x, y, z);
                    Vector3d old = FrozenVehicles.placement(world, hit), now = VehicleInteraction.placement(boats, hit);
                    assertEquals(old == null ? "" : bits(old.x, old.y, old.z), now == null ? "" : bits(now.x, now.y, now.z), hit.toString());
                    if (old == null) none++;
                    else if (world.getBlockAt(x, y, z) == BlockType.WATER) water++;
                    else land++;
                }
            }
        }
        assertTrue(water > 500 && land > 500 && none > 500, water + " " + land + " " + none);
    }
}
