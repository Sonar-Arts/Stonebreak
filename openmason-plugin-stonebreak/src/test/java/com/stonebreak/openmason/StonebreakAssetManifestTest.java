package com.stonebreak.openmason;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonebreak.format.Descriptions;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbt.SBTFormat;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.gameplay.SboGameplayCodec;
import org.junit.jupiter.api.Test;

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
 * What {@code META-INF/openmason/plugin.json} says about SBO, SBE and SBT files (OpenMason #211) against the game: the
 * descriptions it reads these files by, its constants, and the files it ships.
 */
class StonebreakAssetManifestTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String GAMEPLAY = SBOFormat.GAME_DATA;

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

    /** The game reads its files by the same descriptions; what it leaves out is the editor's: windows, menus and folders. */
    @Test
    void theContainersAreTheGames() throws IOException {
        Set<String> editors = Set.of("fileType", "noun", "needModel", "textureType", "folderBy", "openIn", "fileName", "example", "idList", "tabs",
                "menu", "textureMenu");
        Map<String, Class<?>> games = Map.of("sbo", SBOFormat.class, "sbe", SBEFormat.class, "sbt", SBTFormat.class);
        assertEquals(games.size(), contributes("assetContainers").size());
        for (var game : games.entrySet()) {
            var described = (ObjectNode) container(game.getKey());
            described.remove(editors);
            JsonNode read = JSON.readTree(Descriptions.text(game.getValue(), game.getKey() + ".json"));
            // As text: the order of the fields counts.
            for (var field : described.properties()) assertEquals(field.getValue().toString(), read.path(field.getKey()).toString(), game.getKey() + " " + field.getKey());
            assertEquals(names(described), names(read));
        }
        JsonNode keep = container("sbo").at("/fields/rendering/keep");
        assertEquals(SBOFormat.Rendering.DEFAULT, new SBOFormat.Rendering(keep.path("renderLayer").asText(), keep.path("transparent").asBoolean()));
        assertEquals("other", container("sbe").at("/fields/entityType/keep").asText());
    }

    private static Set<String> names(JsonNode fields) {
        Set<String> out = new TreeSet<>();
        fields.fieldNames().forEachRemaining(out::add);
        return out;
    }

    /** What an SBE can say it is, and how the editor calls it. The game reads it for nothing. */
    private static final java.util.SequencedMap<String, String> ENTITY_TYPES = new java.util.LinkedHashMap<>();
    static {
        ENTITY_TYPES.put("mob", "Mob");
        ENTITY_TYPES.put("npc", "NPC");
        ENTITY_TYPES.put("projectile", "Projectile");
        ENTITY_TYPES.put("vehicle", "Vehicle");
        ENTITY_TYPES.put("other", "Other");
    }

    @Test
    void theTypesAreTheGames() throws IOException {
        assertTrue(names(container("sbo").path("types")).contains(SBOFormat.ITEM));
        for (JsonNode s : contributes("assetSections")) {
            if (!s.path("id").asText().equals("stonebreak.sbe.entity-type")) continue;
            assertEquals(List.copyOf(ENTITY_TYPES.keySet()), strings(s.at("/schema/enum")));
        }
        Matcher m = Pattern.compile("local ENTITIES = (.*)").matcher(text("forms/properties.lua"));
        assertTrue(m.find());
        assertEquals(ENTITY_TYPES.entrySet().stream().map(k -> "{ \"" + k.getKey() + "\", \"" + k.getValue() + "\" }").toList().toString()
                .replace("[", "{ ").replace("]", " }"), m.group(1));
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
        assertEquals(new TreeSet<>(strings(sbo.at("/gather/fields"))), names(JSON.readTree(EVERYTHING)));
        SboGameplay read = SboGameplayCodec.decode(JSON.readTree(EVERYTHING));
        for (var section : SboGameplay.class.getRecordComponents()) {
            try {
                assertNotNull(section.getAccessor().invoke(read), section.getName());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
    }

    /** One of each section, with every field the codec reads. */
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

    /** Whatever the codec reads has a section that shows it; the form of the properties has those that are not among them, too. */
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
        assertEquals(new TreeSet<>(strings(container("sbo").at("/gather/fields"))), shown);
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
    void theSchemasDescribeWhatTheCodecReads() throws IOException {
        var manifest = JSON.createObjectNode();
        manifest.putObject("extensions").set("stonebreak:gameplay", JSON.readTree(EVERYTHING));
        assertEquals(List.of(), problems(Map.of("everything.sbo", manifest)));
        assertFalse(problems(Map.of("wrong.sbo", JSON.readTree("{\"tool\": {\"toolClass\": 3, \"speed\": 1}}"))).isEmpty());
    }
}
