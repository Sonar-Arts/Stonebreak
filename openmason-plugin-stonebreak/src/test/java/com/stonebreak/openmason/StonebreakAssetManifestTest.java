package com.stonebreak.openmason;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.format.sbe.SBEParser;
import com.stonebreak.format.sbe.SBESerializer;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.format.sbo.SBOSerializer;
import com.stonebreak.format.sbt.SBTCodec;
import com.stonebreak.format.sbt.SBTFormat;
import com.stonebreak.format.sbt.SBTSerializer;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.gameplay.SboGameplayCodec;
import com.stonebreak.mobs.sbe.SbeEntityKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What {@code META-INF/openmason/plugin.json} says about SBO, SBE and SBT files (OpenMason #211) against the game: the serializers and
 * codecs that read and write these files, its constants, and the files it ships.
 */
class StonebreakAssetManifestTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String GAMEPLAY = "/extensions/" + SboGameplayCodec.KEY;

    @TempDir
    Path tmp;

    private static String text(String name) throws IOException {
        try (InputStream in = StonebreakAssetManifestTest.class.getResourceAsStream("/META-INF/openmason/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static JsonNode contributes(String kind) throws IOException {
        return JSON.readTree(text("plugin.json")).path("contributes").path(kind);
    }

    private static JsonNode container(String fileType) throws IOException {
        for (JsonNode c : contributes("assetContainers")) {
            if (c.path("fileType").asText().equals(fileType)) return c;
        }
        throw new AssertionError("no container " + fileType);
    }

    private static JsonNode manifest(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return JSON.readTree(zip.getInputStream(zip.getEntry("manifest.json")));
        }
    }

    private static Path shipped(String file) {
        return StonebreakTestTree.resources().resolve(file);
    }

    private static List<String> strings(JsonNode list) {
        List<String> out = new ArrayList<>();
        list.forEach(v -> out.add(v.asText()));
        return out;
    }

    // ── containers ───────────────────────────────────────────────────────────

    /**
     * {@code written} has the described fields in their order: all but those that may be left out, nothing else, and in each that always says
     * the same just that. {@code seen}: the names of the fields that were there.
     */
    private static void assertFields(JsonNode fields, JsonNode written, Set<String> seen, String what) {
        List<String> wanted = new ArrayList<>();
        for (var f : fields.properties()) {
            boolean optional = f.getValue().asText().startsWith("$") && f.getValue().asText().endsWith("?");
            if (!optional || written.has(f.getKey())) wanted.add(f.getKey());
        }
        List<String> names = new ArrayList<>();
        written.fieldNames().forEachRemaining(names::add);
        names.remove("extensions");
        assertEquals(wanted, names, what);
        for (var f : fields.properties()) {
            JsonNode said = f.getValue();
            if (said.isTextual() && !said.asText().startsWith("$")) assertEquals(said, written.get(f.getKey()), what + " " + f.getKey());
            if (written.hasNonNull(f.getKey())) seen.add(f.getKey());
        }
    }

    private static Set<String> names(JsonNode fields) {
        Set<String> out = new TreeSet<>();
        fields.fieldNames().forEachRemaining(out::add);
        return out;
    }

    @Test
    void anSboHasTheFieldsTheSerializerWrites() throws IOException {
        JsonNode sbo = container("sbo");
        Set<String> seen = new TreeSet<>(), seenOfState = new TreeSet<>();
        // A sprite with states, a door whose states have clips, sand with sounds and FX.
        for (String file : List.of("sbo/items/SB_Wooden_Bucket.sbo", "sbo/blocks/SB_Oak_Door.sbo", "sbo/blocks/SB_Sand.sbo")) {
            SBOParser.RawParse raw = new SBOParser().parseRaw(shipped(file));
            Path out = tmp.resolve("x.sbo");
            // With the game data where the tools put it: some files still have it in fields of their own.
            assertTrue(new SBOSerializer().exportFromDocument(SboGameplay.of(raw.manifest()).applyTo(raw.manifest()), raw.defaultBytes(),
                    raw.stateBytes(), raw.stateClipBytes(), raw.soundBytes(), raw.meshBytes(), raw.stateMeshBytes(), out.toString()), file);
            JsonNode written = manifest(out);
            assertFields(sbo.path("fields"), written, seen, file);
            for (JsonNode state : written.path("states")) {
                assertFields(sbo.at("/states/fields"), state, seenOfState, file + " state");
                String folder = sbo.at("/states/folder").asText() + state.path("name").asText() + "/";
                assertEquals(folder + sbo.at(state.path("model").asBoolean() ? "/states/model" : "/states/texture").asText(), state.path("file").asText());
                if (state.hasNonNull("animation")) assertEquals(folder + sbo.at("/states/clip").asText(), state.at("/animation/file").asText());
            }
            if (written.hasNonNull("omoFile")) assertEquals(sbo.path("model"), written.path("omoFile"));
            if (written.hasNonNull("textureFile")) assertEquals(sbo.path("texture"), written.path("textureFile"));
            if (written.hasNonNull("meshFile")) assertEquals(sbo.path("mesh"), written.path("meshFile"));
        }
        assertEquals(names(sbo.path("fields")), seen, "every field was in one of the files");
        assertEquals(names(sbo.at("/states/fields")), seenOfState);
        assertEquals(SBOFormat.FORMAT_VERSION, sbo.at("/fields/version").asText());
        assertEquals(JSON.readTree("{\"renderLayer\":\"" + SBOFormat.Rendering.DEFAULT.renderLayer() + "\",\"transparent\":"
                + SBOFormat.Rendering.DEFAULT.transparent() + "}"), sbo.at("/fields/rendering/keep"));
    }

    @Test
    void anSbeHasTheFieldsTheSerializerWrites() throws IOException {
        JsonNode sbe = container("sbe");
        Set<String> seen = new TreeSet<>(), ofState = new TreeSet<>(), ofVariant = new TreeSet<>();
        for (String file : List.of("sbe/Mobs/SB_Dire_Vulture_Chick.sbe", "sbe/Mobs/SB_Goblin.sbe", "sbe/Mobs/SB_Sheep.sbe")) {
            SBEParser.RawParse raw = new SBEParser().parseRaw(shipped(file));
            Path out = tmp.resolve("x.sbe");
            assertTrue(new SBESerializer().exportFromDocument(raw.manifest(), raw.omoBytes(), raw.stateAssetBytes(), out.toString()), file);
            JsonNode written = manifest(out);
            assertFields(sbe.path("fields"), written, seen, file);
            for (JsonNode state : written.path("states")) assertFields(sbe.at("/states/fields"), state, ofState, file + " state");
            for (JsonNode variant : written.path("variants")) assertFields(sbe.at("/variants/fields"), variant, ofVariant, file + " variant");
            if (written.hasNonNull("character")) assertEquals(sbe.path("character").asText(), written.at("/character/file").asText());
        }
        seen.add("fx"); // only the player, which is large, has some: SBESerializer writes it where the SBO's does
        assertEquals(names(sbe.path("fields")), seen, "every field was in one of the files");
        assertEquals(names(sbe.at("/states/fields")), ofState);
        assertEquals(names(sbe.at("/variants/fields")), ofVariant);
        assertEquals(SBEFormat.FORMAT_VERSION, sbe.at("/fields/version").asText());
        assertEquals(SbeEntityKind.OTHER.id(), sbe.at("/fields/entityType/keep").asText());
    }

    @Test
    void anSbtHasTheFieldsTheSerializerWrites() throws IOException {
        JsonNode sbt = container("sbt");
        Path omt = tmp.resolve("x.omt"), out = tmp.resolve("x.sbt");
        Files.write(omt, new SBTCodec().unwrapOmt(Files.readAllBytes(shipped("ui/recipeScreen/Elm_UI.sbt"))));
        SBTFormat.ExportParameters params = new SBTFormat.ExportParameters();
        params.setTextureId("a:b");
        params.setTextureName("B");
        params.setTexturePack("default");
        params.setAuthor("somebody");
        params.setDescription("what it is");
        params.setTextureType(SBTFormat.TextureType.BLOCK);
        assertTrue(new SBTSerializer().export(params, omt, out.toString()));
        Set<String> seen = new TreeSet<>();
        assertFields(sbt.path("fields"), manifest(out), seen, "sbt");
        assertEquals(names(sbt.path("fields")), seen);
        assertEquals(sbt.path("texture").asText(), manifest(out).path("omtFile").asText());
        assertEquals(SBTFormat.FORMAT_VERSION, sbt.at("/fields/version").asText());
    }

    @Test
    void theTypesAreTheGames() throws IOException {
        JsonNode sbo = container("sbo");
        assertEquals(Arrays.stream(SBOFormat.ObjectType.values()).map(SBOFormat.ObjectType::getId).toList(), List.copyOf(names(sbo.path("types"), true)));
        assertEquals(List.of(SBOFormat.ObjectType.BLOCK.getId(), SBOFormat.ObjectType.ENTITY.getId()), strings(sbo.path("needModel")));
        // Sprite items are SBOs by now: there is no .sbt of that type any more.
        assertEquals(Arrays.stream(SBTFormat.TextureType.values()).filter(t -> t != SBTFormat.TextureType.ITEM).map(SBTFormat.TextureType::getId).toList(),
                List.copyOf(names(container("sbt").path("types"), true)));

        for (JsonNode s : contributes("assetSections")) {
            if (!s.path("id").asText().equals("stonebreak.sbe.entity-type")) continue;
            assertEquals(Arrays.stream(SbeEntityKind.values()).map(SbeEntityKind::id).toList(), strings(s.at("/schema/enum")));
        }
        Matcher m = Pattern.compile("local ENTITIES = (.*)").matcher(text("forms/properties.lua"));
        assertTrue(m.find());
        assertEquals(Arrays.stream(SbeEntityKind.values()).map(k -> "{ \"" + k.id() + "\", \"" + k.label() + "\" }").toList().toString()
                .replace("[", "{ ").replace("]", " }"), m.group(1));
    }

    private static List<String> names(JsonNode fields, boolean inOrder) {
        List<String> out = new ArrayList<>();
        fields.fieldNames().forEachRemaining(out::add);
        return out;
    }

    /** Where the dialogs begin, and what is gathered in the extension. */
    @Test
    void theFoldersAndTheGatheredFieldsAreTheGames() throws IOException {
        JsonNode sbo = container("sbo"), sbe = container("sbe");
        for (JsonNode type : contributes("fileTypes")) {  // a window and an agent begin at the same place
            if (type.path("id").asText().equals("sbo")) {
                assertEquals(type.at("/save/folder").asText(), "sbo." + sbo.path("openIn").asText());
                assertEquals(type.at("/save/name").asText(), sbo.path("fileName").asText());
            }
            if (type.path("id").asText().equals("sbe")) assertEquals(type.at("/save/name").asText(), sbe.path("fileName").asText());
        }
        assertEquals(GAMEPLAY, sbo.at("/gather/into").asText());
        List<String> gathered = strings(sbo.at("/gather/fields"));
        assertEquals(new TreeSet<>(SboGameplayCodec.LEGACY_FIELDS), new TreeSet<>(gathered));
        assertEquals(names(SboGameplayCodec.INSTANCE.encode(SboGameplayCodec.INSTANCE.decode(JSON.readTree(EVERYTHING))), true), gathered, "in the order they are written");
    }

    /** One of each section, with every field the codec writes. */
    private static final String EVERYTHING = """
            {"gameProperties": {"numericId": 1, "category": "BLOCKS", "material": "stone", "requiredTier": 1, "facing": true},
             "recipes": {"assembly": [{"ingredients": [{"item": "a"}], "alwaysSucceeds": true}]},
             "smeltingRecipes": {"recipes": [{"input": "a"}]}, "fuel": {"burnTicks": 1},
             "drops": {"default": [{"objectId": "a"}], "byTool": [{"tool": "t", "drops": [{"objectId": "a"}]}]},
             "tool": {"toolClass": "axe", "materials": ["wood"], "durability": 1, "attackDamage": 1},
             "weapon": {"group": "a", "damageType": "b", "dice": "1d4", "swingSeconds": 1}, "dictionaries": ["a"],
             "fuelTable": {"entries": [{"ingredient": "a", "burnTicks": 1}]}, "connectTags": ["a"],
             "multipart": [{"state": "a", "when": {"up": "same", "down": "same", "north": "same", "south": "same", "east": "same", "west": "same",
                            "northeast": "same", "northwest": "same", "southeast": "same", "southwest": "same"}, "boxes": [[0, 0, 0, 1, 1, 1]]}],
             "held": {"socket": "a", "points": {"tip": {}}}}""";

    // ── sections ─────────────────────────────────────────────────────────────

    /** Whatever the codec writes has a section that shows it; the form of the properties has those that are not among them, too. */
    @Test
    void everyFieldOfTheGameDataHasASection() throws IOException {
        Set<String> shown = new TreeSet<>(Set.of("fuel", "dictionaries", "connectTags"));
        String properties = text("forms/properties.lua");
        for (String field : shown) assertTrue(properties.contains(field), field);
        for (JsonNode s : contributes("assetSections")) {
            for (JsonNode pointer : s.path("pointer")) {
                String p = pointer.asText();
                if (p.startsWith(GAMEPLAY + "/")) shown.add(p.substring(GAMEPLAY.length() + 1));
            }
        }
        assertEquals(new TreeSet<>(SboGameplayCodec.LEGACY_FIELDS), shown);
    }

    @Test
    void everySectionHasItsFormAndItsSchema() throws IOException {
        Set<String> forms = new TreeSet<>();
        for (JsonNode f : contributes("assetForms")) {
            for (String file : strings(f.path("files"))) {
                Matcher m = Pattern.compile("mason\\.form\\(\"(\\w+)\"").matcher(text(file));
                while (m.find()) assertTrue(forms.add(m.group(1)), m.group(1));
            }
        }
        Set<String> used = new TreeSet<>();
        for (JsonNode s : contributes("assetSections")) {
            used.add(s.path("form").asText());
            assertTrue(schema(s).isObject(), s.path("id").asText());
        }
        assertEquals(forms, used);
    }

    // ── numbers and dictionaries ─────────────────────────────────────────────

    @Test
    void theNumericIdsAreTheGames() throws IOException {
        JsonNode folders = contributes("gameTargets").get(0).path("folders");
        // Blocks without an SBO (air, water) are in the code alone; without them the editor would give away their numbers.
        BlockRegistry registry = BlockRegistry.getInstance();
        registry.ensureLoaded();
        List<String> builtIn = Arrays.stream(BlockType.values()).filter(b -> registry.getById(b.getId()).isEmpty())
                .sorted(Comparator.comparingInt(BlockType::getId))
                .map(b -> b.getId() + " builtin:" + b.name().toLowerCase(Locale.ROOT) + " " + b.getName() + " (engine sentinel)").toList();
        assertTrue(builtIn.size() >= 2, builtIn.toString());
        for (JsonNode n : contributes("numericIds")) {
            boolean blocks = n.path("type").asText().equals("block");
            assertTrue(blocks || n.path("type").asText().equals("item"));
            assertEquals(blocks ? 1 : 1000, n.path("first").asInt());  // ItemRegistry: items begin at 1000
            assertEquals(blocks ? "sbo/blocks" : "sbo/items", folders.path(n.path("folder").asText()).asText());
            assertEquals(!blocks, n.path("texturesOnly").asBoolean());
            List<String> reserved = new ArrayList<>();
            n.path("reserved").forEach(r -> reserved.add(r.path("number").asInt() + " " + r.path("object").asText() + " " + r.path("name").asText()));
            assertEquals(blocks ? builtIn : List.of(), reserved);
        }
        assertEquals(2, contributes("numericIds").size());
        assertEquals(SboGameplay.DICTIONARY_PREFIX, contributes("objectGroups").get(0).path("prefix").asText());
    }

    // ── schemas ──────────────────────────────────────────────────────────────

    private static JsonNode schema(JsonNode section) throws IOException {
        JsonNode s = section.path("schema");
        return s.isTextual() ? JSON.readTree(text(s.asText())) : s;
    }

    /** The part of JSON Schema the contract knows (docs/plugins.md, "Schemas"): what is wrong with {@code value}. */
    private static void check(JsonNode schema, JsonNode value, String where, List<String> wrong) {
        List<String> types = schema.path("type").isArray() ? strings(schema.path("type")) : schema.has("type") ? List.of(schema.path("type").asText()) : List.of();
        boolean fits = types.isEmpty() || types.stream().anyMatch(t -> switch (t) {
            case "null" -> value.isNull();
            case "boolean" -> value.isBoolean();
            case "integer" -> value.isNumber() && value.asDouble() == Math.rint(value.asDouble());
            case "number" -> value.isNumber();
            case "string" -> value.isTextual();
            case "array" -> value.isArray();
            case "object" -> value.isObject();
            default -> false;
        });
        if (!fits) wrong.add(where + " is " + value.getNodeType() + ", not " + types);
        if (schema.has("enum") && !strings(schema.path("enum")).contains(value.asText())) wrong.add(where + " is " + value);
        if (value.isNumber() && (value.asDouble() < schema.path("minimum").asDouble(Double.NEGATIVE_INFINITY)
                || value.asDouble() > schema.path("maximum").asDouble(Double.POSITIVE_INFINITY))) wrong.add(where + " is " + value);
        for (JsonNode name : schema.path("required")) {
            if (value.isObject() && !value.has(name.asText())) wrong.add(where + " has no " + name.asText());
        }
        if (value.isObject() && schema.has("properties")) {
            for (var f : value.properties()) {
                JsonNode property = schema.path("properties").get(f.getKey());
                if (property == null) wrong.add(where + "/" + f.getKey() + " is not described");
                else check(property, f.getValue(), where + "/" + f.getKey(), wrong);
            }
        }
        if (value.isArray() && schema.has("items")) value.forEach(v -> check(schema.path("items"), v, where + "/*", wrong));
    }

    /** Every section of every manifest: fields a schema does not describe are wrong here, though the editor lets them pass. */
    private static List<String> problems(Map<String, JsonNode> manifests) throws IOException {
        List<String> wrong = new ArrayList<>();
        for (JsonNode section : contributes("assetSections")) {
            JsonNode schema = schema(section);
            List<String> pointers = section.path("pointer").isArray() ? strings(section.path("pointer")) : List.of(section.path("pointer").asText());
            for (var m : manifests.entrySet()) {
                if (!m.getKey().endsWith("." + section.path("fileType").asText())) continue;
                for (String pointer : pointers) {
                    JsonNode value = m.getValue().at(pointer);
                    if (!value.isMissingNode() && !value.isNull()) check(schema, value, m.getKey() + pointer, wrong);
                }
            }
        }
        return wrong;
    }

    @Test
    void theSchemasAcceptWhatTheGameShips() throws IOException {
        Map<String, JsonNode> manifests = new TreeMap<>();
        for (String folder : List.of("sbo", "sbe")) {
            try (Stream<Path> files = Files.walk(shipped(folder))) {
                for (Path file : files.filter(f -> f.toString().endsWith("." + folder)).toList()) manifests.put(file.getFileName().toString(), manifest(file));
            }
        }
        assertTrue(manifests.size() > 150, manifests.size() + " files");
        assertEquals(List.of(), problems(manifests));
    }

    @Test
    void theSchemasDescribeWhatTheCodecWrites() throws IOException {
        JsonNode written = SboGameplayCodec.INSTANCE.encode(SboGameplayCodec.INSTANCE.decode(JSON.readTree(EVERYTHING)));
        var manifest = JSON.createObjectNode();
        manifest.putObject("extensions").set(SboGameplayCodec.KEY, JSON.readTree(JSON.writeValueAsString(written)));
        assertEquals(List.of(), problems(Map.of("everything.sbo", manifest)));
        assertFalse(problems(Map.of("wrong.sbo", JSON.readTree("{\"tool\": {\"toolClass\": 3, \"speed\": 1}}"))).isEmpty());
    }
}
