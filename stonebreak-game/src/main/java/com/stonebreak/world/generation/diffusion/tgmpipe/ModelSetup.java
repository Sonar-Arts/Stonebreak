package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_setup;
import com.stonebreak.abi.TerrainModelAbi.sbg_setup_step;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/**
 * Gets {@value TGMPipe#MODEL_NAME} ready on game launch, so a player only ever starts the game: the graphics card, the CUDA compiler, the model's
 * files, then the model on the GPU and its kernels. The steps, when they are needed and what they say are libstonebreak's ({@code sbg_setup_*} of
 * {@code stonebreak/terrain_model.h}); this is what the screen sees of them.
 *
 * <p>{@code -Dstonebreak.modelSetup=off} disables it (the world's start then does the work); {@code -Dstonebreak.modelSetup.force=true} does it again.
 */
public final class ModelSetup {

    private static final ModelSetup INSTANCE = new ModelSetup();

    public enum StepId {
        GPU, NVRTC, MODEL, VERIFY, KERNELS;

        public final String title = NativeApi.text(TerrainModelAbi.sbg_setup_title(ordinal()));
    }

    public enum Status { PENDING, RUNNING, DONE, SKIPPED, FAILED }

    /** Where setup stands as a whole. */
    public enum Outcome { NOT_STARTED, RUNNING, READY, UNAVAILABLE, FAILED }

    /** @param fraction 0..1 when the step can measure itself, else negative */
    public record Step(StepId id, Status status, String detail, double fraction) { }

    /**
     * @param activity   the latest thing a step did (a download, a compile), for the screen
     * @param message    why setup failed or the model is unavailable, else null
     * @param workNeeded this launch had something to download, load or compile
     */
    public record Snapshot(Outcome outcome, List<Step> steps, String activity, String message,
                           long elapsedMs, boolean workNeeded) { }

    private static final StepId[] STEPS = StepId.values();
    private static final Status[] STATUSES = Status.values();
    private static final Outcome[] OUTCOMES = Outcome.values();

    private ModelSetup() {
    }

    public static ModelSetup getInstance() {
        return INSTANCE;
    }

    /** Starts setup on a background thread; a no-op once started (see {@link #retry}). */
    public void start() {
        GameLibrary.check(TerrainModelAbi.sbg_setup_start(ModelHost.model()));
    }

    /** Runs setup again after a failure (or to re-check an unavailable GPU). */
    public void retry() {
        GameLibrary.check(TerrainModelAbi.sbg_setup_retry(ModelHost.model()));
    }

    public Snapshot snapshot() {
        try (Scratch s = Scratch.open()) {
            MemorySegment now = s.bytes(sbg_setup.BYTES);
            GameLibrary.check(TerrainModelAbi.sbg_setup_get(ModelHost.model(), now));
            List<Step> steps = new ArrayList<>(STEPS.length);
            for (StepId id : STEPS) {
                long at = sbg_setup.steps + id.ordinal() * sbg_setup_step.BYTES;
                steps.add(new Step(id, STATUSES[sbg_setup_step.get_status(now, at)], NativeApi.text(sbg_setup_step.get_detail(now, at)),
                    sbg_setup_step.get_fraction(now, at)));
            }
            return new Snapshot(OUTCOMES[sbg_setup.get_outcome(now)], List.copyOf(steps), NativeApi.text(sbg_setup.get_activity(now)),
                NativeApi.text(sbg_setup.get_message(now)), sbg_setup.get_elapsed_ms(now), sbg_setup.get_work_needed(now) != 0);
        }
    }

    /**
     * Whether the setup screen belongs between the intro and the main menu: while setup works, when it
     * failed, the first time the model turns out unavailable, and briefly after a launch that downloaded,
     * loaded or compiled something (so the player sees it finish). An unchanged install shows nothing.
     */
    public boolean shouldShowScreen() {
        return GameLibrary.check(TerrainModelAbi.sbg_setup_shows(ModelHost.model())) != 0;
    }
}
