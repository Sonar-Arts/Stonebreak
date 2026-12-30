package com.stonebreak.openmason;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.engine.rendering.particles.FxPresets;
import com.openmason.engine.rendering.particles.omfx.OmfxCodec;
import com.openmason.engine.rendering.particles.omfx.OmfxDocument;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.format.sbt.SBTCodec;
import com.stonebreak.format.sbt.SBTFormat;
import com.stonebreak.fx.sbfx.SbfxDocument;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.held.HeldGrip;
import com.stonebreak.items.held.HeldGrips;
import com.stonebreak.ui.runtime.GameUiAssets;
import com.stonebreak.ui.runtime.GameUiHost;
import com.stonebreak.fx.sbfx.SbfxCodec;
import com.stonebreak.rendering.models.entities.HeldItemFrames;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.ui.runtime.GameUiResources;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code META-INF/openmason/plugin.json} is all of this plugin: what Open Mason knows about Stonebreak. It cannot ask the game's
 * classes, so what it says is held to them here.
 */
class StonebreakManifestTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String name) throws IOException {
        try (InputStream in = StonebreakManifestTest.class.getResourceAsStream("/META-INF/openmason/" + name)) {
            assertNotNull(in, name);
            return JSON.readTree(in);
        }
    }

    private static JsonNode sboManifest(Path sbo) throws IOException {
        try (ZipFile zip = new ZipFile(sbo.toFile())) {
            return JSON.readTree(zip.getInputStream(zip.getEntry("manifest.json")));
        }
    }

    private static JsonNode firstPresent(JsonNode root, JsonNode pointers) {
        for (JsonNode pointer : pointers) {
            JsonNode value = root.at(pointer.asText());
            if (!value.isMissingNode()) return value;
        }
        return null;
    }

    private static boolean whenMatches(JsonNode root, JsonNode pointers) {
        for (JsonNode pointer : pointers) {
            if (!root.at(pointer.asText()).isMissingNode()) return true;
        }
        return false;
    }

    private static float[] vector(JsonNode node, String name) {
        float[] out = new float[3];
        JsonNode values = node.path(name);
        for (int i = 0; i < out.length; i++) {
            JsonNode value = values.get(i);
            if (value != null) out[i] = value.floatValue();
        }
        return out;
    }

    private static Matrix4f trs(JsonNode node) {
        float[] position = vector(node, "position");
        float[] rotation = vector(node, "rotation");
        JsonNode scale = node.path("scale");
        return new Matrix4f()
                .translate(position[0], position[1], position[2])
                .rotateXYZ((float) Math.toRadians(rotation[0]), (float) Math.toRadians(rotation[1]),
                        (float) Math.toRadians(rotation[2]))
                .scale(scale.isNumber() ? scale.floatValue() : 1.0f);
    }

    @Test
    void theGameTargetIsThisGame() throws IOException {
        JsonNode manifest = json("plugin.json");
        JsonNode target = manifest.at("/contributes/gameTargets/0");
        assertEquals("stonebreak", manifest.path("id").asText());
        assertEquals("stonebreak", target.path("id").asText());  // projects name it
        assertEquals("stonebreak", target.path("namespace").asText());
        assertEquals(GameUiAssets.RESOURCE_ROOT, target.path("uiContent").asText() + "/");

        // Where a checkout has its resources, and in them what the target speaks of.
        Path checkout = StonebreakTestTree.resources().getParent().getParent().getParent().getParent();
        assertEquals(StonebreakTestTree.resources(), checkout.resolve(target.at("/resources/search").asText()));
        assertTrue(Files.isDirectory(StonebreakTestTree.resources().resolve(target.at("/resources/marker").asText())));
        for (String shipped : List.of("sbo.block", "sbo.item", "sbe.mob", "sbe.clothing", "sbfx")) {
            Path folder = StonebreakTestTree.resources().resolve(target.path("folders").path(shipped).asText("(none)"));
            assertTrue(Files.isDirectory(folder), shipped + ": " + folder);
        }
    }

    /** Every sprite item the game holds, on the socket and at the place of its held-item pass: {@code grip . HeldItemFrames.SPRITE}. */
    @Test
    void theHeldItemsAreTheGames() throws IOException {
        HeldSource source = new HeldSource(0);
        assertEquals("stonebreak.held", source.json.path("id").asText());  // previews that are saved name it
        Set<String> wanted = new TreeSet<>();
        List<String> differences = new ArrayList<>();
        for (ItemType type : ItemType.values()) {
            HeldGrip grip = type.entry().isPresent() ? HeldGrips.of(type) : null;
            if (grip == null) continue;
            String objectId = ItemType.objectIdFor(type);
            wanted.add(objectId + " " + type.getName());
            source.compare(objectId, grip.socket(), new Matrix4f(grip.local()).mul(HeldItemFrames.SPRITE), differences);
        }
        Set<String> described = new TreeSet<>();
        source.items.forEach((id, item) -> described.add(id + " " + item.path("objectName").asText()));
        assertEquals(wanted, described);
        assertTrue(differences.isEmpty(), String.join("\n", differences));
        assertTrue(wanted.size() >= 30, "compared " + wanted.size() + " held items");
    }

    /** The game holds a block by its grip, as a unit cube on the origin. */
    @Test
    void theHeldBlocksAreTheGamesOwn() throws IOException {
        HeldSource source = new HeldSource(1);
        assertTrue(source.json.at("/frame/fit").asBoolean());
        List<String> differences = new ArrayList<>();
        for (String objectId : source.items.keySet()) {
            BlockType block = BlockType.getByObjectId(objectId);
            HeldGrip grip = block == null ? null : HeldGrips.of(block);
            if (grip == null) differences.add(objectId + ": the game does not hold it");
            else source.compare(objectId, grip.socket(), grip.local(), differences);
        }
        assertTrue(differences.isEmpty(), String.join("\n", differences));
        assertTrue(source.items.size() >= 30, "compared " + source.items.size() + " held blocks");
    }

    /** One of the manifest's {@code heldItems}, read by the rules of OpenMason's plugins.md. */
    private static final class HeldSource {
        final JsonNode json;
        final Map<String, JsonNode> items = new TreeMap<>();  // the manifests of its SBOs by object id
        private final JsonNode defaults;
        private final Matrix4f frame;

        HeldSource(int index) throws IOException {
            JsonNode manifest = json("plugin.json");
            json = manifest.at("/contributes/heldItems/" + index);
            String folder = manifest.at("/contributes/gameTargets/0/folders").path(json.path("folder").asText()).asText();
            Path resources = StonebreakTestTree.resources();
            try (Stream<Path> sbos = Files.list(resources.resolve(folder))) {
                for (Path sbo : sbos.filter(f -> f.toString().endsWith(".sbo")).toList()) {
                    JsonNode item = sboManifest(sbo);
                    items.put(item.path("objectId").asText(), item);
                }
            }
            defaults = JSON.readTree(Files.readString(resources.resolve(json.at("/defaults/file").asText())));
            frame = trs(json.path("frame"));
        }

        private JsonNode grip(JsonNode item) {
            JsonNode own = firstPresent(item, json.path("grip"));
            if (own != null) return own;
            for (JsonNode rule : json.at("/defaults/grips")) {
                boolean fits = !rule.has("when") || whenMatches(item, rule.path("when"));
                for (Map.Entry<String, JsonNode> is : rule.path("is").properties()) {
                    fits &= item.at(is.getKey()).asText().equals(is.getValue().asText());
                }
                if (fits) return defaults.at(rule.path("grip").asText());
            }
            return null;
        }

        void compare(String objectId, String socket, Matrix4fc offset, List<String> differences) throws IOException {
            JsonNode item = items.get(objectId);
            JsonNode grip = item == null ? null : grip(item);
            if (grip == null || grip.isMissingNode()) {
                differences.add(objectId + (item == null ? ": no SBO" : ": no grip"));
                return;
            }
            if (!socket.equals(grip.path("socket").asText())) {
                differences.add(objectId + ": socket " + socket + " != " + grip.path("socket").asText());
            }
            Matrix4f described = trs(grip).mul(frame);
            if (!described.equals(offset, 1e-4f)) differences.add(objectId + ": offset " + offset + " != " + described);
        }
    }

    @Test
    void theFxContainerIsTheGames() throws IOException {
        JsonNode manifest = json("plugin.json");
        assertEquals(1, manifest.at("/contributes/fxContainers").size());
        JsonNode container = manifest.at("/contributes/fxContainers/0");
        assertEquals(SbfxCodec.FILE_EXTENSION, container.path("extension").asText());
        assertEquals("stonebreak", container.path("target").asText());
        String folder = manifest.at("/contributes/gameTargets/0/folders").path(container.path("folder").asText()).asText();
        try (Stream<Path> shipped = Files.list(StonebreakTestTree.resources().resolve(folder))) {
            assertTrue(shipped.anyMatch(f -> f.toString().endsWith(SbfxCodec.FILE_EXTENSION)), folder);
        }

        // It has the fields of a file the game's own writer makes, in their order, and says the same in each that is always the same.
        OmfxDocument fx = OmfxDocument.of(FxPresets.CAMPFIRE).withAuthor("somebody");
        JsonNode written = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(SbfxCodec.write(SbfxDocument.of(fx))))) {
            for (ZipEntry e; written == null && (e = zip.getNextEntry()) != null; ) {
                if (e.getName().equals("manifest.json")) written = JSON.readTree(zip.readAllBytes());
            }
        }
        assertNotNull(written);
        Map<String, String> words = Map.of("$objectId", SbfxDocument.objectIdFor(fx.id()), "$id", fx.id(), "$author", fx.author(),
                "$format", OmfxCodec.FORMAT, "$formatVersion", String.valueOf(OmfxCodec.VERSION),
                "$checksum", written.path("checksum").asText());
        List<String> wanted = new ArrayList<>(), described = new ArrayList<>();
        written.properties().forEach(f -> wanted.add(f.getKey() + " " + f.getValue().asText()));
        container.path("manifest").properties().forEach(f -> {
            String value = f.getValue().asText();
            described.add(f.getKey() + " " + words.getOrDefault(value, value));
        });
        assertEquals(wanted, described);

        assertTrue(container.path("selfContained").asBoolean(), "the game looks for pictures nowhere else");
    }

    /** What host.json and widgets.json say is held to the game by UiHostFilesTest, looks.lua by OpenMason (UiLooksRecordingTest). */
    @Test
    void theUiHostIsTheGames() throws IOException {
        JsonNode manifest = json("plugin.json");
        assertEquals(1, manifest.at("/contributes/uiHosts").size());
        JsonNode host = manifest.at("/contributes/uiHosts/0");
        assertEquals("stonebreak", host.path("target").asText());
        assertEquals(GameUiHost.FIXTURE_RESOURCE, host.path("fixture").asText());
        assertEquals(GameUiResources.TYPEFACE_RESOURCE, "/" + host.path("font").asText());
        for (String file : List.of("host", "widgets", "looks")) {
            try (InputStream in = StonebreakManifestTest.class.getResourceAsStream("/META-INF/openmason/" + host.path(file).asText())) {
                assertNotNull(in, file);
            }
        }
        for (String file : List.of("fixture", "font")) {
            assertTrue(Files.isRegularFile(StonebreakTestTree.resources().resolve(host.path(file).asText())), file);
        }
    }

    @Test
    void theTextureContainerIsTheSbt() throws IOException {
        JsonNode manifest = json("plugin.json");
        assertEquals(1, manifest.at("/contributes/textureContainers").size());
        JsonNode container = manifest.at("/contributes/textureContainers/0");
        assertEquals(SBTFormat.FILE_EXTENSION, container.path("extension").asText());
        assertEquals(SBTFormat.MANIFEST_FILENAME, container.path("manifest").asText());
        assertEquals(SBTFormat.EMBEDDED_OMT_FILENAME, container.path("texture").asText());

        // Of what a shipped one says about itself, a new .omt changes these two fields and no other.
        byte[] sbt = Files.readAllBytes(StonebreakTestTree.resources().resolve("ui/recipeScreen/Elm_UI.sbt"));
        SBTCodec codec = new SBTCodec();
        byte[] omt = Arrays.copyOf(codec.unwrapOmt(sbt), 1000);
        JsonNode before = sbtManifest(sbt), after = sbtManifest(codec.rewrap(sbt, omt));
        List<String> changed = new ArrayList<>();
        after.properties().forEach(f -> {
            if (!f.getValue().equals(before.path(f.getKey()))) changed.add("/" + f.getKey());
        });
        assertEquals(List.of(container.path("checksum").asText(), container.path("written").asText()), changed);
        assertEquals(before.size(), after.size());
    }

    private static JsonNode sbtManifest(byte[] sbt) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(sbt))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().equals(SBTFormat.MANIFEST_FILENAME)) return JSON.readTree(zip.readAllBytes());
            }
        }
        throw new IOException("no manifest");
    }

    /** The game's folder is a setting of the page the target names. */
    @Test
    void theCheckoutIsASetting() throws IOException {
        JsonNode manifest = json("plugin.json");
        JsonNode page = manifest.at("/contributes/preferencePages/0"), setting = manifest.at("/contributes/gameTargets/0/resources/setting");
        assertEquals(page.path("id").asText(), setting.path("page").asText());
        assertTrue(json(page.path("schema").asText()).path("properties").has(setting.path("key").asText()));
    }

    /** The shapes a template borrows from the game are there. */
    @Test
    void theBiomeTemplateFindsItsModels() throws IOException {
        JsonNode template = json("plugin.json").at("/contributes/projectTemplates/0");
        assertEquals("stonebreak", template.path("target").asText());
        Set<String> names = new TreeSet<>();
        int borrowed = 0;
        for (JsonNode m : template.path("models")) {
            assertTrue(names.add(m.path("name").asText()));
            if (!m.has("asset")) continue;
            ++borrowed;
            assertTrue(Files.isRegularFile(StonebreakTestTree.resources().resolve(m.path("asset").asText())), m.toString());
        }
        assertTrue(borrowed > 0 && names.contains(template.path("open").asText()), names.toString());
    }

    /** The agents' tools: each is described and says which operation of the editor it is. What they do is tested by OpenMason (editor_agent_assets). */
    @Test
    void theAgentToolsAreDescribed() throws IOException {
        Set<String> names = new TreeSet<>();
        for (JsonNode group : json("plugin.json").at("/contributes/agentTools")) {
            for (JsonNode tool : json(group.path("file").asText()).path("tools")) {
                String name = tool.path("name").asText();
                assertTrue(names.add(name), name);
                assertFalse(tool.path("description").asText().isBlank(), name);
                assertEquals("object", tool.at("/inputSchema/type").asText(), name);
                assertTrue(tool.has("does"), name);
            }
        }
        assertTrue(names.containsAll(Set.of("sbo_export", "sbe_export", "sbo_item_mesh", "asset_list")), names.toString());
    }

    /** What agents read, and where they may write. */
    @Test
    void theGuideAndTheConventionsAreThereAndFilesAreSavedWhereTheGameLooks() throws IOException {
        JsonNode contributes = json("plugin.json").path("contributes");
        for (String kind : List.of("guides", "knowledge")) {
            assertFalse(contributes.path(kind).isEmpty(), kind);
            for (JsonNode text : contributes.path(kind)) assertFalse(resource(text.path("file").asText()).isBlank(), text.path("id").asText());
        }

        Map<String, String> extensions = new TreeMap<>();
        for (JsonNode type : contributes.path("fileTypes")) {
            extensions.put(type.path("id").asText(), type.path("extension").asText());
            if (!type.has("save")) continue;
            assertEquals("target", type.at("/save/root").asText());
            assertTrue(contributes.at("/gameTargets/0/folders").has(type.at("/save/folder").asText()), type.toString());
        }
        assertEquals(Map.of("sbo", SBOFormat.FILE_EXTENSION, "sbe", SBEFormat.FILE_EXTENSION, "sbt", SBTFormat.FILE_EXTENSION), extensions);
    }

    /** A file the manifest names that is not beside it, but in the plugin. */
    private static String resource(String name) throws IOException {
        try (InputStream in = StonebreakManifestTest.class.getResourceAsStream("/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
