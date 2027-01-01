package com.stonebreak.frozen;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenSaplingGrowthSystem.Pos;

/**
 * Grows kelp one block at a time until its tip is just below the surface: the highest water cell over it stays free,
 * as worldgen leaves it. Only the top block of a plant has a timer, and only while there is water left to grow into;
 * a full-grown plant costs nothing. Wild kelp generates full-grown, so it is first tracked when something cuts it, and
 * then grows back from what is left. More water over a full-grown plant sets it growing again.
 *
 * <p>Timers work like {@link FrozenSaplingGrowthSystem}'s: they only count down while the kelp's cube is loaded and are kept
 * in the cube's blob section {@value #BLOB_SECTION} (same codec). Runs on authoritative worlds only, at 20 TPS.
 */
public final class FrozenKelpGrowthSystem {

    /** Blob section holding a cube's kelp timers. */
    public static final String BLOB_SECTION = "kelp";
    /** 45-90 seconds per block at 20 TPS. */
    static final int MIN_GROW_TICKS = 45 * 20;
    static final int GROW_TICK_RANGE = 45 * 20;
    /** Wait before retrying a tip that was due but could not grow (running water, or the cube above not loaded). */
    static final int RETRY_TICKS = 10 * 20;
    /** How often remaining time is written back to the cube for saving. */
    static final int PERSIST_INTERVAL_TICKS = 20;
    private static final int MAX_TICKS_PER_FRAME = 2;
    private static final float TICK_INTERVAL = 1.0f / 20.0f;

    private final FrozenSaplingWorld world;
    private final Random random;
    private final Map<Pos, Integer> remaining = new LinkedHashMap<>();
    private float tickAccumulator;
    private long logicalTick;

    public FrozenKelpGrowthSystem(FrozenSaplingWorld world, Random random) {
        this.world = Objects.requireNonNull(world, "world");
        this.random = Objects.requireNonNull(random, "random");
        world.attach(this);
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

    /** Advances whole logical ticks directly - deterministic driver for tests. */
    public void advanceTicks(int ticks) {
        for (int i = 0; i < ticks; i++) {
            logicalTick++;
            step();
        }
    }

    public int getTrackedCount() {
        return remaining.size();
    }

    /** Remaining ticks of the tip at a position, or -1 when none is growing there. */
    public int remainingAt(long x, long y, long z) {
        return remaining.getOrDefault(new Pos(x, y, z), -1);
    }

    private void step() {
        if (remaining.isEmpty()) {
            return;
        }
        List<Pos> due = new ArrayList<>();
        for (Map.Entry<Pos, Integer> e : remaining.entrySet()) {
            int left = e.getValue() - 1;
            e.setValue(left);
            if (left <= 0) {
                due.add(e.getKey());
            }
        }
        // Growth writes blocks, which re-enter onBlockChanged and edit the map, so it runs after the countdown pass.
        for (Pos pos : due) {
            grow(pos);
        }
        if (logicalTick % PERSIST_INTERVAL_TICKS == 0) {
            Set<CubePos> cubes = new HashSet<>();
            for (Pos pos : remaining.keySet()) {
                cubes.add(pos.cube());
            }
            cubes.forEach(this::persist);
        }
    }

    private void grow(Pos tip) {
        if (!canGrow(tip)) {
            untrack(tip); // full-grown, or gone without a funnel notice
        } else if (world.isAreaLoaded(tip.x(), tip.y(), tip.z(), 0, 2)
                && world.isStillWater(tip.x(), tip.y() + 1, tip.z())) {
            world.setBlock(tip.x(), tip.y() + 1, tip.z(), BlockType.KELP); // onBlockChanged moves the timer up
        } else {
            remaining.put(tip, RETRY_TICKS);
        }
    }

    /** The top block of a plant, with water over it and more water over that (or not loaded yet: then not known). */
    private boolean canGrow(Pos pos) {
        long x = pos.x(), y = pos.y(), z = pos.z();
        if (world.getBlock(x, y, z) != BlockType.KELP) {
            return false;
        }
        return !world.isAreaLoaded(x, y, z, 0, 2)
                || (world.getBlock(x, y + 1, z) == BlockType.WATER && world.getBlock(x, y + 2, z).holdsWater());
    }

    // ===== External triggers =====

    /**
     * Block-change funnel (FrozenWorld.setBlockAt, authoritative worlds only). A cell decides over the kelp in it and in the
     * two below, whose way up leads through it; only a change of water or a plant can matter to them.
     */
    public void onBlockChanged(long x, long y, long z, BlockType previous, BlockType next) {
        if (!previous.holdsWater() && !next.holdsWater()) {
            return;
        }
        for (int down = 0; down <= 2; down++) {
            Pos pos = new Pos(x, y - down, z);
            if (!canGrow(pos)) {
                untrack(pos);
            } else if (!remaining.containsKey(pos)) {
                remaining.put(pos, MIN_GROW_TICKS + random.nextInt(GROW_TICK_RANGE));
                persist(pos.cube());
            }
        }
    }

    private void untrack(Pos pos) {
        if (remaining.remove(pos) != null) {
            persist(pos.cube());
        }
    }

    /** Resumes the growing kelp saved with a cube that became resident. */
    public void onCubeInstalled(FrozenCube cube) {
        onCubeLoaded(cube.pos());
    }

    void onCubeLoaded(CubePos cube) {
        FrozenSaplingGrowthSystem.decodeSection(world.readSection(cube, BLOB_SECTION)).forEach((cell, ticks) -> {
            Pos pos = new Pos(cube.minBlockX() + FrozenCube.localX(cell), cube.minBlockY() + FrozenCube.localY(cell),
                cube.minBlockZ() + FrozenCube.localZ(cell));
            if (world.getBlock(pos.x(), pos.y(), pos.z()) == BlockType.KELP) {
                remaining.put(pos, ticks);
            }
        });
    }

    /** The cube leaves next tick (or a save point runs): write its latest timers into it. */
    public void onCubeUnloadPending(CubePos cube) {
        if (remaining.keySet().stream().anyMatch(p -> p.inCube(cube))) {
            persist(cube);
        }
    }

    /** Stops tracking the kelp of a cube that left (its timers were written while pending). */
    public void onCubeUnloaded(FrozenCube cube) {
        onCubeUnloaded(cube.pos());
    }

    void onCubeUnloaded(CubePos cube) {
        remaining.keySet().removeIf(p -> p.inCube(cube));
    }

    private void persist(CubePos cube) {
        Map<Integer, Integer> cells = new LinkedHashMap<>();
        remaining.forEach((p, ticks) -> {
            if (p.inCube(cube)) {
                cells.put(FrozenCube.cellOf(p.x(), p.y(), p.z()), ticks);
            }
        });
        world.writeSection(cube, BLOB_SECTION, FrozenSaplingGrowthSystem.encodeSection(cells));
    }
}
