package com.stonebreak.assets;

import com.openmason.engine.assets.Asset;
import com.openmason.engine.assets.AssetRegistry;
import com.openmason.engine.assets.AssetSource;
import com.openmason.engine.assets.AssetType;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.gameplay.SboGameplay;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Hot reload across the two languages (#479): the blocks' files are libstonebreak's assets, and a Java asset is made from one of them. Edited
 * while the game runs, both change together; what a running game cannot take waits for the next start.
 */
@Timeout(60)
class GameContentTest {

    private static final Path SHIPPED = Path.of("src/main/resources/sbo");
    private static final String STONE = "/sbo/blocks/SB_Stone.sbo";

    @TempDir
    Path dir;
    private AssetRegistry assets;
    private GameContent content;
    private AssetType<String> labels;

    @BeforeEach
    void open() throws IOException {
        for (String kind : List.of("blocks", "items")) {
            Path to = Files.createDirectories(dir.resolve("sbo").resolve(kind));
            try (var files = Files.list(SHIPPED.resolve(kind))) {
                for (Path f : files.toList()) Files.copy(f, to.resolve(f.getFileName()));
            }
        }
    }

    private void start(int workers) {
        AssetSource source = AssetSource.overlay(dir, AssetSource.resources(_ -> null, _ -> null));
        assets = new AssetRegistry(source, workers);
        labels = assets.type("label", load -> {
            SBOParseResult sbo = content.require(load, load.id());
            return sbo.getObjectName() + " " + hardness(sbo);
        });
        content = new GameContent(assets, source);
    }

    @AfterEach
    void close() {
        if (assets != null) assets.close();
    }

    private static float hardness(SBOParseResult sbo) {
        return SboGameplay.of(sbo).gameProperties().hardness();
    }

    /** Saves a file as an editor would, its manifest edited. */
    private void edit(String from, String to, UnaryOperator<String> edit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(SHIPPED.resolve("blocks").resolve(from))); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                byte[] bytes = in.readAllBytes();
                if (e.getName().equals("manifest.json")) {
                    String text = new String(bytes, StandardCharsets.UTF_8), edited = edit.apply(text);
                    assertNotEquals(text, edited, "nothing edited");
                    bytes = edited.getBytes(StandardCharsets.UTF_8);
                }
                zip.putNextEntry(new ZipEntry(e.getName()));
                zip.write(bytes);
            }
        }
        write(to, out.toByteArray());
    }

    private void write(String name, byte[] bytes) throws IOException {
        Files.write(dir.resolve("sbo/blocks").resolve(name), bytes);
    }

    private void updateUntil(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 20_000 && !done.getAsBoolean(); i++) {
            assets.update(Long.MAX_VALUE);
            Thread.sleep(1);
        }
        assertTrue(done.getAsBoolean());
    }

    private SBOParseResult stone() {
        return content.blocks().stream().filter(b -> b.getObjectId().equals("stonebreak:stone")).findFirst().orElseThrow();
    }

    @Test
    void aBlockAndTheJavaAssetMadeFromItReloadTogether() throws Exception {
        for (int workers : new int[]{0, 3}) {
            write("SB_Stone.sbo", Files.readAllBytes(SHIPPED.resolve("blocks/SB_Stone.sbo")));
            start(workers);
            try (Asset<String> label = assets.acquire(labels, STONE)) {
                assertEquals("Stone 4.0", label.get());
                content.loaded();
                SBOParseResult before = stone();
                List<String> heard = new ArrayList<>();
                assets.onReload(labels, (_, old, now) -> heard.add(old + " -> " + now));

                edit("SB_Stone.sbo", "SB_Stone.sbo", m -> m.replace("\"hardness\": 4.0", "\"hardness\": 9.5"));
                assertTrue(assets.changed(STONE, AssetRegistry.Change.MODIFIED) > 0);
                updateUntil(() -> !heard.isEmpty() && content.changed());
                assertEquals(List.of("Stone 4.0 -> Stone 9.5"), heard);
                assertSame(before, stone(), "the game goes on with the old file until it takes the new one");
                content.take();
                assertNotSame(before, stone());
                assertEquals(9.5f, hardness(stone()));
                assertEquals(4f, hardness(before), "who still has the old one can read it");
            }
            close();
        }
    }

    @Test
    void aFileThatDoesNotLoadChangesNothing() throws Exception {
        start(2);
        try (Asset<String> label = assets.acquire(labels, STONE)) {
            label.get();
            content.loaded();
            SBOParseResult before = stone();
            write("SB_Stone.sbo", "no zip".getBytes(StandardCharsets.UTF_8));
            assets.changed(STONE, AssetRegistry.Change.MODIFIED);
            for (int i = 0; i < 200; i++) {
                assets.update(Long.MAX_VALUE);
                Thread.sleep(1);
            }
            content.take();
            assertEquals("Stone 4.0", label.get());
            assertSame(before, stone());

            edit("SB_Stone.sbo", "SB_Stone.sbo", m -> m.replace("\"hardness\": 4.0", "\"hardness\": 2.0"));
            assets.changed(STONE, AssetRegistry.Change.MODIFIED);
            updateUntil(() -> "Stone 2.0".equals(label.get()) && content.changed());
            content.take();
            assertEquals(2f, hardness(stone()));
        }
    }

    @Test
    void aRunningGameKeepsItsBlocksAndTheirNumbers() throws Exception {
        start(2);
        content.loaded();
        List<String> ids = content.blocks().stream().map(SBOParseResult::getObjectId).toList();
        SBOParseResult before = stone();

        edit("SB_Stone.sbo", "SB_Stone.sbo", m -> m.replace("\"numericId\": 3,", "\"numericId\": 3003,"));
        edit("SB_Stone.sbo", "SB_ZNew.sbo", m -> m.replace("\"objectId\": \"stonebreak:stone\"", "\"objectId\": \"stonebreak:znew\"").replace("\"numericId\": 3,", "\"numericId\": 3004,"));
        Files.delete(dir.resolve("sbo/blocks/SB_Dirt.sbo"));
        assets.changed(STONE, AssetRegistry.Change.MODIFIED);
        assets.changed("/sbo/blocks/SB_ZNew.sbo", AssetRegistry.Change.CREATED);
        assets.changed("/sbo/blocks/SB_Dirt.sbo", AssetRegistry.Change.DELETED);
        updateUntil(content::changed);
        content.take();
        assertEquals(ids, content.blocks().stream().map(SBOParseResult::getObjectId).toList());
        assertSame(before, stone(), "renumbered: at the next start");
    }
}
