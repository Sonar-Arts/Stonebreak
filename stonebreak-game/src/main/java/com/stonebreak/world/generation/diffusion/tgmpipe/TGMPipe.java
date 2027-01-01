package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_model_choice;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.TerrainModelRef;
import com.stonebreak.world.generation.diffusion.TGMPipeException;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleConsumer;

/**
 * The game's terrain model, {@value #MODEL_NAME}, while it runs in this process: {@code sbg_model} of libstonebreak ({@code stonebreak/terrain_model.h}),
 * which starts and stops it, queues its tiles and keeps them on disk. One pipeline serves every seed, so a world and the terrain mapper share it.
 *
 * <p>Lifecycle is explicit: {@link #ensureRunning} starts it (world load, terrain mapper), and {@link #shutdown} stops it. Requests made while it is
 * stopped fail fast. A pipeline that cannot start (no native library, no CUDA compiler, no release export) fails with the reason: there is no fallback.
 */
public final class TGMPipe {

    /** Official name of the terrain generation model every world uses. */
    public static final String MODEL_NAME = "DaedalusTGM-Exp";

    /** Tile priorities (lower goes first): the cubes being made, the far terrain by its distance, the clouds' relief, the terrain mapper. */
    public static final int PRIORITY_RELIEF = TerrainModelAbi.SBG_PRIORITY_RELIEF;
    public static final int PRIORITY_PREVIEW = TerrainModelAbi.SBG_PRIORITY_PREVIEW;

    private static final TGMPipe INSTANCE = new TGMPipe();

    private final MemorySegment model = ModelHost.model();

    private TGMPipe() {
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "tgmpipe-shutdown"));
    }

    public static TGMPipe getInstance() {
        return INSTANCE;
    }

    /** {@code sbg_model*} */
    public MemorySegment model() {
        return model;
    }

    /** What generates the terrain, for the UI: {@code "DaedalusTGM-Exp · v3"}. */
    public static String generatorLabel() {
        return INSTANCE.place(TerrainModelAbi.SBG_MODEL_LABEL);
    }

    /** {@code SBG_MODEL_*} */
    String place(int which) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> TerrainModelAbi.sbg_model_place(model, which, out, cap));
        }
    }

    /**
     * Blocks the calling (background) thread until no tile more urgent than {@link #PRIORITY_RELIEF} has been asked for
     * during {@code quietMs}, or {@code maxWaitMs} passed: work that can wait would slip into every gap between the tiles a world is waiting for.
     */
    public static void awaitQuiet(long quietMs, long maxWaitMs) {
        long began = System.nanoTime();
        try {
            for (long ms; (ms = TerrainModelAbi.sbg_model_wait_more(INSTANCE.model, quietMs,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began), maxWaitMs)) > 0; ) {
                Thread.sleep(ms);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void ensureRunning() {
        ensureRunning(fraction -> { });
    }

    /**
     * Starts the pipeline if it is not running, blocking until the setup at the start of the game is done and the model is loaded.
     * {@code progress} hears 0 when it begins and 1 when it is ready; it is not called at all when the pipeline is already up.
     *
     * @throws TGMPipeException if this machine cannot run the model, it fails to start, or this thread is interrupted meanwhile
     */
    public void ensureRunning(DoubleConsumer progress) {
        RuntimeException[] thrown = new RuntimeException[1];
        int result;
        try (Arena arena = Arena.ofConfined()) {
            result = TerrainModelAbi.sbg_model_start(model, TerrainModelAbi.sbg_model_progress_fn.pointer((user, fraction) -> {
                try {
                    if (fraction >= 0 && thrown[0] == null) progress.accept(fraction);
                } catch (Throwable e) { // nothing may be thrown into the native code
                    thrown[0] = e instanceof RuntimeException r ? r : new IllegalStateException(e);
                }
                return Thread.currentThread().isInterrupted() ? 0 : 1;
            }, arena), MemorySegment.NULL);
        }
        if (thrown[0] != null) throw thrown[0];
        TGMPipeException.check(result);
    }

    /**
     * Starts the pipeline in the background ahead of a world that will probably need it (the world list with a
     * Daedalus world selected), so entering the world does not wait for its start, with the model that world will run ({@code ref}; null =
     * the current choice). Until a world or the terrain mapper claims it ({@link #ensureRunning}), it is stopped by {@link #releasePrestart} or
     * after {@code stonebreak.tgmpipe.prestartIdleSeconds}. Never blocks the caller. {@code -Dstonebreak.tgmpipe.prestart=off}: never.
     */
    public void prestart(TerrainModelRef ref) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(TerrainModelAbi.sbg_model_prestart(model, s.of(ref == null ? null : ref.path()), s.of(ref == null ? null : ref.contentId())));
        }
    }

    /** Stops a pipeline that only {@link #prestart} started and nobody claimed. Never blocks the caller. */
    public void releasePrestart() {
        GameLibrary.check(TerrainModelAbi.sbg_model_prestart_forget(model));
    }

    /**
     * True once {@link #shutdown} stopped the pipeline on purpose (until the next {@link #ensureRunning}): tile
     * requests then fail by design, so the terrain queries that fail with them are refused quietly
     * ({@code TerrainClosedException}), not reported as terrain failures. A failed start is not a shutdown.
     */
    public boolean isShutDown() {
        return TerrainModelAbi.sbg_model_is_shut_down(model) != 0;
    }

    /** Stops the pipeline if it is running. Safe to call more than once; a JVM shutdown hook. */
    public void shutdown() {
        GameLibrary.check(TerrainModelAbi.sbg_model_stop(model));
    }

    /**
     * Fingerprint of everything that decides the tiles of such a world — world config, model and its export — as the pipeline
     * reported it when it started; null before the first start. Anything the game caches from tiles (the far terrain's kept grids) keys on it, so a
     * retrained model is never shown from a stale cache.
     */
    public String cacheNamespace(TerrainScalePreset scale, ClimateLayout layout, HeightCurveVersion curve) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> TerrainModelAbi.sbg_model_namespace(model, scale.ordinal(), layout.ordinal(), curve.number(), out, cap));
        }
    }

    /**
     * Runs the terrain model a world was created with: the server calls this when it loads a DaedalusTGM-Exp world, a remote client with the model
     * the server's welcome names (its far terrain must match). When that one is not installed the default model runs, and the returned
     * {@link TerrainModels.Choice#notice()} says so (the caller shows it in chat). A pipeline with another model is stopped; the world's next
     * {@link #ensureRunning} starts the chosen one: call this before the world asks for tiles.
     */
    public TerrainModels.Choice useWorldModel(TerrainModelRef ref) {
        TerrainModelRef world = TerrainModelRef.orLegacy(ref);
        try (Scratch s = Scratch.open()) {
            MemorySegment choice = s.bytes(sbg_model_choice.BYTES);
            GameLibrary.check(TerrainModelAbi.sbg_model_use(model, s.of(world.path()), s.of(world.contentId()), choice));
            return TerrainModels.Choice.read(choice);
        }
    }

    /** Back to the default model (the terrain mapper's previews, which become new worlds). */
    public void useDefaultModel() {
        GameLibrary.check(TerrainModelAbi.sbg_model_use_default(model));
    }
}
