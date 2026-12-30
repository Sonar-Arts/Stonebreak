package com.stonebreak.openmason.assets.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openmason.main.systems.particles.FxCatalog;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.gameplay.SboGameplayCodec;
import com.stonebreak.mobs.sbe.SbeEntityKind;
import com.stonebreak.openmason.StonebreakSession;
import com.stonebreak.openmason.StonebreakTestTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * An agent's draft writes the files, byte for byte, that the Java editors wrote before they went (OpenMason #211). Their
 * recordings, which the C++ editor is held to as well, lie in OpenMason ({@code cenda/tests/fixtures/editor/assets},
 * README.md there): skipped without a checkout of it beside this one ({@code -Dopenmason.checkout=<folder>} for another).
 */
@Tag("integration")
class AssetDraftRecordingTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    /** One of each sort: states, clips, samples, a mesh, held points, FX, neighbour shapes, a fuel table, old fields, a character. */
    private static final List<String> RESAVED = List.of("files/sbo/blocks/SB_Bed.sbo", "files/sbo/blocks/SB_Campfire.sbo",
            "files/sbo/blocks/SB_Furnace.sbo", "files/sbo/items/SB_Fishing_Rod.sbo", "files/sbo/items/SB_Torch.sbo",
            "files/sbe/Mobs/SB_Goblin.sbe", "sbo/blocks/SB_Oak_Door.sbo", "sbo/blocks/SB_Grass.sbo", "sbe/Mobs/SB_Cow.sbe");
    private static final Map<String, String> FIELDS = Map.of("id", "objectId", "name", "objectName", "type", "objectType",
            "pack", "objectPack", "author", "author", "description", "description");

    @TempDir
    Path tmp;
    private Path recordings;
    private Path game;

    @BeforeEach
    void recordings() {
        String said = System.getProperty("openmason.checkout");
        Path checkout = said != null ? Path.of(said)
                : StonebreakTestTree.resources() == null ? Path.of("") : StonebreakTestTree.resources().resolve("../../../../../OpenMason").normalize();
        recordings = checkout.resolve("openmason-engine/cenda/tests/fixtures/editor/assets");
        game = checkout.resolve("test-fixtures/stonebreak/resources");
        assumeTrue(Files.isRegularFile(recordings.resolve("resaved.json")), "no recordings at " + recordings);
        StonebreakSession.install();
    }

    @AfterEach
    void noTarget() {
        StonebreakSession.clear();
    }

    private AssetDraft open(String name) {
        AssetDraft draft = name.endsWith(".sbo") ? new SboDraft(FxCatalog::presets) : new SbeDraft(FxCatalog::presets);
        assertTrue(draft.open((name.startsWith("files/") ? recordings : game).resolve(name).toString()), name);
        return draft;
    }

    /** {@code [[entry, sha256], ...]} of what the draft writes. */
    private JsonNode written(AssetDraft draft, String name) throws Exception {
        Path file = tmp.resolve(name.substring(name.lastIndexOf('/') + 1));
        assertTrue(draft.write(file.toString()), name);
        var out = JSON.createArrayNode();
        try (InputStream in = Files.newInputStream(file); ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                out.addArray().add(e.getName())
                        .add(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip.readAllBytes())));
            }
        }
        return out;
    }

    @Test
    void aFileThatIsDescribedAndSavedIsTheOneTheEditorsWrote() throws Exception {
        JsonNode recorded = JSON.readTree(recordings.resolve("resaved.json").toFile());
        for (String name : RESAVED) {
            var wanted = JSON.createArrayNode();
            recorded.path("files").path(name).forEach(e -> wanted.addArray().add(e.get(0)).add(e.get(1)));
            assertTrue(wanted.size() > 1, name);
            AssetDraft draft = open(name);
            draft.apply(JSON.createObjectNode().set("description", recorded.path("description")));
            assertEquals(wanted, written(draft, name), name);
        }
    }

    /** The edits of a script that change the manifest alone, one after the other; what embeds something ends it. */
    @Test
    void editsOfTheManifestAreWrittenAsTheEditorsWroteThem() throws Exception {
        int compared = 0;
        for (String script : List.of("clay", "cow", "furnace", "furnace-data", "kelp", "stone-pickaxe", "torch")) {
            List<String> lines = Files.readAllLines(recordings.resolve("steps/" + script + ".jsonl"));
            String name = JSON.readTree(lines.getFirst()).path("file").asText();
            AssetDraft draft = open(name);
            for (String line : lines.subList(1, lines.size())) {
                JsonNode step = JSON.readTree(line), after = step.path("after");
                if (step.path("op").asText().equals("loaded")) continue;
                if (!play(step, draft)) break;
                if (!after.has("manifest")) continue; // the form was wrong: the records refuse such data, a draft never has it
                if (step.at("/form/category").asText("-").isEmpty()) continue; // emptied by hand; read from a file it is "BLOCKS"
                var wanted = JSON.createArrayNode();
                wanted.addArray().add("manifest.json").add(after.path("manifest"));
                after.path("entries").forEach(wanted::add);
                if (after.has("conflict")) assertEquals(after.path("conflict").asText(), draft.validate(), script + " " + step);
                assertEquals(wanted, written(draft, name), script + " " + step);
                compared++;
            }
        }
        assertTrue(compared >= 50, compared + " steps");
    }

    /** Makes the edit; false when a draft has no way to. */
    private static boolean play(JsonNode step, AssetDraft draft) throws IOException {
        ObjectNode patch = JSON.createObjectNode();
        switch (step.path("op").asText()) {
            case "set" -> patch.set(FIELDS.get(step.path("field").asText()), step.path("value"));
            case "rendering" -> patch.putObject("rendering").put("renderLayer", step.path("layer").asText())
                    .put("transparent", step.path("transparent").asBoolean());
            case "form" -> {
                if (step.path("section").asText().equals("stonebreak.sbe.entity-type")) {
                    patch.put("entityType", SbeEntityKind.values()[step.at("/form/index").asInt()].id());
                } else {
                    put(step.path("data"), (SboDraft) draft);
                    return true;
                }
            }
            default -> {
                return false;
            }
        }
        draft.apply(patch);
        return true;
    }

    /** Puts what a section's form wrote into the game data. */
    private static void put(JsonNode data, SboDraft draft) throws IOException {
        SboGameplay now = SboGameplay.of(draft.document());
        ObjectNode all = now.isEmpty() ? JSON.createObjectNode()
                : (ObjectNode) JSON.readTree(JSON.writeValueAsString(SboGameplayCodec.INSTANCE.encode(now)));
        data.properties().forEach(f -> {
            if (f.getValue().isNull()) all.remove(f.getKey());
            else all.set(f.getKey(), f.getValue());
        });
        SboGameplay next = all.isEmpty() ? SboGameplay.NONE : SboGameplayCodec.INSTANCE.decode(all);
        draft.replace(next.applyTo(draft.document()));
    }
}
