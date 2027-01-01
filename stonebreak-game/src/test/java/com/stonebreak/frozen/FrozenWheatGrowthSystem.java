package com.stonebreak.frozen;

import java.util.Random;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.farming.SoilMoisture;
import com.stonebreak.blocks.farming.WheatStage;

/**
 * Grows planted wheat through its {@link WheatStage}s; ripe wheat waits to be broken. Wheat on wet soil
 * ({@link FrozenSoilHydration}) grows twice as fast. See {@link FrozenStagedPlantGrowth}.
 */
public final class FrozenWheatGrowthSystem extends FrozenStagedPlantGrowth {

    /** Blob section holding a cube's wheat timers. */
    public static final String BLOB_SECTION = "wheat";
    /** 1-2 minutes per stage at 20 TPS: five of them, so 5-10 minutes from seed to ripe. */
    static final int MIN_GROW_TICKS = 60 * 20;
    static final int GROW_TICK_RANGE = 60 * 20;

    public FrozenWheatGrowthSystem(FrozenSaplingWorld world, Random random) {
        super(world, random, BlockType.WHEAT_CROP, BLOB_SECTION);
    }

    @Override
    protected int stageOf(String state) {
        WheatStage stage = WheatStage.parse(state);
        return stage == null ? -1 : stage.ordinal();
    }

    @Override
    protected String stateOf(int stage) {
        return WheatStage.values()[stage].toStateString();
    }

    @Override
    protected int ticksFor(int stage, float roll) {
        return stage == WheatStage.RIPE.ordinal() ? NO_TIMER : MIN_GROW_TICKS + (int) (roll * GROW_TICK_RANGE);
    }

    @Override
    protected boolean growsFaster(long x, long y, long z) {
        return SoilMoisture.isWet(world.getState(x, y - 1, z));
    }
}
