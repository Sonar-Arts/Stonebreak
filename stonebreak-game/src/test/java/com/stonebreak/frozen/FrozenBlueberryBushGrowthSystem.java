package com.stonebreak.frozen;

import java.util.Random;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.blueberrybush.BlueberryBushState;
import com.stonebreak.blocks.blueberrybush.BlueberryBushState.Stage;

/**
 * Moves placed blueberry bushes through their {@link Stage}s: four growth stages to a mature
 * bush, then three berry stages to ripe. A ripe bush waits until it is picked
 * ({@link #harvest}), which sets it back to Mature to fruit again. The bush is never broken by
 * picking. Timers, saving and replication are {@link FrozenStagedPlantGrowth}'s.
 */
public final class FrozenBlueberryBushGrowthSystem extends FrozenStagedPlantGrowth {

    /** Blob section holding a cube's bush timers. */
    public static final String BLOB_SECTION = "blueberries";
    /** Bush growth stages (Sprout, Young, Bushy): 2–4 minutes each at 20 TPS. */
    static final int MIN_GROW_TICKS = 2 * 60 * 20;
    static final int GROW_TICK_RANGE = 2 * 60 * 20;
    /** Berry stages (Mature, Unripe, Ripening): 2–3 minutes each, so 6–9 minutes to ripe. */
    static final int MIN_FRUIT_TICKS = 2 * 60 * 20;
    static final int FRUIT_TICK_RANGE = 60 * 20;

    public FrozenBlueberryBushGrowthSystem(FrozenSaplingWorld world, Random random) {
        super(world, random, BlockType.BLUEBERRY_BUSH, BLOB_SECTION);
    }

    @Override
    protected int stageOf(String state) {
        BlueberryBushState parsed = BlueberryBushState.parse(state);
        return parsed == null ? -1 : parsed.stage().ordinal();
    }

    @Override
    protected String stateOf(int stage) {
        return new BlueberryBushState(Stage.values()[stage], 0).toStageString();
    }

    @Override
    protected int ticksFor(int stage, float roll) {
        return timerFor(Stage.values()[stage], roll);
    }

    /**
     * Time a bush spends in {@code stage}, picked by {@code roll} in [0, 1). Public so world
     * generation can give wild bushes timers from its deterministic rolls.
     */
    public static int timerFor(Stage stage, float roll) {
        if (stage.next() == null) {
            return BlueberryBushState.NO_TIMER;
        }
        float r = Math.min(Math.max(roll, 0f), 0.999999f);
        return stage.isGrowing()
            ? MIN_GROW_TICKS + (int) (r * GROW_TICK_RANGE)
            : MIN_FRUIT_TICKS + (int) (r * FRUIT_TICK_RANGE);
    }

    /**
     * Picks a ripe bush: it goes back to Mature and starts fruiting again. Returns {@code false},
     * changing nothing, when the block is not a ripe blueberry bush. Spawning the berries is
     * the caller's job ({@code BlueberryBushHarvest}).
     */
    public boolean harvest(long x, long y, long z) {
        if (world.getBlock(x, y, z) != BlockType.BLUEBERRY_BUSH) {
            return false;
        }
        BlueberryBushState state = BlueberryBushState.parse(world.getState(x, y, z));
        if (state == null || !state.isRipe()) {
            return false;
        }
        restart(x, y, z, Stage.MATURE.ordinal());
        return true;
    }
}
