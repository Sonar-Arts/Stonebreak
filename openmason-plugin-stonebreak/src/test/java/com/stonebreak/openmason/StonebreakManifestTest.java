package com.stonebreak.openmason;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.api.fx.FxExportInput;
import com.openmason.api.fx.FxExportTarget;
import com.openmason.api.target.GameTarget;
import com.openmason.api.viewport.HeldItemProvider;
import com.openmason.engine.rendering.particles.FxPresets;
import com.openmason.engine.rendering.particles.FxSystem;
import com.openmason.engine.rendering.particles.ParticleEffect;
import com.openmason.engine.rendering.particles.omfx.OmfxCodec;
import com.openmason.engine.rendering.particles.omfx.OmfxDocument;
import com.openmason.main.systems.menus.mainHub.model.ProjectTemplate;
import com.stonebreak.format.sbt.SBTCodec;
import com.stonebreak.format.sbt.SBTFormat;
import com.stonebreak.fx.sbfx.SbfxDocument;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.held.HeldKind;
import com.stonebreak.openmason.fx.SbfxExport;
import com.stonebreak.openmason.item.StonebreakHeldItems;
import com.stonebreak.ui.runtime.GameUiResources;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
        JsonNode manifest = json("plugin.json");
        JsonNode source = manifest.at("/contributes/heldItems/0");
        assertEquals(StonebreakHeldItems.ID, source.path("id").asText());
        JsonNode folders = manifest.at("/contributes/gameTargets/0/folders");
        String folderKey = source.path("folder").asText();
        assertTrue(folders.has(folderKey), "game target folder " + folderKey);
        String folder = folders.path(folderKey).asText();

        Map<String, JsonNode> manifests = new TreeMap<>();
        Path resources = StonebreakTestTree.resources();
        try (Stream<Path> files = Files.list(resources.resolve(folder))) {
            for (Path sbo : files.filter(f -> f.toString().endsWith(".sbo")).toList()) {
                JsonNode itemManifest = sboManifest(sbo);
                manifests.put(itemManifest.path("objectId").asText(), itemManifest);
            }
        }
        JsonNode defaults = JSON.readTree(Files.readString(resources.resolve(source.at("/defaults/file").asText())));
        Matrix4f frame = trs(source.path("frame"));

        StonebreakHeldItems provider = new StonebreakHeldItems();
        List<String> differences = new ArrayList<>();
        int compared = 0;
        for (HeldItemProvider.Item item : provider.items()) {
            ItemType type = ItemType.valueOf(item.id());
            if (HeldKind.of(type) == HeldKind.MODEL) continue;
            String objectId = ItemType.objectIdFor(type);
            JsonNode itemManifest = manifests.get(objectId);
            if (itemManifest == null) {
                differences.add(item.id() + ": no SBO manifest for " + objectId);
                continue;
            }

            JsonNode grip = firstPresent(itemManifest, source.path("grip"));
            if (grip == null) {
                for (JsonNode candidate : source.at("/defaults/grips")) {
                    if (!candidate.has("when") || whenMatches(itemManifest, candidate.path("when"))) {
                        grip = defaults.at(candidate.path("grip").asText());
                        break;
                    }
                }
            }
            if (grip == null || grip.isMissingNode()) {
                differences.add(item.id() + ": no grip");
                continue;
            }

            HeldItemProvider.Mount mount = provider.mount(item.id());
            if (mount == null) {
                differences.add(item.id() + ": no Java mount");
                continue;
            }
            compared++;
            String socket = grip.path("socket").asText();
            if (!socket.equals(mount.socket())) {
                differences.add(item.id() + ": socket " + mount.socket() + " != " + socket);
            }
            Matrix4f expected = trs(grip).mul(frame);
            if (!expected.equals(mount.offset(), 1e-4f)) {
                differences.add(item.id() + ": offset " + mount.offset() + " != " + expected);
            }
        }
        assertTrue(differences.isEmpty(), String.join("\n", differences));
        assertTrue(compared >= 30, "compared " + compared + " held items");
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
}
