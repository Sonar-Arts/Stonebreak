package com.stonebreak.openmason;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openmason.api.files.FileType;
import com.openmason.api.fx.FxExportInput;
import com.openmason.api.fx.FxExportTarget;
import com.openmason.api.mcp.McpToolContribution;
import com.openmason.api.target.GameTarget;
import com.openmason.api.viewport.HeldItemProvider;
import com.openmason.engine.rendering.particles.FxPresets;
import com.openmason.engine.rendering.particles.FxSystem;
import com.openmason.engine.rendering.particles.ParticleEffect;
import com.openmason.engine.rendering.particles.omfx.OmfxCodec;
import com.openmason.engine.rendering.particles.omfx.OmfxDocument;
import com.openmason.main.systems.mcp.McpSurface;
import com.openmason.main.systems.mcp.McpTool;
import com.openmason.main.systems.mcp.McpToolRegistry;
import com.openmason.main.systems.mcp.McpToolRegistryFactory;
import com.openmason.main.systems.mcp.ToolCapabilities;
import com.openmason.main.systems.menus.mainHub.model.ProjectTemplate;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.format.sbt.SBTCodec;
import com.stonebreak.format.sbt.SBTFormat;
import com.stonebreak.fx.sbfx.SbfxDocument;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.held.HeldGrip;
import com.stonebreak.items.held.HeldGrips;
import com.stonebreak.openmason.assets.mcp.StonebreakMcpTools;
import com.stonebreak.openmason.editor.StonebreakFileTypes;
import com.stonebreak.openmason.fx.SbfxExport;
import com.stonebreak.openmason.item.StonebreakHeldItems;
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
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code META-INF/openmason/plugin.json} describes this plugin to the C++ editor (OpenMason #7), the Java classes describe it
 * to the Java one. Until the Java editor retires both must say the same.
 */
class StonebreakManifestTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String name) throws IOException {
        try (InputStream in = StonebreakPlugin.class.getResourceAsStream("/META-INF/openmason/" + name)) {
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
    void theGameTargetIsTheJavaOne() throws IOException {
        JsonNode manifest = json("plugin.json");
        JsonNode target = manifest.at("/contributes/gameTargets/0");
        GameTarget java = StonebreakGameTarget.create();
        assertEquals(StonebreakPlugin.ID, manifest.path("id").asText());
        assertEquals(java.id(), target.path("id").asText());
        assertEquals(java.displayName(), target.path("name").asText());
        assertEquals(java.defaultNamespace(), target.path("namespace").asText());
        assertEquals(java.assetFilePrefix(), target.path("filePrefix").asText());
        assertEquals(java.legacyDefault(), target.path("legacyDefault").asBoolean());
        assertEquals(java.uiDeploy().content(), target.path("uiContent").asText());
        assertEquals(java.resources().searchPaths(), List.of(target.at("/resources/search").asText()));
        Map<String, String> folders = new TreeMap<>();
        target.path("folders").properties().forEach(e -> folders.put(e.getKey(), e.getValue().asText()));
        assertEquals(new TreeMap<>(java.folders().folders()), folders);
    }

    @Test
    void theHeldItemsAreTheJavaOnes() throws IOException {
        StonebreakHeldItems provider = new StonebreakHeldItems();
        HeldSource source = new HeldSource(0);
        assertEquals(provider.id(), source.json.path("id").asText());
        assertEquals(provider.label(), source.json.path("title").asText());

        // The same items, called the same, in the same order.
        List<String> wanted = provider.items().stream()
                .map(i -> ItemType.objectIdFor(ItemType.valueOf(i.id())) + " " + i.label()).toList();
        List<String> described = source.items.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getValue().path("objectName").asText(), String.CASE_INSENSITIVE_ORDER))
                .map(e -> e.getKey() + " " + e.getValue().path("objectName").asText()).toList();
        assertEquals(wanted, described);

        List<String> differences = new ArrayList<>();
        for (HeldItemProvider.Item item : provider.items()) {
            HeldItemProvider.Mount mount = provider.mount(item.id());
            source.compare(ItemType.objectIdFor(ItemType.valueOf(item.id())), mount.socket(), mount.offset(), differences);
        }
        assertTrue(differences.isEmpty(), String.join("\n", differences));
        assertTrue(wanted.size() >= 30, "compared " + wanted.size() + " held items");
    }

    /** The Java previews have no blocks; the game holds each by its grip, as a unit cube on the origin. */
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
        private final Map<String, String> files = new TreeMap<>();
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
                    files.put(item.path("objectId").asText(), sbo.getFileName().toString().replace(".sbo", ""));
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
            record(item, files.get(objectId), socket, offset);
        }

        /**
         * With {@code -Dstonebreak.held.record=<held_items/java.json of OpenMason's editor fixtures>}: puts what the Java
         * side says about the items that file names into it.
         */
        private void record(JsonNode item, String file, String socket, Matrix4fc offset) throws IOException {
            String into = System.getProperty("stonebreak.held.record");
            if (into == null) return;
            ObjectNode all = (ObjectNode) JSON.readTree(Path.of(into).toFile());
            String id = json.path("id").asText() + ":" + file;
            if (!all.has(id)) return;
            ObjectNode one = JSON.createObjectNode().put("label", item.path("objectName").asText()).put("socket", socket);
            ArrayNode matrix = one.putArray("offset");
            for (float f : offset.get(new float[16])) matrix.add(f);
            all.set(id, one);
            Files.writeString(Path.of(into), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(all) + "\n");
        }
    }

    @Test
    void theFxContainerIsTheJavaOne() throws IOException {
        JsonNode manifest = json("plugin.json");
        assertEquals(1, manifest.at("/contributes/fxContainers").size());
        JsonNode container = manifest.at("/contributes/fxContainers/0");
        FxExportTarget java = SbfxExport.target();
        assertEquals(java.id(), container.path("id").asText());
        assertEquals(java.displayName(), container.path("title").asText());
        assertEquals(java.fileType().displayName(), container.path("name").asText());
        assertEquals(java.fileType().extension(), container.path("extension").asText());
        assertEquals(java.gameTargetId(), container.path("target").asText());
        assertEquals(java.fileType().save().subdir(), container.path("folder").asText());
        assertEquals(SbfxExport.FOLDER, manifest.at("/contributes/gameTargets/0/folders").path(container.path("folder").asText()).asText());

        // It has the fields of a file the game's own writer makes, in their order, and says the same in each that is always the same.
        OmfxDocument fx = OmfxDocument.of(FxPresets.CAMPFIRE).withAuthor("somebody");
        JsonNode written = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(java.exporter().export(FxExportInput.prepare(fx))))) {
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

        // Pictures must lie in it.
        assertTrue(container.path("selfContained").asBoolean());
        ParticleEffect outside = ParticleEffect.builder("outside").texture("elsewhere").build();
        assertFalse(java.exporter().problems(FxExportInput.prepare(OmfxDocument.of(FxSystem.of(outside, 1)))).isEmpty());
    }

    /** What host.json and widgets.json say is held to the game by UiHostFilesTest, looks.lua by OpenMason (UiLooksRecordingTest). */
    @Test
    void theUiHostIsTheJavaOne() throws IOException {
        JsonNode manifest = json("plugin.json");
        assertEquals(1, manifest.at("/contributes/uiHosts").size());
        JsonNode host = manifest.at("/contributes/uiHosts/0");
        GameTarget java = StonebreakGameTarget.create();
        assertEquals(java.id(), host.path("target").asText());
        assertEquals(java.uiHost().fixtureName(), host.path("fixture").asText());
        assertEquals(GameUiResources.TYPEFACE_RESOURCE, "/" + host.path("font").asText());
        for (String file : List.of("host", "widgets", "looks")) {
            try (InputStream in = StonebreakPlugin.class.getResourceAsStream("/META-INF/openmason/" + host.path(file).asText())) {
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

    @Test
    void bothEditorsShareTheCheckoutSetting() throws IOException {
        JsonNode manifest = json("plugin.json");
        JsonNode page = manifest.at("/contributes/preferencePages/0");
        assertEquals(StonebreakResources.defaultSettingsFile().getFileName().toString(), page.path("file").asText());
        String key = manifest.at("/contributes/gameTargets/0/resources/setting/key").asText();
        assertEquals("resources", key);
        assertTrue(json(page.path("schema").asText()).path("properties").has(key));
    }

    @Test
    void theBiomeTemplateIsTheJavaOne() throws IOException {
        JsonNode template = json("plugin.json").at("/contributes/projectTemplates/0");
        ProjectTemplate java = StonebreakGameTarget.newBiomeTemplate();
        assertEquals(java.getId(), template.path("id").asText());
        assertEquals(java.getDescription(), template.path("description").asText());
        assertEquals(java.getOpenOnCreate(), template.path("open").asText());
        List<String> wanted = new ArrayList<>(), models = new ArrayList<>();
        for (ProjectTemplate.TemplateModel m : java.getModels()) {
            wanted.add(m.name() + " " + (m.targetModel() != null ? m.targetModel()
                : m.parts().getFirst().shape().name().toLowerCase(Locale.ROOT)));
        }
        template.path("models").forEach(m -> models.add(m.path("name").asText() + " "
            + (m.has("asset") ? m.path("asset") : m.path("shape")).asText()));
        assertEquals(wanted, models);
    }

    /** What is another thing in the C++ editor: objects are open in a window there, and a model opens beside the others without a question. */
    private static final Set<String> DESCRIBED_ANEW = Set.of("sbo_editor_open", "sbe_editor_open", "asset_open");

    /** The agents' tools: called, described and with the arguments as here. What they do is held to these by OpenMason (editor_agent_assets). */
    @Test
    void theAgentToolsAreTheJavaOnes() throws IOException {
        JsonNode groups = json("plugin.json").at("/contributes/agentTools");
        List<McpToolContribution> java = StonebreakMcpTools.all();
        assertEquals(java.size(), groups.size());
        ObjectMapper mapper = new ObjectMapper();
        mapper.setDefaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL));
        for (int i = 0; i < java.size(); i++) {
            assertEquals(java.get(i).id(), groups.get(i).path("id").asText());
            McpToolRegistry registry = new McpToolRegistry();
            java.get(i).contributor().contribute(McpToolRegistryFactory.context(null, mapper, ToolCapabilities.none(), registry, McpSurface.builtin()));
            Map<String, JsonNode> tools = new TreeMap<>();
            json(groups.get(i).path("file").asText()).path("tools").forEach(t -> tools.put(t.path("name").asText(), t));
            Map<String, McpTool> wanted = new TreeMap<>();
            registry.all().forEach(t -> wanted.put(t.name(), t));
            assertEquals(wanted.keySet(), tools.keySet());
            for (McpTool tool : wanted.values()) {
                JsonNode described = tools.get(tool.name());
                assertEquals(!DESCRIBED_ANEW.contains(tool.name()), tool.description().equals(described.path("description").asText()), tool.name());
                assertEquals(JSON.readTree(mapper.writeValueAsString(tool.inputSchema())), described.path("inputSchema"), tool.name());
                assertTrue(described.has("does"), tool.name());
            }
        }
    }

    /** What agents read, and where they may write. */
    @Test
    void theGuideTheConventionsAndTheSaveRulesAreTheJavaOnes() throws IOException {
        JsonNode contributes = json("plugin.json").path("contributes");
        assertEquals(StonebreakMcpTools.assetsTopic().id(), contributes.at("/guides/0/id").asText());
        assertEquals(StonebreakMcpTools.assetsTopic().markdown().get(), resource(contributes.at("/guides/0/file").asText()));
        assertEquals(StonebreakPlugin.conventionsPack().id(), contributes.at("/knowledge/0/id").asText());
        assertEquals(StonebreakPlugin.conventionsPack().markdown().get(), resource(contributes.at("/knowledge/0/file").asText()));

        List<FileType> types = List.of(StonebreakFileTypes.SBO, StonebreakFileTypes.SBE, StonebreakFileTypes.SBT);
        assertEquals(types.size(), contributes.path("fileTypes").size());
        for (int i = 0; i < types.size(); i++) {
            JsonNode described = contributes.path("fileTypes").get(i);
            assertEquals(types.get(i).id(), described.path("id").asText());
            FileType.SaveRule save = types.get(i).save();
            assertEquals(save != null, described.has("save"), types.get(i).id());
            if (save == null) continue;
            assertEquals(save, new FileType.SaveRule(described.at("/save/root").asText(), described.at("/save/folder").asText(), described.at("/save/name").asText()));
        }
    }

    /** A file the manifest names that is not beside it, but in the plugin. */
    private static String resource(String name) throws IOException {
        try (InputStream in = StonebreakPlugin.class.getResourceAsStream("/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
