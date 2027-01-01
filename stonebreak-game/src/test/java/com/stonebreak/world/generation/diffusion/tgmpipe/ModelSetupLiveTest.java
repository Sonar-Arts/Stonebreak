package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.TerrainModelAbi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The game-launch setup for real, against this checkout: gets the pinned CUDA compiler if it is missing, opens the
 * model's native export on the GPU and compiles the kernels. Opt-in ({@code -Dstonebreak.modelSetup.live=true}): needs
 * an NVIDIA GPU, the native terrain library, the model release (Git LFS) and network for the first NVRTC download.
 */
class ModelSetupLiveTest {

    private static boolean live() {
        return Boolean.getBoolean("stonebreak.modelSetup.live");
    }

    /** In a folder without a model: the setup gets the compiler and ends at the step after it. */
    @Test
    void downloadsThePinnedNvrtc(@TempDir Path root) {
        assumeTrue(live(), "opt-in: -Dstonebreak.modelSetup.live=true");
        assumeTrue(System.getProperty("stonebreak.terrain.nvrtc") == null, "an NVRTC override would be taken instead of downloading");
        String old = System.setProperty("user.dir", root.toString());
        try (NativeModel model = NativeModel.ofThisMachine()) {
            GameLibrary.check(TerrainModelAbi.sbg_setup_start(model.model));
            String said = model.waitForSetup(_ -> true);
            assertNotNull(said);
            assertTrue(model.setup().contains("1 2 -1.0 NVRTC 12.9.86"), model.setup().toString());
            assertTrue(Files.isDirectory(root.resolve("Models/tools/nvrtc/12.9.86")), said);
        } finally {
            System.setProperty("user.dir", old);
        }
    }

    @Test
    void setsUpTheModelFromWhateverIsThere() throws InterruptedException {
        assumeTrue(live(), "opt-in: -Dstonebreak.modelSetup.live=true");
        ModelSetup setup = ModelSetup.getInstance();
        long t0 = System.nanoTime();
        setup.start();
        String last = "";
        while (setup.snapshot().outcome() == ModelSetup.Outcome.RUNNING) {
            ModelSetup.Snapshot s = setup.snapshot();
            String line = s.steps().stream().filter(st -> st.status() == ModelSetup.Status.RUNNING)
                    .map(st -> st.id() + ": " + st.detail() + (st.fraction() >= 0 ? String.format(" [%.0f%%]", 100 * st.fraction()) : ""))
                    .findFirst().orElse("");
            if (!line.equals(last)) {
                System.out.printf("%6.1f s  %s%n", (System.nanoTime() - t0) / 1e9, line);
                last = line;
            }
            Thread.sleep(200);
        }
        ModelSetup.Snapshot s = setup.snapshot();
        s.steps().forEach(st -> System.out.println("  " + st.status() + "  " + st.id().title + "  " + st.detail()));
        System.out.println("outcome " + s.outcome() + " after " + s.elapsedMs() + " ms, work needed " + s.workNeeded()
                + (s.message() != null ? ", " + s.message() : ""));
        assertEquals(ModelSetup.Outcome.READY, s.outcome(), s.message());
        assertTrue(Files.isRegularFile(Path.of(NativeModel.GAME.place(TerrainModelAbi.SBG_MODEL_KERNELS), ".stonebreak-setup")), "stamp written");
        assertNull(NativeModel.GAME.waitForSetup(_ -> true));
    }
}
