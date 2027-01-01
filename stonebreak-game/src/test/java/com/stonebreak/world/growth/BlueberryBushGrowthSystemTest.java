package com.stonebreak.world.growth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.DetachedRegion;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.blueberrybush.BlueberryBushState;
import com.stonebreak.blocks.blueberrybush.BlueberryBushState.Stage;

class BlueberryBushGrowthSystemTest {

    private static final int X = 3;
    private static final int Y = 70;
    private static final int Z = -4;
    /** game/world/growth.cpp: 2 to 4 minutes for a stage of the bush, 2 to 3 for one of its berries. */
    private static final int MIN_GROW_TICKS = 2 * 60 * 20;
    private static final int LONGEST_GROW = 4 * 60 * 20;
    private static final int MIN_FRUIT_TICKS = 2 * 60 * 20;
    private static final int LONGEST_FRUIT = 3 * 60 * 20;
    private static final int PERSIST_INTERVAL_TICKS = 20;

    private DetachedRegion world;
    /** Bushes whose stage changed, as the world reports them. */
    private final List<BlockPos> announced = new ArrayList<>();

    @BeforeEach
    void setUp() {
        world = new DetachedRegion(0, 0, 0);
        world.serverSinks().setStateSink((x, y, z) -> announced.add(new BlockPos(x, y, z)));
    }

    @AfterEach
    void tearDown() {
        world.cleanup();
    }

    private void grow(int ticks) {
        world.advance(WorldAbi.SBG_SYSTEM_BUSHES, ticks);
    }

    private int tracked() {
        return world.waiting(WorldAbi.SBG_SYSTEM_BUSHES);
    }

    private int remainingAt(int x) {
        return world.remainingTicks(WorldAbi.SBG_SYSTEM_BUSHES, x, Y, Z);
    }

    private static int timerFor(Stage stage, float roll) {
        return WorldAbi.sbg_bush_ticks(stage.ordinal(), roll);
    }

    /** The bush's stage (from its state string) with the system's live timer. */
    private BlueberryBushState bush() {
        BlueberryBushState stage = BlueberryBushState.parse(world.getBlockStateAt(X, Y, Z));
        return stage == null ? null : new BlueberryBushState(stage.stage(), Math.max(0, remainingAt(X)));
    }

    /** The timer the cube's section holds for the bush at (X, Y, Z), or null. */
    private Integer savedTimer() {
        return DetachedRegion.timers(world.getCubeAt(X, Y, Z), "blueberries").get(Cube.cellOf(X, Y, Z));
    }

    /** A bush at a stage that nothing counts for yet, as the generator leaves one. */
    private void putBush(int x, Stage stage) {
        world.put(x, Y, Z, BlockType.BLUEBERRY_BUSH);
        world.setBlockStateAt(x, Y, Z, new BlueberryBushState(stage, 0).toStageString());
    }

    /** A ripe bush loaded from disk: ripe bushes carry no timer, so nothing tracks them. */
    private void worldWithRipeBush() {
        putBush(X, Stage.BERRIES_RIPE);
    }

    private void worldWithBush() {
        world.setBlockAt(X, Y, Z, BlockType.BLUEBERRY_BUSH);
    }

    @Test
    void placedBushStartsAsASproutWithAGrowthTimer() {
        worldWithBush();
        BlueberryBushState s = bush();
        assertEquals(Stage.SPROUT, s.stage());
        assertTrue(s.ticksLeft() >= MIN_GROW_TICKS && s.ticksLeft() < LONGEST_GROW,
            "timer " + s.ticksLeft());
        assertEquals(1, tracked());
        assertEquals(List.of(new BlockPos(X, Y, Z)), announced);
    }

    @Test
    void growsOneStageAtATimeToRipe() {
        worldWithBush();
        Stage[] expected = Stage.values();
        for (int i = 1; i < expected.length; i++) {
            Stage from = expected[i - 1];
            int limit = from.isGrowing() ? LONGEST_GROW : LONGEST_FRUIT;
            int ticks = 0;
            while (bush().stage() == from && ticks <= limit) {
                grow(1);
                ticks++;
            }
            assertEquals(expected[i], bush().stage(), "after " + from);
            assertTrue(ticks <= limit, from + " took " + ticks + " ticks");
        }
        assertTrue(bush().isRipe());
        assertEquals(0, tracked(), "a ripe bush waits for a harvest");
        assertEquals(expected.length, announced.size(), "placement + one announcement per stage");
    }

    @Test
    void ripeBushStaysRipeUntilPicked() {
        worldWithRipeBush();
        grow(LONGEST_FRUIT * 3);
        assertTrue(bush().isRipe());
    }

    @Test
    void berryStagesLastTwoToThreeMinutes() {
        int twoMinutes = 2 * 60 * 20;
        int threeMinutes = 3 * 60 * 20;
        for (Stage stage : List.of(Stage.MATURE, Stage.BERRIES_UNRIPE, Stage.BERRIES_RIPENING)) {
            assertEquals(twoMinutes, timerFor(stage, 0f), stage.name());
            int longest = timerFor(stage, 1f);
            assertTrue(longest < threeMinutes && longest >= threeMinutes - 1, stage + " longest " + longest);
        }
    }

    @Test
    void harvestSendsARipeBushBackToMatureAndKeepsTheBlock() {
        worldWithRipeBush();

        assertTrue(world.pickBush(X, Y, Z));
        assertEquals(BlockType.BLUEBERRY_BUSH, world.getBlockAt(X, Y, Z));
        BlueberryBushState s = bush();
        assertEquals(Stage.MATURE, s.stage());
        assertTrue(s.ticksLeft() >= MIN_FRUIT_TICKS && s.ticksLeft() < LONGEST_FRUIT,
            "fruit timer " + s.ticksLeft());
        assertEquals(1, tracked());
        assertEquals(1, announced.size());

        grow(s.ticksLeft());
        assertEquals(Stage.BERRIES_UNRIPE, bush().stage(), "fruits again after picking");
    }

    @Test
    void harvestRefusesUnripeBushesAndOtherBlocks() {
        worldWithBush();
        assertFalse(world.pickBush(X, Y, Z));
        assertEquals(Stage.SPROUT, bush().stage());

        world.put(0, Y, 0, BlockType.DIRT);
        world.setBlockStateAt(0, Y, 0, new BlueberryBushState(Stage.BERRIES_RIPE, 0).toStageString());
        assertFalse(world.pickBush(0, Y, 0));
    }

    @Test
    void breakingTheBushStopsTrackingIt() {
        worldWithBush();
        world.setBlockAt(X, Y, Z, BlockType.AIR);
        assertEquals(0, tracked());
        grow(LONGEST_GROW);
        assertNull(world.getBlockStateAt(X, Y, Z));
    }

    @Test
    void timerOnlyRewritesDoNotAnnounce() {
        worldWithBush();
        announced.clear();
        grow(MIN_GROW_TICKS - 1);
        assertTrue(announced.isEmpty());
        Integer saved = savedTimer();
        assertTrue(saved != null && saved < LONGEST_GROW - 20, "remaining time was persisted: " + saved);
        assertEquals(new BlueberryBushState(Stage.SPROUT, 0).toStageString(), world.getBlockStateAt(X, Y, Z),
            "the state string carries the stage only (a countdown there would mint a state id a second)");
    }

    @Test
    void aCubeInstallResumesSavedTimersAndStartsWildBushes() {
        worldWithBush();
        grow(PERSIST_INTERVAL_TICKS);
        int saved = savedTimer();
        putBush(X + 1, Stage.MATURE);
        assertEquals(1, tracked());

        world.reloadCube(X >> 5, Y >> 5, Z >> 5);
        assertEquals(2, tracked());
        assertEquals(saved, remainingAt(X), "the saved timer resumes");
        int wild = remainingAt(X + 1);
        assertTrue(wild >= MIN_FRUIT_TICKS && wild < LONGEST_FRUIT,
            "a bush with no saved timer starts a fresh one for its stage: " + wild);

        world.leave(X >> 5, Y >> 5, Z >> 5);
        assertEquals(0, tracked());
    }
}
