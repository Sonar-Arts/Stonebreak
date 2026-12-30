package com.stonebreak.openmason.assets.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.engine.format.fx.FxData;
import com.openmason.engine.format.fx.FxDef;
import com.openmason.engine.format.fx.FxParamValue;
import com.openmason.engine.format.sound.SoundData;
import com.openmason.engine.format.sound.SoundDef;
import com.openmason.main.systems.particles.FxCatalog;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.format.sbe.SBEParser;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.format.sbo.SBOSerializer;
import com.stonebreak.gameplay.MultipartData;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.gameplay.SboGameplayCodec;
import com.stonebreak.openmason.StonebreakSession;
import com.stonebreak.openmason.StonebreakTestTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The drafts behind {@code sbo_editor_*} / {@code sbe_editor_*}: nothing is lost in a save, and what must not be saved is refused. */
@Tag("integration")
class AssetDraftTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final FxData FX = new FxData(List.of(
            new FxDef("break", "debris", 0f, 0.5f, 0f, Map.of("count", FxParamValue.scalar(8f)), true),
            FxDef.of("ambient", "mygame:campfire")));

    @TempDir
    Path tmp;

    @BeforeEach
    void stonebreakTarget() {
        StonebreakSession.install();
    }

    @AfterEach
    void noTarget() {
        StonebreakSession.clear();
    }

    private static Path shipped(String file) {
        Path tree = StonebreakTestTree.resources();
        assertNotNull(tree, "the game checkout's resource tree");
        return tree.resolve(file);
    }

    private static List<Path> shipped(String folder, String extension) throws IOException {
        try (Stream<Path> files = Files.walk(shipped(folder))) {
            return files.filter(p -> p.toString().endsWith(extension)).sorted().toList();
        }
    }

    private static SboDraft sbo(Path file) {
        SboDraft draft = new SboDraft(FxCatalog::presets);
        assertTrue(draft.open(file.toString()), file.toString());
        return draft;
    }

    private static SbeDraft sbe(Path file) {
        SbeDraft draft = new SbeDraft(FxCatalog::presets);
        assertTrue(draft.open(file.toString()), file.toString());
        return draft;
    }

    private Path written(AssetDraft draft, String name) {
        Path out = tmp.resolve(name);
        assertTrue(draft.write(out.toString()), name);
        return out;
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    // ── what a save keeps ────────────────────────────────────────────────────

    /** All but what a save writes anew: format version, checksum, and where the game data lies. */
    private static List<Object> kept(SBOFormat.Document d) {
        return Arrays.asList(d.objectId(), d.objectName(), d.objectType(), d.objectPack(), d.author(), d.description(),
                d.createdAt(), d.omoFilename(), d.textureFilename(), d.rendering(), d.states(), d.defaultStateName(),
                d.sounds(), d.fx(), d.mesh(), SboGameplay.of(d));
    }

    private static List<Object> kept(SBEFormat.Document d) {
        return Arrays.asList(d.objectId(), d.objectName(), d.entityType(), d.objectPack(), d.author(), d.description(),
                d.createdAt(), d.omoFilename(), d.states(), d.variants(), d.sounds(), d.fx(), d.extensions(), d.character());
    }

    private void keepsAnSbo(Path file) throws IOException {
        SBOFormat.Document original = new SBOParser().parseRaw(file).manifest();
        SboDraft draft = sbo(file);
        assertNull(draft.validate(), file.toString());
        Path out = written(draft, file.getFileName().toString());
        SBOFormat.Document saved = new SBOParser().parseRaw(out).manifest();
        assertEquals(kept(original), kept(saved), file.toString());
        // The game data is in the extension (#383), and there is none where there was none.
        assertTrue(Collections.disjoint(saved.extensions().legacyFieldNames(), SboGameplayCodec.LEGACY_FIELDS), file.toString());
        assertEquals(!SboGameplay.of(original).isEmpty(), saved.extensions().has(SboGameplayCodec.KEY), file.toString());
        if (!original.hasFx()) assertFalse(manifest(out).contains("\"fx\""), "no fx key appears in " + file);
        Files.delete(out);
    }

    private void keepsAnSbe(Path file) throws IOException {
        SBEFormat.Document original = new SBEParser().parseRaw(file).manifest();
        SbeDraft draft = sbe(file);
        assertNull(draft.validate(), file.toString());
        Path out = written(draft, file.getFileName().toString());
        assertEquals(kept(original), kept(new SBEParser().parseRaw(out).manifest()), file.toString());
        if (!original.hasFx()) assertFalse(manifest(out).contains("\"fx\""), "no fx key appears in " + file);
        Files.delete(out);
    }

    private static String manifest(Path archive) throws IOException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            return new String(zip.getInputStream(zip.getEntry("manifest.json")).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void aShippedFileLosesNothingInASave() throws IOException {
        for (String file : List.of("blocks/SB_Furnace", "blocks/SB_Oak_Door", "blocks/SB_Sand", "blocks/SB_Campfire",
                "items/SB_Wooden_Bucket", "items/SB_Torch", "items/SB_Stone_Pickaxe")) {
            keepsAnSbo(shipped("sbo/" + file + ".sbo"));
        }
        for (String file : List.of("Mobs/SB_Goblin", "Mobs/SB_Cow", "Vehicles/SB_Dinghy")) {
            keepsAnSbe(shipped("sbe/" + file + ".sbe"));
        }
    }

    @Test
    @Tag("data")
    void noShippedFileLosesAnythingInASave() throws IOException {
        for (Path file : shipped("sbo", ".sbo")) keepsAnSbo(file);
        for (Path file : shipped("sbe", ".sbe")) keepsAnSbe(file);
    }

    /** FX bindings (#103) survive save and reopen, and nothing else changes. */
    @Test
    void fxBindingsSurvive() throws IOException {
        Path sand = shipped("sbo/blocks/SB_Clay.sbo");
        SBOFormat.Document original = new SBOParser().parseRaw(sand).manifest();
        SboDraft draft = sbo(sand);
        draft.replace(draft.document().withFx(FX));
        assertNull(draft.validate());
        assertTrue(draft.dirty());
        Path out = written(draft, "fx.sbo");
        assertFalse(draft.dirty());
        assertEquals(out, draft.path());
        assertEquals(kept(original.withFx(FX)), kept(new SBOParser().parseRaw(out).manifest()));
        assertEquals(FX, sbo(out).document().fx());
    }

    /** Samples are found under the names the draft gave them, whatever they were called in the file. */
    @Test
    void embeddedSamplesFollowTheirEvents() throws IOException {
        SBOParser.RawParse raw = new SBOParser().parseRaw(shipped("sbo/blocks/SB_Clay.sbo"));
        byte[] first = {1, 2, 3}, second = {4, 5};
        SboDraft draft = sbo(withSounds(raw, List.of(sample("step", "sounds/a.ogg"), sample("step", "sounds/b.wav")),
                Map.of("sounds/a.ogg", first, "sounds/b.wav", second)));
        assertEquals(List.of("sounds/step_0.ogg", "sounds/step_1.wav"), soundFiles(draft.document().sounds()));
        draft.apply(json("""
                {"sounds": [{"event": "step", "filename": "sounds/step_1.wav"}, {"event": "hit", "filename": "sounds/step_0.ogg"}]}"""));
        assertEquals(List.of("sounds/step_0.wav", "sounds/hit_0.ogg"), soundFiles(draft.document().sounds()));
        draft.apply(json("{\"author\": \"me\"}"));
        assertNull(draft.validate());
        SBOParser.RawParse saved = new SBOParser().parseRaw(written(draft, "sounds.sbo"));
        assertArrayEquals(second, saved.soundBytes().get("sounds/step_0.wav"));
        assertArrayEquals(first, saved.soundBytes().get("sounds/hit_0.ogg"));
    }

    private static SoundDef sample(String event, String file) {
        return new SoundDef(event, file, "", null, 1f, 1f, 1f, false);
    }

    private static List<String> soundFiles(SoundData sounds) {
        return sounds.sounds().stream().map(SoundDef::filename).toList();
    }

    private Path withSounds(SBOParser.RawParse raw, List<SoundDef> sounds, Map<String, byte[]> samples) {
        SBOFormat.Document d = raw.manifest();
        Path out = tmp.resolve("source.sbo");
        assertTrue(new SBOSerializer().exportFromDocument(new SBOFormat.Document(d.version(), d.objectId(), d.objectName(),
                        d.objectType(), d.objectPack(), d.checksum(), d.author(), d.description(), d.createdAt(), d.omoFilename(),
                        d.textureFilename(), d.rendering(), d.states(), d.defaultStateName(), new SoundData(sounds), d.fx(), d.extensions()),
                raw.defaultBytes(), raw.stateBytes(), raw.stateClipBytes(), samples, out.toString()));
        return out;
    }

    /** Another state in its place: its model is the object's, and each keeps its own. */
    @Test
    void anotherDefaultStateBringsItsModel() throws IOException {
        SBOParser.RawParse raw = new SBOParser().parseRaw(shipped("sbo/blocks/SB_Furnace.sbo"));
        SboDraft draft = sbo(shipped("sbo/blocks/SB_Furnace.sbo"));
        String other = raw.manifest().states().stream().map(SBOFormat.StateEntry::name)
                .filter(n -> !n.equals(raw.manifest().defaultStateName())).findFirst().orElseThrow();
        draft.apply(json("{\"defaultStateName\": \"" + other + "\"}"));
        assertNull(draft.validate());
        SBOParser.RawParse saved = new SBOParser().parseRaw(written(draft, "furnace.sbo"));
        assertEquals(other, saved.manifest().defaultStateName());
        assertArrayEquals(raw.stateBytes().get(other), saved.defaultBytes());
        assertArrayEquals(raw.defaultBytes(), saved.stateBytes().get(raw.manifest().defaultStateName()));
    }

    @Test
    void theCharacterStaysUntilItIsTakenAway() throws IOException {
        SbeDraft draft = sbe(shipped("sbe/Mobs/SB_Goblin.sbe"));
        draft.apply(json("{\"description\": \"green\"}"));
        assertNull(draft.validate());
        @SuppressWarnings("unchecked")
        Map<String, Object> character = (Map<String, Object>) draft.describe().get("character");
        assertEquals("(embedded)", character.get("source"));
        assertEquals(List.of(), character.get("errors"));
        SBEFormat.Document saved = new SBEParser().parseRaw(written(draft, "goblin.sbe")).manifest();
        assertTrue(saved.hasCharacter());
        assertEquals("green", saved.description());

        draft.setCharacter("nothing".getBytes(StandardCharsets.UTF_8), "x.omchar");
        assertTrue(draft.validate().startsWith("Character: "), draft.validate());
        draft.clearCharacter();
        assertNull(draft.validate());
        assertNull(draft.describe().get("character"));
        assertFalse(new SBEParser().parseRaw(written(draft, "goblin.sbe")).manifest().hasCharacter());
    }

    @Test
    void aCharacterOfAnotherSkeletonIsRefused() throws IOException {
        byte[] goblin = new SBEParser().parseRaw(shipped("sbe/Mobs/SB_Goblin.sbe")).stateAssetBytes().get(SBEFormat.CHARACTER_FILENAME);
        SbeDraft cow = sbe(shipped("sbe/Mobs/SB_Cow.sbe"));
        cow.setCharacter(goblin, "goblin.omchar");
        assertTrue(cow.validate().startsWith("Character does not fit the model: "), cow.validate());
    }

    @Test
    void aFileThatCannotBeReadLeavesTheDraftAlone() throws IOException {
        SboDraft draft = sbo(shipped("sbo/blocks/SB_Sand.sbo"));
        SBOFormat.Document before = draft.document();
        assertFalse(draft.open(tmp.resolve("nowhere.sbo").toString()));
        assertEquals(before, draft.document());
    }

    // ── what is refused ──────────────────────────────────────────────────────

    private static String problemOf(String file, String patch) {
        SboDraft draft = sbo(shipped(file));
        draft.apply(json(patch));
        return draft.validate();
    }

    @Test
    void aTakenNumberIsRefused() throws IOException {
        SBOFormat.Document furnace = new SBOParser().parseRaw(shipped("sbo/blocks/SB_Furnace.sbo")).manifest();
        int number = SboGameplay.of(furnace).gameProperties().numericId();
        assertEquals("numeric_id_conflict: " + number + " is taken by " + furnace.objectId() + "; change gameProperties.numericId",
                problemOf("sbo/blocks/SB_Clay.sbo", "{\"gameProperties\": {\"numericId\": " + number + "}}"));
    }

    @Test
    void whatTheGameCannotUseIsRefused() {
        String clay = "sbo/blocks/SB_Clay.sbo";
        assertEquals("Sound 'step' resource path must be absolute (start with /), e.g. /sounds/GrassWalk.wav.",
                problemOf(clay, "{\"sounds\": [{\"event\": \"step\", \"resource\": \"sounds/GrassWalk.wav\"}]}"));
        assertEquals("FX binding 1 (break): 'intensity' of campfire is a scalar, the binding gives a vector.",
                problemOf(clay, "{\"fx\": [{\"event\": \"break\", \"fx\": \"campfire\", \"params\": {\"intensity\": [1, 1, 1]}}]}"));
        assertNull(problemOf(clay, "{\"fx\": [{\"event\": \"break\", \"fx\": \"stonebreak:nobody_knows\"}]}"));
        assertEquals("Tool: add at least one material it is effective on",
                problemOf("sbo/items/SB_Stone_Pickaxe.sbo", "{\"tool\": {\"toolClass\": \"pickaxe\", \"materials\": []}}"));
    }

    @Test
    void neighbourShapesNeedStatesThereAreAndFewTests() {
        SboDraft draft = sbo(shipped("sbo/blocks/SB_Furnace.sbo"));
        String state = draft.document().states().getFirst().name();
        draft.replace(shaped(draft, List.of(new MultipartData.Part(state, Map.of(), List.of()), new MultipartData.Part("Nope", Map.of(), List.of()))));
        assertEquals("Part 2 names state 'Nope', which this SBO lacks.", draft.validate());

        List<MultipartData.Part> parts = new ArrayList<>();
        for (MultipartData.Test test : List.of(MultipartData.Test.SAME, MultipartData.Test.FULL_CUBE)) {
            for (boolean not : List.of(false, true)) { // the opposite of a test is no other test
                Map<MultipartData.Side, MultipartData.Condition> when = new EnumMap<>(MultipartData.Side.class);
                for (MultipartData.Side side : MultipartData.Side.values()) when.put(side, new MultipartData.Condition(test, null, not));
                parts.add(new MultipartData.Part(state, when, List.of()));
            }
        }
        draft.replace(shaped(draft, parts));
        assertEquals("20 different neighbour tests; at most 12 are allowed.", draft.validate());
        draft.replace(shaped(draft, parts.subList(0, 2)));
        assertNull(draft.validate());
    }

    private static SBOFormat.Document shaped(SboDraft draft, List<MultipartData.Part> parts) {
        return SboGameplay.of(draft.document()).withMultipart(new MultipartData(parts)).applyTo(draft.document());
    }
}
