package com.stonebreak.format.sbo;

import com.stonebreak.format.ModelFiles;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.format.sbt.SBTFormat;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The three descriptions, and what the game takes out of a file. How a file is read is the engine's and tested there (ctest
 * {@code container}).
 */
class SBOParseResultTest {

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] zip(String... namesAndTexts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                zip.putNextEntry(new ZipEntry(namesAndTexts[i]));
                zip.write(utf8(namesAndTexts[i + 1]));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static final String HEAD = """
            {"version": "1.13", "objectId": "test:bucket", "objectName": "Bucket", "objectType": "Item", "objectPack": "test",
             "checksum": "", "author": "junit", "textureFile": "texture.omt\"""";

    private static SBOParseResult sprite(String fields, String... entries) throws IOException {
        String[] all = new String[entries.length + 4];
        all[0] = "manifest.json";
        all[1] = HEAD + fields + "}";
        all[2] = "texture.omt";
        all[3] = "empty";
        System.arraycopy(entries, 0, all, 4, entries.length);
        return SBOParseResult.read(zip(all), "bucket.sbo");
    }

    @Test
    void aSpriteWithStates() throws IOException {
        SBOParseResult sbo = sprite("""
                , "meshFile": "mesh.omo", "meshChecksum": "", "defaultState": "empty", "states": [
                  {"name": "empty", "file": "states/empty/texture.omt", "checksum": ""},
                  {"name": "water", "file": "states/water/texture.omt", "checksum": "", "meshFile": "states/water/mesh.omo"},
                  {"name": "milk", "file": "states/milk/texture.omt", "checksum": ""}]""",
                "mesh.omo", "mesh", "states/water/texture.omt", "water", "states/water/mesh.omo", "wet mesh",
                "states/milk/texture.omt", "milk");
        assertEquals("test:bucket", sbo.getObjectId());
        assertEquals("Item", sbo.getObjectType(), "as the file says it");
        assertTrue(sbo.isTextureOnly() && !sbo.isModelBearing() && sbo.hasMesh() && !sbo.hasAnimations());
        assertNull(sbo.meshData());
        assertArrayEquals(utf8("empty"), sbo.embeddedOmtBytes());
        assertEquals(List.of("empty", "water", "milk"), sbo.states().stream().map(s -> s.name()).toList());
        assertEquals("empty", sbo.defaultStateName());
        assertArrayEquals(utf8("water"), sbo.stateOmtBytes("water"));
        assertNull(sbo.stateOmtBytes("lava"));
        assertNull(sbo.stateOmoBytes("water"));
        assertArrayEquals(utf8("mesh"), sbo.meshBytesFor(null));
        assertArrayEquals(utf8("mesh"), sbo.meshBytesFor("empty"));
        assertArrayEquals(utf8("mesh"), sbo.meshBytesFor("lava"), "nobody declared it: the default picture");
        assertArrayEquals(utf8("wet mesh"), sbo.meshBytesFor("water"));
        assertNull(sbo.meshBytesFor("milk"), "its own picture, which has no mesh");
    }

    @Test
    void soundsAndFxAreValues() throws IOException {
        SBOParseResult sbo = sprite("""
                , "sounds": [{"event": "hit", "file": "sounds/hit_0.wav", "checksum": "feed", "volume": 0.5}, {"event": "step", "resource": "/a.wav"}],
                 "fx": [{"event": "break", "fx": "debris", "offset": [0, 0.5, 0], "params": {"amount": 0.2}, "tintFromTexture": true}]""",
                "sounds/hit_0.wav", "bang");
        assertEquals("feed", sbo.sounds().defsFor("hit").getFirst().checksum());
        assertEquals("/a.wav", sbo.sounds().defsFor("step").getFirst().resourcePath());
        assertArrayEquals(utf8("bang"), sbo.soundBytesFor("sounds/hit_0.wav"));
        assertNull(sbo.soundBytesFor("sounds/none.wav"));
        assertEquals(0.5f, sbo.fx().fx().getFirst().offsetY());
        assertEquals(0.2f, sbo.fx().fx().getFirst().params().get("amount").get(0));
        assertNull(sprite("").sounds());
        assertNull(sprite("").fx());
    }

    @Test
    void renderingIsReadFromEitherPlace() throws IOException {
        assertEquals(SBOFormat.Rendering.DEFAULT, sprite("").rendering());
        assertEquals(new SBOFormat.Rendering("CUTOUT", true), sprite(", \"rendering\": {\"renderLayer\": \"cutout\", \"transparent\": true}").rendering());
        assertEquals(new SBOFormat.Rendering("TRANSLUCENT", true),
                sprite(", \"gameProperties\": {\"renderLayer\": \"TRANSLUCENT\", \"transparent\": true}").rendering(), "as before 1.11");
    }

    @Test
    void theGamesDataIsDecodedOnceWhereverItLies() throws IOException {
        AtomicInteger decoded = new AtomicInteger();
        SBOParseResult older = sprite(", \"tool\": {\"tier\": 2}");
        for (int i = 0; i < 2; i++) {
            assertEquals(2, older.gameData(data -> decoded.incrementAndGet() > 0 ? data.at("/tool/tier").asInt() : 0, -1));
        }
        assertEquals(1, decoded.get());
        assertEquals(3, sprite(", \"extensions\": {\"stonebreak:gameplay\": {\"tool\": {\"tier\": 3}}}").gameData(data -> data.at("/tool/tier").asInt(), -1));
        assertEquals(-1, sprite("").gameData(data -> 1, -1));
        assertEquals(-1, sprite(", \"tool\": {\"tier\": 2}").gameData(data -> {
            throw new IllegalArgumentException("not that");
        }, -1), "what cannot be read is as good as not there");
    }


    @Test
    void anEntityIsTakenOnlyWhole() throws Exception {
        String sum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(utf8("model")));
        String manifest = """
                {"version": "1.7", "objectId": "test:cow", "objectName": "Cow", "objectPack": "test", "checksum": "%s", "author": "junit",
                 "states": [{"name": "idle", "animation": {"file": "states/idle/clip.omanim", "checksum": "%s"}}]}""";
        var cow = ModelFiles.read("Cow.SBE", zip("manifest.json", manifest.formatted(sum, sum), "model.omo", "model", "states/idle/clip.omanim", "model"));
        assertEquals("test:cow", cow.objectId());
        assertArrayEquals(utf8("model"), cow.baseModel());
        assertEquals(List.of("idle"), List.copyOf(cow.stateClips().keySet()));
        assertNull(cow.character());
        assertThrows(IOException.class, () -> ModelFiles.read("cow.sbe", zip("manifest.json", manifest.formatted("0", sum), "model.omo", "model")));
        assertThrows(IOException.class, () -> ModelFiles.read("cow.gltf", utf8("model")));
        assertThrows(IOException.class, () -> ModelFiles.read("bucket.sbo", zip("manifest.json", HEAD + "}", "texture.omt", "empty")), "a picture without a model");
    }

    @Test
    void theDescriptionsAreRead() throws IOException {
        assertSame(SBEFormat.format(), SBEFormat.format());
        byte[] sbt = zip("manifest.json", """
                {"textureId": "test:t", "textureName": "T", "textureType": "ui", "texturePack": "test", "checksum": "", "author": "junit"}""",
                "texture.omt", "picture");
        assertArrayEquals(utf8("picture"), SBTFormat.format().read(sbt, "t.sbt", false).content().bytes());
        assertFalse(SBTFormat.format().read(sbt, "t.sbt", false).isModel());
    }
}
