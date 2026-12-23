package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.mobs.vulture.VultureChick;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Nests in a real (detached) world: built where the ledger says, saved with their cube, their birds
 * brought out once and brought back when due.
 */
class VultureNestRegistryTest {

    private static final BlockType NEST = BlockType.VULTURE_NEST;
    private static final float TICK = 0.05f;
    private static final int Y = 100;

    private World world;
    private EntityManager entities;
    private long clock = 1000L;
    private Vector3d player;
    private VultureNestRegistry.Biomes biomes = (x, z) -> BiomeType.STONY_PEAKS;
    private VultureNestRegistry nests;

    @BeforeEach
    void setUp() {
        world = newWorld();
        entities = world.getEntityManager();
        nests = registry(null);
    }

    @AfterEach
    void tearDown() {
        close(world);
    }

    private World newWorld() {
        World w = World.createDetached(new WorldConfiguration(), 42L);
        w.setEntityManager(new EntityManager(w));
        w.setWorldTicksSource(() -> clock);
        w.setPlayerLocator((Vector3dc from, Vector3d out) -> player != null ? out.set(player) : null);
        return w;
    }

    private static void close(World w) {
        w.getEntityManager().cleanup();
        w.cleanup();
    }

    private VultureNestRegistry registry(Path ledger) {
        return new VultureNestRegistry(world, ledger, (x, z) -> biomes.at(x, z), Runnable::run);
    }

    /** A 3x3 pillar top in the middle of column cube (cx, cz): the one spot in it. */
    private BlockPos peak(long cx, long cz) {
        int x = (int) cx * 32 + 15;
        int z = (int) cz * 32 + 15;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                world.setBlockAt(x + dx, Y, z + dz, BlockType.STONE);
            }
        }
        return new BlockPos(x, Y + 1, z);
    }

    private void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            nests.tick(TICK);
        }
    }

    /** Loads the columns of region (0, 0) in {@code order} and lets the survey finish. */
    private void load(List<CubePos> order) {
        for (CubePos c : order) {
            nests.onColumnReady(world, c.x(), c.z());
            run(3);
        }
        run(100);
    }

    private static List<CubePos> region() {
        List<CubePos> columns = new ArrayList<>();
        for (int cx = 0; cx < 6; cx++) {
            for (int cz = 0; cz < 6; cz++) {
                columns.add(new CubePos(cx, 0, cz));
            }
        }
        return columns;
    }

    private List<Entity> birds() {
        return entities.getAllEntitiesIncludingPending().stream()
                .filter(e -> (e instanceof DireVulture || e instanceof VultureChick) && !entities.isLeaving(e)).toList();
    }

    private VultureNest nest() {
        return nests.nearest(new Vector3d());
    }

    private VultureNest founded() {
        BlockPos at = peak(2, 2);
        VultureNest nest = nests.foundAt(at.x(), at.z());
        assertNotNull(nest);
        assertEquals(at, nest.centre());
        nests.tick(TICK);
        return nest;
    }

    /** The adult is off hunting; a chick is hurt, even killed, and it knows by whom. */
    @Test
    void aChicksCryReachesTheAdultOfItsNest() {
        VultureNest nest = founded();
        player = new Vector3d(nest.perch()).add(40, 0, 0);
        VultureChick chick = (VultureChick) birds().stream().filter(b -> b instanceof VultureChick).findFirst().orElseThrow();
        entities.update(TICK);
        assertEquals("Hunt:ROOST", nest.adult().getAI().activeBehaviorName());
        chick.damage(1000f);
        chick.onHurtByPlayer(3);
        assertEquals("Hunt:STALK", nest.adult().getAI().activeBehaviorName());
    }

    private Cube cubeOf(BlockPos p) {
        return world.getCubeAt(p.x(), p.y(), p.z());
    }

    /** The cube unloads and comes back from its blob, {@code away} world ticks later. */
    private void reload(BlockPos centre, long away) {
        Cube cube = cubeOf(centre);
        nests.onCubeSave(world, cube);
        nests.onCubeUnloadPending(world, cube);
        assertNull(nests.nearest(new Vector3d()));
        assertEquals(0, birds().size(), "the birds leave with their nest");
        byte[] blob = cube.encodeBlob();
        clock += away;
        Cube back = new Cube(world, cube.pos());
        back.decodeBlob(blob);
        nests.onCubeInstalled(world, back);
    }

    /* ── Where ───────────────────────────────────────────────── */

    @Test
    void oneNestPerRegionTheSameInEveryLoadOrder() {
        BlockPos expected = null;
        Random random = new Random(1);
        for (int round = 0; round < 6; round++) {
            for (CubePos c : List.of(new CubePos(0, 0, 0), new CubePos(1, 0, 3), new CubePos(4, 0, 4), new CubePos(3, 0, 1))) {
                peak(c.x(), c.z());
            }
            List<CubePos> order = region();
            Collections.shuffle(order, random);
            load(order);
            load(order); // everything seen a second time: still one
            VultureNest nest = nest();
            assertNotNull(nest);
            assertEquals(expected == null ? nest.centre() : expected, nest.centre());
            expected = nest.centre();
            assertEquals(1, birds().stream().filter(DireVulture.class::isInstance).count());
            assertEquals(9, nestBlocks());

            close(world);
            setUp();
        }
    }

    private int nestBlocks() {
        int n = 0;
        for (int x = 0; x < 192; x++) {
            for (int z = 0; z < 192; z++) {
                n += world.getBlockAt(x, Y + 1, z) == NEST ? 1 : 0;
            }
        }
        return n;
    }

    @Test
    void onlyTheStonyPeaksGetOne() {
        biomes = (x, z) -> BiomeType.TUNDRA;
        peak(1, 1);
        load(region());
        assertNull(nest());

        // The verdict stands: these columns are not judged again.
        biomes = (x, z) -> BiomeType.STONY_PEAKS;
        load(region());
        assertNull(nest());
    }

    @Test
    void terrainThatDoesNotAnswerIsAskedAgainLater() {
        BlockPos at = peak(1, 1);
        biomes = (x, z) -> {
            throw new IllegalStateException("service down");
        };
        load(region());
        assertNull(nest());

        biomes = (x, z) -> BiomeType.STONY_PEAKS;
        run((int) (2 * NestTuning.RETRY_SECONDS / TICK) + 200);
        assertEquals(at, nest().centre());
    }

    @Test
    void theClaimIsOnDiskBeforeTheNestIsBuilt(@TempDir Path dir) {
        Path file = dir.resolve(VultureNestRegistry.LEDGER_FILE);
        ArrayDeque<Runnable> disk = new ArrayDeque<>();
        nests = new VultureNestRegistry(world, file, (x, z) -> BiomeType.STONY_PEAKS, disk::add);
        peak(1, 1);
        load(region());
        disk.remove().run(); // the biome is told
        run(100);
        assertEquals(1, disk.size(), "the ledger waits for the disk");
        assertNull(nest(), "and the nest for the ledger");
        disk.remove().run();
        assertTrue(Files.exists(file));
        run(1);
        assertNotNull(nest());

        // A crash now, before the cube is saved: the next session finds the claim and builds it there.
        BlockPos at = nest().centre();
        close(world);
        world = newWorld();
        entities = world.getEntityManager();
        peak(1, 1);
        peak(0, 0);
        peak(3, 3);
        nests = registry(file);
        load(region());
        assertEquals(at, nest().centre());
        assertEquals(9, nestBlocks());
    }

    @Test
    void aDestroyedNestIsNeverBuiltAgain(@TempDir Path dir) {
        Path file = dir.resolve(VultureNestRegistry.LEDGER_FILE);
        nests = registry(file);
        BlockPos at = peak(1, 1);
        load(region());
        VultureNest nest = nest();
        assertEquals(at, nest.centre());
        int chicks = nest.chicksAlive();

        world.setBlockAt(at.x(), at.y(), at.z(), BlockType.AIR);
        run(1);
        assertFalse(nest.stands());
        assertNull(nest());
        assertEquals(1 + chicks, birds().size(), "the birds are homeless, not gone");
        run(5);
        assertEquals(1 + chicks, birds().size());

        // The rest is cleared away and the ground is as it was; the region loads again, now and next session.
        for (int cell = 0; cell < 9; cell++) {
            world.setBlockAt(at.x() + cell / 3 - 1, at.y(), at.z() + cell % 3 - 1, BlockType.AIR);
        }
        peak(3, 3);
        load(region());
        assertNull(nest());
        nests.saveLedger();
        nests = registry(file); // even with the cube's own record lost
        load(region());
        assertNull(nest());
        assertEquals(0, nestBlocks());
    }

    @Test
    void nestBlocksAPlayerLaysAreNoNest() {
        BlockPos at = peak(1, 1);
        for (int cell = 0; cell < 9; cell++) {
            world.setBlockAt(at.x() + cell / 3 - 1, at.y(), at.z() + cell % 3 - 1, NEST);
        }
        load(region());
        assertNull(nest());
        assertEquals(0, birds().size());
    }

    /* ── Saving ──────────────────────────────────────────────── */

    @Test
    void birdsAreNeverDoubled() {
        VultureNest nest = founded();
        BlockPos at = nest.centre();
        int whole = 1 + nest.brood();
        assertEquals(whole, birds().size());
        run(20);
        assertEquals(whole, birds().size());

        nests.onCubeSave(world, cubeOf(at)); // a save point
        run(5);
        assertEquals(whole, birds().size());

        reload(at, 0);
        run(5);
        assertEquals(whole, birds().size());

        // An unload called off.
        Cube cube = cubeOf(at);
        nests.onCubeSave(world, cube);
        nests.onCubeUnloadPending(world, cube);
        nests.onCubeUnloadCancelled(world, cube);
        run(5);
        assertEquals(whole, birds().size());
        nests.onCubeInstalled(world, cube); // told twice
        run(5);
        assertEquals(whole, birds().size());
    }

    @Test
    void theDeadStayDeadAcrossAReload() {
        VultureNest nest = founded();
        int brood = nest.brood();
        kill(nest, nest.adult());
        kill(nest, chick());
        reload(nest.centre(), 10);
        run(5);
        assertFalse(nest().adultLives());
        assertEquals(brood - 1, nest().chicksAlive());
        assertEquals(brood - 1, birds().size());
    }

    private void kill(VultureNest nest, LivingEntity bird) {
        nest.birdDied(bird);
        entities.removeEntity(bird);
    }

    private VultureChick chick() {
        return birds().stream().filter(VultureChick.class::isInstance).map(VultureChick.class::cast).findFirst().orElseThrow();
    }

    @Test
    void anUnchangedNestLeavesItsCubeClean() {
        VultureNest nest = founded();
        Cube cube = cubeOf(nest.centre());
        nests.onCubeSave(world, cube);
        assertTrue(cube.isPayloadDirty());
        cube.encodeBlob();
        clock += 5000;
        run(5);
        nests.onCubeSave(world, cube);
        assertFalse(cube.isPayloadDirty());
        kill(nest, nest.adult());
        nests.onCubeSave(world, cube);
        assertTrue(cube.isPayloadDirty());
    }

    @Test
    void twoNestsInOneCubeAreKeptApart() {
        VultureNest first = founded();
        BlockPos a = first.centre();
        for (int cell = 0; cell < 9; cell++) {
            world.setBlockAt(a.x() + 8 + cell / 3 - 1, Y, a.z() + cell % 3 - 1, BlockType.STONE);
        }
        VultureNest second = nests.foundAt(a.x() + 8, a.z());
        run(1);
        kill(first, first.adult());
        int all = first.chicksAlive() + 1 + second.chicksAlive();
        reload(a, 0);
        run(3);
        assertEquals(all, birds().size());
        assertFalse(nests.nearest(first.perch()).adultLives());
        assertTrue(nests.nearest(second.perch()).adultLives());
    }

    @Test
    void anUnreadableSectionIsDroppedAndTheNestNotRebuilt() {
        BlockPos at = peak(1, 1);
        load(region());
        Cube cube = cubeOf(at);
        nests.onCubeUnloadPending(world, cube);
        cube.putBlobSection(NestSectionCodec.SECTION, new byte[] {99, 1});
        nests.onCubeInstalled(world, cube);
        assertNull(cube.blobSection(NestSectionCodec.SECTION));
        for (int cell = 0; cell < 9; cell++) {
            world.setBlockAt(at.x() + cell / 3 - 1, at.y(), at.z() + cell % 3 - 1, BlockType.AIR);
        }
        load(region());
        assertNull(nest());
    }

    /* ── Birds ───────────────────────────────────────────────── */

    @Test
    void theBirdsSitInTheNestClearOfEachOther() {
        VultureNest nest = founded();
        assertEquals(nest.perch(), nest.adult().getPosition());
        assertTrue(nest.brood() == 2 || nest.brood() == 3);
        List<Entity> birds = birds();
        for (Entity a : birds) {
            assertTrue(nest.contains(a.getPosition()));
            for (Entity b : birds) {
                double apart = Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ()));
                assertTrue(a == b || apart >= (a.getWidth() + b.getWidth()) / 2, a + " in " + b);
            }
        }
    }

    @Test
    void aBirdTakenOutOfTheWorldAliveComesHome() {
        VultureNest nest = founded();
        DireVulture lost = nest.adult();
        entities.removeEntity(lost); // it was over a cube that unloaded
        run(1);
        assertTrue(nest.adultLives());
        assertNotNull(nest.adult());
        assertTrue(nest.adult() != lost);
        assertEquals(1 + nest.brood(), birds().size());
    }

    @Test
    void theDeadComeBackThreeDaysAfterTheLastLoss() {
        VultureNest nest = founded();
        kill(nest, nest.adult());
        clock += NestTuning.RESPAWN_TICKS - 100;
        run(1);
        kill(nest, chick());
        clock += NestTuning.RESPAWN_TICKS - 1; // long after the adult died, not yet after the chick
        run(1);
        assertFalse(nest.adultLives());
        assertEquals(1, nest.ticksToRespawn());
        clock++;
        run(1);
        assertTrue(nest.adultLives());
        assertEquals(nest.brood(), nest.chicksAlive());
        assertEquals(-1, nest.ticksToRespawn());
    }

    @Test
    void timeAwayCounts() {
        VultureNest nest = founded();
        kill(nest, nest.adult());
        reload(nest.centre(), NestTuning.RESPAWN_TICKS);
        run(1);
        assertTrue(nest().adultLives());
        assertEquals(1 + nest().brood(), birds().size());
    }

    @Test
    void nobodyComesBackBeforeAWatchersEyes() {
        VultureNest nest = founded();
        kill(nest, nest.adult());
        clock += 2 * NestTuning.RESPAWN_TICKS;
        player = nest.perch().add(NestTuning.WATCHED_RADIUS - 1, 0, 0);
        run(5);
        assertFalse(nest.adultLives());
        player = nest.perch().add(NestTuning.WATCHED_RADIUS + 1, 0, 0);
        run(1);
        assertTrue(nest.adultLives());
    }

    @Test
    void aClockSetBackStartsTheWaitAfresh() {
        VultureNest nest = founded();
        clock = 900_000L;
        kill(nest, nest.adult());
        clock = 100L;
        run(1);
        assertEquals(NestTuning.RESPAWN_TICKS, nest.ticksToRespawn());
    }

    @Test
    void theNestIsItsNineBlocksAndTwoBlocksUp() {
        VultureNest nest = founded();
        BlockPos c = nest.centre();
        Vector3d corner = new Vector3d(c.x() - 0.99, c.y() + 1, c.z() + 1.99);
        assertTrue(nest.contains(corner));
        assertTrue(nest.contains(new Vector3d(c.x() + 0.5, c.y(), c.z() + 0.5)), "its floor");
        assertTrue(nest.contains(new Vector3d(c.x() + 0.5, c.y() + 2.99, c.z() + 0.5)));
        assertFalse(nest.contains(new Vector3d(c.x() + 0.5, c.y() + 3.0, c.z() + 0.5)), "over it");
        assertFalse(nest.contains(new Vector3d(c.x() + 0.5, c.y() - 0.01, c.z() + 0.5)), "under it");
        assertFalse(nest.contains(new Vector3d(c.x() - 1.01, c.y() + 1, c.z() + 0.5)), "beside it");

        world.setBlockAt(c.x() - 1, c.y(), c.z() + 1, BlockType.AIR);
        run(1);
        assertTrue(nest.stands(), "a rim block gone is not the nest gone");
        assertFalse(nest.contains(corner), "but it is that much smaller");
        assertTrue(nest.contains(nest.perch()));
    }
}
