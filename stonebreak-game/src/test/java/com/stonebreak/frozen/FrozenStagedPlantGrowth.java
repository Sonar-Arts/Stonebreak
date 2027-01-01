package com.stonebreak.frozen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;

/**
 * Moves one-block plants through growth stages, each with its own SBO state model: blueberry bushes
 * ({@link FrozenBlueberryBushGrowthSystem}) and wheat ({@link FrozenWheatGrowthSystem}). Stages are numbered from 0; a stage
 * whose {@link #ticksFor} is {@link #NO_TIMER} waits (for a harvest).
 *
 * <p>Timers work like {@link FrozenSaplingGrowthSystem}'s: they only count down while the plant's cube
 * is loaded. The STAGE lives in the block-state string (it selects the SBO state model, so each
 * stage change remeshes the block and is announced to the {@link StageListener} for replication);
 * the remaining TIME lives in the cube's blob section (same codec as the
 * saplings') — in the cubic world block states are ids in a per-world table, and a countdown in
 * the state string would register a new id every second (#447). A plant whose cube has no timer
 * for it (a wild bush, an older save) starts a fresh one for its stage.
 *
 * <p>Runs on authoritative worlds only, at 20 TPS.
 */
public abstract class FrozenStagedPlantGrowth {

    /** {@link #ticksFor} of a stage that waits. */
    protected static final int NO_TIMER = -1;
    /** How often a plant's {@link #growsFaster} is asked, in its own ticks; a yes skips as many again. */
    static final int BOOST_INTERVAL_TICKS = 10 * 20;
    /** How often remaining time is written back to the cube for saving. */
    static final int PERSIST_INTERVAL_TICKS = 20;
    private static final int MAX_TICKS_PER_FRAME = 2;
    private static final float TICK_INTERVAL = 1.0f / 20.0f;

    /** Told when a plant's stage (and so its model) changes. Called on the tick thread. */
    @FunctionalInterface
    public interface StageListener {
        void onStageChanged(long x, long y, long z);
    }

    private record Growing(int stage, int ticksLeft) {
    }

    protected final FrozenSaplingWorld world;
    private final Random random;
    private final BlockType plant;
    private final String blobSection;
    /** Plants with a running timer. A waiting plant is not tracked: it only changes on harvest. */
    private final Map<FrozenSaplingGrowthSystem.Pos, Growing> tracked = new LinkedHashMap<>();
    private volatile StageListener stageListener;
    private float tickAccumulator;
    private long logicalTick;

    /** @param blobSection the cube blob section that holds this plant's timers */
    protected FrozenStagedPlantGrowth(FrozenSaplingWorld world, Random random, BlockType plant, String blobSection) {
        this.world = Objects.requireNonNull(world, "world");
        this.random = Objects.requireNonNull(random, "random");
        this.plant = plant;
        this.blobSection = blobSection;
        world.attach(this);
    }

    /** The stage a block-state string names, or -1 when it names none. */
    protected abstract int stageOf(String state);

    /** The block-state string of a stage. */
    protected abstract String stateOf(int stage);

    /** Time a plant spends in {@code stage}, picked by {@code roll} in [0, 1); {@link #NO_TIMER} when it waits there. */
    protected abstract int ticksFor(int stage, float roll);

    /** Whether the plant at a cell grows twice as fast for now. Asked every {@link #BOOST_INTERVAL_TICKS}. */
    protected boolean growsFaster(long x, long y, long z) {
        return false;
    }

    public void setStageListener(StageListener listener) {
        this.stageListener = listener;
    }

    // ===== Tick driving =====

    /** Frame-time entry point: accumulates delta and runs logical ticks at 20 TPS. */
    public void tick(float deltaTimeSeconds) {
        float delta = Float.isFinite(deltaTimeSeconds) ? Math.max(0.0f, deltaTimeSeconds) : 0.0f;
        tickAccumulator += delta;
        int ticksToRun = 0;
        while (tickAccumulator >= TICK_INTERVAL && ticksToRun < MAX_TICKS_PER_FRAME) {
            tickAccumulator -= TICK_INTERVAL;
            ticksToRun++;
        }
        advanceTicks(ticksToRun);
    }

    /** Advances whole logical ticks directly — deterministic driver for tests. */
    public void advanceTicks(int ticks) {
        for (int i = 0; i < ticks; i++) {
            logicalTick++;
            step();
        }
    }

    public int getTrackedCount() {
        return tracked.size();
    }

    /** Remaining ticks of the plant at a position, or -1 when none is tracked there. */
    public int remainingAt(long x, long y, long z) {
        Growing g = tracked.get(new FrozenSaplingGrowthSystem.Pos(x, y, z));
        return g == null ? -1 : g.ticksLeft();
    }

    private void step() {
        if (tracked.isEmpty()) {
            return;
        }
        List<FrozenSaplingGrowthSystem.Pos> due = new ArrayList<>();
        for (Map.Entry<FrozenSaplingGrowthSystem.Pos, Growing> e : tracked.entrySet()) {
            FrozenSaplingGrowthSystem.Pos at = e.getKey();
            int left = e.getValue().ticksLeft() - 1;
            if (left > 0 && left % BOOST_INTERVAL_TICKS == 0 && growsFaster(at.x(), at.y(), at.z())) {
                left -= BOOST_INTERVAL_TICKS;
            }
            Growing counted = new Growing(e.getValue().stage(), left);
            e.setValue(counted);
            if (counted.ticksLeft() <= 0) {
                due.add(e.getKey());
            }
        }
        Set<CubePos> touched = new LinkedHashSet<>();
        for (FrozenSaplingGrowthSystem.Pos pos : due) {
            touched.add(pos.cube());
            advance(pos);
        }
        if (logicalTick % PERSIST_INTERVAL_TICKS == 0) {
            for (FrozenSaplingGrowthSystem.Pos pos : tracked.keySet()) {
                touched.add(pos.cube());
            }
        }
        for (CubePos cube : touched) {
            persist(cube);
        }
    }

    private void advance(FrozenSaplingGrowthSystem.Pos pos) {
        Growing current = tracked.get(pos);
        if (current == null) {
            return;
        }
        if (world.getBlock(pos.x(), pos.y(), pos.z()) != plant) {
            tracked.remove(pos); // gone without a funnel notice — stop tracking it
            return;
        }
        enter(pos, current.stage() + 1);
    }

    /** Writes {@code stage} with a fresh timer, tracks or untracks it, and announces it. */
    private void enter(FrozenSaplingGrowthSystem.Pos pos, int stage) {
        int ticks = ticksFor(stage, random.nextFloat());
        if (ticks == NO_TIMER) {
            tracked.remove(pos);
        } else {
            tracked.put(pos, new Growing(stage, ticks));
        }
        world.setState(pos.x(), pos.y(), pos.z(), stateOf(stage));
        StageListener l = stageListener;
        if (l != null) {
            l.onStageChanged(pos.x(), pos.y(), pos.z());
        }
    }

    /** Puts the plant at a position into {@code stage} with a fresh timer, saved at once. */
    protected final void restart(long x, long y, long z, int stage) {
        FrozenSaplingGrowthSystem.Pos pos = new FrozenSaplingGrowthSystem.Pos(x, y, z);
        enter(pos, stage);
        persist(pos.cube());
    }

    // ===== External triggers =====

    /** Block-change funnel (FrozenWorld.setBlockAt, authoritative worlds only). A new plant starts at stage 0. */
    public void onBlockChanged(long x, long y, long z, BlockType previous, BlockType next) {
        if (next == plant) {
            restart(x, y, z, 0);
        } else if (previous == plant) {
            FrozenSaplingGrowthSystem.Pos pos = new FrozenSaplingGrowthSystem.Pos(x, y, z);
            if (tracked.remove(pos) != null) {
                persist(pos.cube());
            }
        }
    }

    /**
     * Resumes the plants of a cube that became resident: every growing one in it, with the
     * timer saved in the cube (a fresh one for its stage when none was saved — wild bushes).
     */
    public void onCubeInstalled(FrozenCube cube) {
        resume(cube);
    }

    /**
     * The cube's content moved after it installed (CV_EV_CHANGED): above all, the world generator's population
     * wrote its features — wild bushes appear after their cube's install event, not with it. Starts tracking any
     * plant not tracked yet; a tracked one keeps its running timer.
     */
    public void onCubeChanged(FrozenCube cube) {
        resume(cube);
    }

    private void resume(FrozenCube cube) {
        Map<Integer, Integer> timers = FrozenSaplingGrowthSystem.decodeSection(world.readSection(cube.pos(), blobSection));
        cube.forEachState((x, y, z, value) -> {
            int stage = stageOf(value);
            if (stage < 0 || world.getBlock(x, y, z) != plant) {
                return;
            }
            FrozenSaplingGrowthSystem.Pos pos = new FrozenSaplingGrowthSystem.Pos(x, y, z);
            if (tracked.containsKey(pos)) {
                return;
            }
            int fresh = ticksFor(stage, random.nextFloat());
            if (fresh == NO_TIMER) {
                return;
            }
            Integer saved = timers.get(FrozenCube.cellOf(x, y, z));
            tracked.put(pos, new Growing(stage, saved != null ? saved : fresh));
        });
    }

    /** The cube leaves next tick (or a save point runs): write its latest timers into it. */
    public void onCubeUnloadPending(CubePos cube) {
        persist(cube);
    }

    /** Stops tracking the plants of a cube that left (their timers were written while pending). */
    public void onCubeUnloaded(FrozenCube cube) {
        CubePos c = cube.pos();
        tracked.keySet().removeIf(p -> p.inCube(c));
    }

    private void persist(CubePos cube) {
        Map<Integer, Integer> cells = new LinkedHashMap<>();
        for (Map.Entry<FrozenSaplingGrowthSystem.Pos, Growing> e : tracked.entrySet()) {
            FrozenSaplingGrowthSystem.Pos p = e.getKey();
            if (p.inCube(cube)) {
                cells.put(FrozenCube.cellOf(p.x(), p.y(), p.z()), e.getValue().ticksLeft());
            }
        }
        world.writeSection(cube, blobSection, FrozenSaplingGrowthSystem.encodeSection(cells));
    }
}
