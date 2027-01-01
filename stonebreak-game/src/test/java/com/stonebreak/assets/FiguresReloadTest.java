package com.stonebreak.assets;

import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.mobs.sbe.AttachmentVisual;
import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.mobs.sbe.Clothing;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.player.PlayerLooks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * A saved model file shows in the running game ({@link HotReload}): on bodies that wear it, and in the catalog of creatures. It waits for a file watcher,
 * and puts a folder in front of the game's files for as long as its process lives: run it on its own.
 */
@Tag("data")
class FiguresReloadTest {

    private static final String HAT = Clothing.PIRATE_HAT, COW = "/sbe/Mobs/SB_Cow.sbe";

    @TempDir
    private static Path changed;

    /** Before the first asset: from here on the game's files have those of a source tree in front of them. */
    @BeforeAll
    static void watch() {
        assumeFalse(GameContent.started(), "another test of this process has used the game's files");
        HotReload.start(changed);
    }

    private static byte[] shipped(String path) throws IOException {
        try (InputStream in = FiguresReloadTest.class.getResourceAsStream(path)) {
            return in.readAllBytes();
        }
    }

    private static void save(String path, byte[] bytes) throws IOException {
        Path file = changed.resolve(path.substring(1));
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    /** Frames of the game go by. */
    private static void until(BooleanSupplier there) throws InterruptedException {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!there.getAsBoolean() && System.nanoTime() < end) {
            HotReload.frame();
            Thread.sleep(5);
        }
    }

    @Test
    void aSavedModelReachesWhoeverUsesIt() throws Exception {
        BodyMounts body = PlayerLooks.previewMounts(); // the one body there is without a world
        Clothing.wear(body, "hat", "Hatzone", HAT, null);
        EntityAsset hat = worn(body);
        SbeEntityRegistry.scanAndLoad();
        EntityAsset cow = SbeEntityRegistry.get("stonebreak:cow");

        save(HAT, new byte[]{1, 2, 3});
        long ends = System.nanoTime() + 1_500_000_000L; // the watcher waits until a file is quiet
        until(() -> System.nanoTime() > ends);
        assertSame(hat, GameSbeAssets.load(HAT), "a file that does not load keeps its version");
        assertSame(hat, worn(body));

        save(HAT, shipped(Clothing.GOLD_EARRING));
        until(() -> worn(body) != hat);
        assertNotSame(hat, worn(body));
        assertSame(GameSbeAssets.load(HAT), worn(body));
        assertEquals("stonebreak:cow", SbeEntityRegistry.get("stonebreak:cow").objectId());

        save(COW, shipped(COW)); // the same again is another one too
        until(() -> SbeEntityRegistry.get("stonebreak:cow") != cow);
        assertNotSame(cow, SbeEntityRegistry.get("stonebreak:cow"));
        assertSame(GameSbeAssets.load(COW), SbeEntityRegistry.get("stonebreak:cow"));
    }

    private static EntityAsset worn(BodyMounts body) {
        BodyMounts.Mount hat = body.get("hat");
        assertNotNull(hat);
        return ((AttachmentVisual.Model) hat.visual()).asset();
    }
}
