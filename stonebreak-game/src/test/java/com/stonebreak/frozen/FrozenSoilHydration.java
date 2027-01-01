package com.stonebreak.frozen;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.farming.SoilMoisture;

/**
 * Soaks tilled dirt that has a water source near it, one {@link SoilMoisture} step at a time, and dries it out the same
 * way when the water goes. The nearer the water, the shorter each step, so the wet spreads outward from the source.
 * Every block has its turn each {@link #RECHECK_TICKS}, a few per tick, because water also moves without a
 * block-change notice. Wheat reads the result ({@link FrozenWheatGrowthSystem}).
 *
 * <p>The moisture is saved as the block state; the time since the last step is not, so a reload costs at most one step.
 * Runs on authoritative worlds only, at 20 TPS.
 */
public final class FrozenSoilHydration {

    /** How far a source reaches, sideways and diagonally: a 15x15 square around it. */
    public static final int RADIUS = 7;
    /** A soaking step takes this long per block of distance: wet after 9 seconds next to the water, 63 at the edge. */
    static final int SOAK_TICKS_PER_BLOCK = 3 * 20;
    /** A drying step: 30 seconds from wet to dry. */
    static final int DRY_TICKS = 10 * 20;
    private static final int NO_WATER = -1;
    /** The longest a block goes without a look at the water around it. */
    static final int RECHECK_TICKS = 2 * 20;
    private static final int MAX_TICKS_PER_FRAME = 2;
    private static final float TICK_INTERVAL = 1.0f / 20.0f;

    private final FrozenSaplingWorld world;
    /** Tilled dirt in loaded cubes, the one longest unchecked first, with the tick its current step began. */
    private final LinkedHashMap<FrozenSaplingGrowthSystem.Pos, Long> soil = new LinkedHashMap<>();
    private volatile FrozenStagedPlantGrowth.StageListener listener;
    private float tickAccumulator;
    private long logicalTick;

    public FrozenSoilHydration(FrozenSaplingWorld world) {
        this.world = Objects.requireNonNull(world, "world");
    }

    /** Told when a block's look changes. Called on the tick thread. */
    public void setStateListener(FrozenStagedPlantGrowth.StageListener stateListener) {
        this.listener = stateListener;
    }

    public void tick(float deltaTimeSeconds) {
        tickAccumulator += Float.isFinite(deltaTimeSeconds) ? Math.max(0f, deltaTimeSeconds) : 0f;
        for (int i = 0; i < MAX_TICKS_PER_FRAME && tickAccumulator >= TICK_INTERVAL; i++) {
            tickAccumulator -= TICK_INTERVAL;
            step();
        }
    }

    /** Advances whole logical ticks directly: the deterministic driver for tests. */
    public void advanceTicks(int ticks) {
        for (int i = 0; i < ticks; i++) {
            step();
        }
    }

    private void step() {
        logicalTick++;
        int turns = Math.ceilDiv(soil.size(), RECHECK_TICKS);
        for (int i = 0; i < turns; i++) {
            Map.Entry<FrozenSaplingGrowthSystem.Pos, Long> next = soil.pollFirstEntry();
            FrozenSaplingGrowthSystem.Pos pos = next.getKey();
            if (world.getBlock(pos.x(), pos.y(), pos.z()) == BlockType.TILLED_DIRT) { // else gone without a notice
                soil.putLast(pos, update(pos, next.getValue()));
            }
        }
    }

    /** Moves one block a step towards wet or dry when its time has come; the tick its current step began. */
    private long update(FrozenSaplingGrowthSystem.Pos pos, long since) {
        SoilMoisture now = SoilMoisture.parse(world.getState(pos.x(), pos.y(), pos.z()));
        int distance = distanceToWater(pos.x(), pos.y(), pos.z());
        if (now == (distance == NO_WATER ? SoilMoisture.DRY : SoilMoisture.WET)) {
            return logicalTick; // nothing to do: a step starts when the water changes
        }
        // The water may be in a cube that has not loaded yet: soil does not dry until it is known to be gone.
        if (distance == NO_WATER && !world.isAreaLoaded(pos.x(), pos.y(), pos.z(), RADIUS, 1)) {
            return logicalTick;
        }
        if (logicalTick - since < (distance == NO_WATER ? DRY_TICKS : SOAK_TICKS_PER_BLOCK * distance)) {
            return since;
        }
        set(pos, SoilMoisture.values()[now.ordinal() + (distance == NO_WATER ? -1 : 1)]);
        return logicalTick;
    }

    private void set(FrozenSaplingGrowthSystem.Pos pos, SoilMoisture moisture) {
        world.setState(pos.x(), pos.y(), pos.z(), moisture.toStateString());
        FrozenStagedPlantGrowth.StageListener l = listener;
        if (l != null) {
            l.onStageChanged(pos.x(), pos.y(), pos.z());
        }
    }

    /**
     * Blocks to the nearest water source within {@link #RADIUS} of the soil, level with it or one block above, a
     * diagonal counting as one (at least 1); {@link #NO_WATER} when there is none.
     */
    private int distanceToWater(long x, long y, long z) {
        for (int r = 0; r <= RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                // Only the edge of the square: the inside was the smaller ones.
                int stride = Math.abs(dx) == r ? 1 : 2 * r;
                for (int dz = -r; dz <= r; dz += stride) {
                    if (world.isStillWater(x + dx, y, z + dz) || world.isStillWater(x + dx, y + 1, z + dz)) {
                        return Math.max(1, r);
                    }
                }
            }
        }
        return NO_WATER;
    }

    /** Block-change funnel (FrozenWorld.setBlockAt, authoritative worlds only). */
    public void onBlockChanged(long x, long y, long z, BlockType previous, BlockType next) {
        FrozenSaplingGrowthSystem.Pos pos = new FrozenSaplingGrowthSystem.Pos(x, y, z);
        if (next == BlockType.TILLED_DIRT) {
            soil.put(pos, logicalTick);
            set(pos, SoilMoisture.DRY);
        } else if (previous == BlockType.TILLED_DIRT) {
            soil.remove(pos);
        }
    }

    /** Picks up the tilled dirt of a cube that became resident (its state marks it). */
    public void onCubeInstalled(FrozenCube cube) {
        cube.forEachState((x, y, z, value) -> {
            if (world.getBlock(x, y, z) == BlockType.TILLED_DIRT) {
                soil.putIfAbsent(new FrozenSaplingGrowthSystem.Pos(x, y, z), logicalTick);
            }
        });
    }

    public void onCubeUnloaded(FrozenCube cube) {
        CubePos c = cube.pos();
        soil.keySet().removeIf(p -> p.inCube(c));
    }
}
