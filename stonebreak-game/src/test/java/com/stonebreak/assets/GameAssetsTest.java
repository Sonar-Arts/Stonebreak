package com.stonebreak.assets;

import com.openmason.engine.assets.AssetRegistry;
import com.openmason.engine.assets.AssetType;
import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.fx.FxLibrary;
import com.stonebreak.fx.sbfx.Sbfx;
import com.stonebreak.ui.runtime.GameUiDocuments;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The game's assets in the engine's registry (OpenMason#133): every shipped file is in its catalog, an asset is loaded
 * once however it is asked for, and a changed file reloads exactly what was made from it.
 */
class GameAssetsTest {

    private static final Path RESOURCES = Path.of("src/main/resources");

    @BeforeEach
    void nativeRegistry() {
        assumeTrue(AssetRegistry.isAvailable(), AssetRegistry.unavailableReason());
    }

    private static List<Path> files(String folder, String suffix) throws Exception {
        try (Stream<Path> s = Files.list(RESOURCES.resolve(folder))) {
            return s.filter(p -> p.getFileName().toString().endsWith(suffix)).sorted().toList();
        }
    }

    private static TreeSet<String> ids(Collection<SBOParseResult> sbos) {
        return sbos.stream().map(SBOParseResult::getObjectId).collect(Collectors.toCollection(TreeSet::new));
    }

    @Test
    void everyShippedBlockAndItemIsInItsCatalog() throws Exception {
        for (String folder : List.of("sbo/blocks", "sbo/items")) {
            List<SBOParseResult> direct = new ArrayList<>();
            for (Path p : files(folder, ".sbo")) direct.add(SBOParseResult.read(p));
            Collection<SBOParseResult> catalog = folder.endsWith("blocks") ? GameContent.get().blocks() : GameContent.get().items();
            assertFalse(direct.isEmpty());
            assertEquals(direct.size(), catalog.size(), folder);
            assertEquals(ids(direct), ids(catalog), folder);
        }
    }

    @Test
    void everyShippedEntityIsInItsCatalog() throws Exception {
        int shipped = files("sbe/Mobs", ".sbe").size() + files("sbe/Vehicles", ".sbe").size();
        assertEquals(shipped, GameAssets.entities().size());
    }

    @Test
    void everyShippedFxIsInTheLibrary() throws Exception {
        assertEquals(files("sbfx", Sbfx.FILE_EXTENSION).size(), GameAssets.fx().size());
    }

    @Test
    void aModelIsLoadedOnceAndSharedWithItsCatalog() {
        EntityAsset cow = GameAssets.model("/sbe/Mobs/SB_Cow.sbe");
        assertSame(cow, GameAssets.model("/sbe/Mobs/SB_Cow.sbe"));
        assertSame(cow, GameAssets.entities().get(cow.objectId()));
    }

    @Test
    void aMissingAssetSaysSo() throws Exception {
        assertThrows(IllegalStateException.class, () -> GameAssets.model("/sbe/Mobs/SB_Nobody.sbe"));
        assertThrows(FileNotFoundException.class, () -> GameUiDocuments.readScreen("no_such_screen"));
        assertNull(GameAssets.openWatched("/sounds/no_such_sound.wav"));
    }

    @Test
    void soundEffectsAreReadAsTheyShip() throws Exception {
        try (InputStream in = GameAssets.openWatched("/sounds/BlockPickup.wav")) {
            assertNotNull(in);
            assertArrayEquals(Files.readAllBytes(RESOURCES.resolve("sounds/BlockPickup.wav")), in.readAllBytes());
        }
    }

    // ── what a changed file reloads ─────────────────────────────────────────

    /** Reports {@code path} as changed and lands the reload; returns how many assets it reloads. */
    private static int change(String path) throws InterruptedException {
        long before = GameAssets.REGISTRY.stats().reloads();
        int reloading = GameAssets.REGISTRY.changed(path, AssetRegistry.Change.MODIFIED);
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (reloading > 0 && GameAssets.REGISTRY.stats().reloads() == before) {
            assertTrue(System.nanoTime() < deadline, "the reload of " + path + " never landed");
            GameAssets.REGISTRY.update(Long.MAX_VALUE);
            Thread.sleep(1);
        }
        return reloading;
    }

    private static <T> List<String> heard(AssetType<T> type) {
        List<String> ids = java.util.Collections.synchronizedList(new ArrayList<>());
        GameAssets.REGISTRY.onReload(type, (id, old, now) -> {
            assertNotNull(old);
            assertNotSame(old, now);
            ids.add(id);
        });
        return ids;
    }

    @Test
    void aChangedBlockReloadsTheBlocksAndNothingElse() throws Exception {
        Collection<SBOParseResult> blocks = GameContent.get().blocks();
        Collection<SBOParseResult> items = GameContent.get().items();
        FxLibrary fx = GameAssets.fx();
        assertEquals(1, change("/sbo/blocks/SB_Stone.sbo"), "made directly from the file; the catalog follows");

        assertEquals(blocks, GameContent.get().blocks(), "the game goes on with the old ones until it takes the new");
        assertTrue(GameContent.get().changed());
        GameContent.get().take();
        assertFalse(GameContent.get().changed());
        assertEquals(ids(blocks), ids(GameContent.get().blocks()));
        assertEquals(items, GameContent.get().items());
        assertSame(fx, GameAssets.fx());
        // Every other block is the object it was.
        List<SBOParseResult> before = List.copyOf(blocks), after = List.copyOf(GameContent.get().blocks());
        long replaced = java.util.stream.IntStream.range(0, before.size())
            .filter(i -> before.get(i) != after.get(i)).count();
        assertEquals(1, replaced);
    }

    @Test
    void aChangedFxReloadsTheLibrary() throws Exception {
        FxLibrary fx = GameAssets.fx();
        String file = files("sbfx", Sbfx.FILE_EXTENSION).getFirst().getFileName().toString();
        assertEquals(1, change("/sbfx/" + file));
        assertNotSame(fx, GameAssets.fx());
        assertEquals(fx.size(), GameAssets.fx().size());
    }

    @Test
    void aScreenIsMadeOfItsDocumentAndEverythingItUses() throws Exception {
        GameUiDocuments.readScreen("pause");
        List<String> screens = heard(GameAssets.SCREENS);
        change("/ui/content/UI/stonebreak/ui/screens/pause.omui");
        assertEquals(List.of("pause"), screens);

        // Something it uses: every shared file its import read counts, whichever those are.
        screens.clear();
        int uses = 0;
        try (Stream<Path> all = Files.walk(RESOURCES.resolve("ui/content/UI"))) {
            for (Path p : all.filter(Files::isRegularFile).filter(p -> !p.toString().contains("/screens/")).toList()) {
                uses += change("/" + RESOURCES.relativize(p).toString().replace('\\', '/')) > 0 ? 1 : 0;
            }
        }
        assertTrue(uses > 0, "the screen's shared fonts, textures or components");
        assertFalse(screens.isEmpty());
    }

    @Test
    void anUnusedFileReloadsNothing() throws Exception {
        GameContent.get().blocks();
        assertEquals(0, change("/logback.xml"));
    }

    @Test
    void droppingRunsEveryRegisteredCacheEvenAfterOneFails() {
        List<String> dropped = new ArrayList<>();
        AssetCaches.onReload(AssetCaches.From.SBO, () -> {
            dropped.add("first");
            throw new IllegalStateException("a cache that cannot be dropped (expected in this test's log)");
        });
        AssetCaches.onReload(AssetCaches.From.SBO, () -> dropped.add("second"));
        AssetCaches.onReload(AssetCaches.From.MODELS, () -> dropped.add("models"));
        AssetCaches.drop(AssetCaches.From.SBO);
        assertEquals(List.of("first", "second"), dropped);
    }
}
