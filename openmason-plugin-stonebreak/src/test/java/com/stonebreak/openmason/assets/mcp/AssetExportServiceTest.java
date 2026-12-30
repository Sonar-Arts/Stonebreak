package com.stonebreak.openmason.assets.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.main.systems.io.AssetWriteService;
import com.openmason.main.systems.io.WritePolicy;
import com.openmason.main.systems.io.WriteRoots;
import com.openmason.main.systems.io.WriteSandbox;
import com.openmason.main.systems.services.EditorServices;
import com.openmason.main.systems.threading.MainThreadExecutor;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.openmason.StonebreakSession;
import com.stonebreak.openmason.StonebreakTestTree;
import com.stonebreak.openmason.assets.mcp.AssetExportService.Kind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code sbo_export} and the {@code sbo_editor_*} / {@code sbe_editor_*} tools as an agent calls them: no window is there. */
class AssetExportServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path project;
    private AssetExportService service;

    @BeforeEach
    void tools() {
        StonebreakSession.install();
        MainThreadExecutor.bindToCurrentThread();
        AssetWriteService writes = new AssetWriteService(null, new WriteSandbox(WriteRoots.of(project, null,
                project.resolve("exports"))), () -> WritePolicy.ASK_RISKY);
        service = new AssetExportService(EditorServices.empty(), writes, null, null);
    }

    @AfterEach
    void noTarget() {
        StonebreakSession.clear();
    }

    private String copied(String asset) throws IOException {
        Path file = project.resolve(asset.substring(asset.lastIndexOf('/') + 1));
        Files.copy(StonebreakTestTree.resources().resolve(asset), file);
        return file.toString();
    }

    private static JsonNode json(String text) throws IOException {
        return JSON.readTree(text);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> document(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("document");
    }

    @Test
    void anSboIsOpenedChangedAndSaved() throws IOException {
        assertThrows(IllegalStateException.class, () -> service.editorGet(Kind.SBO), "nothing is open");
        String file = copied("sbo/blocks/SB_Clay.sbo");
        assertEquals(true, service.editorOpen(Kind.SBO, file, 0).get("opened"));
        Map<String, Object> open = service.editorGet(Kind.SBO);
        assertEquals(file, open.get("path"));
        assertEquals(false, open.get("dirty"));
        assertEquals("stonebreak:clay", document(open).get("objectId"));

        Map<String, Object> changed = service.editorSet(Kind.SBO, json("{\"gameProperties\": {\"hardness\": 2.5}}"));
        assertEquals(true, changed.get("dirty"));
        Map<String, Object> saved = service.editorSave(Kind.SBO, project.resolve("other.sbo").toString(), false, false);
        assertEquals(true, saved.get("saved"), saved.toString());
        assertEquals("stonebreak:clay", saved.get("objectId"));
        assertEquals(false, service.editorGet(Kind.SBO).get("dirty"));
        assertEquals(2.5f, SboGameplay.of(new SBOParser().parseRaw(project.resolve("other.sbo")).manifest()).gameProperties().hardness());
    }

    @Test
    void aDraftThatIsWrongIsNotSaved() throws IOException {
        service.editorOpen(Kind.SBO, copied("sbo/blocks/SB_Clay.sbo"), 0);
        service.editorSet(Kind.SBO, json("{\"objectId\": \"stonebreak:mud\"}"));
        String file = project.resolve("mud.sbo").toString();
        String said = assertThrows(IllegalArgumentException.class, () -> service.editorSave(Kind.SBO, file, false, false)).getMessage();
        assertTrue(said.startsWith("invalid_draft: numeric_id_conflict: "), said);
        assertTrue(Files.notExists(Path.of(file)));
    }

    @Test
    void anSbeTakesACharacterFromAFile() throws IOException {
        service.editorOpen(Kind.SBE, copied("sbe/Mobs/SB_Goblin.sbe"), 0);
        assertTrue(document(service.editorGet(Kind.SBE)).get("character") instanceof Map);
        Map<String, Object> without = service.editorSet(Kind.SBE, json("{\"character\": null, \"objectName\": \"Orc\"}"));
        assertEquals(null, document(without).get("character"));
        assertEquals("Orc", document(without).get("objectName"));
        Path file = project.resolve("broken.omchar");
        Files.writeString(file, "nothing");
        service.editorSet(Kind.SBE, JSON.createObjectNode().put("character", file.toString()));
        assertThrows(IllegalArgumentException.class, () -> service.editorSave(Kind.SBE, null, false, true));
    }

    @Test
    void anExportBecomesTheDraft() throws IOException {
        Path omt = project.resolve("sword.omt");
        Files.write(omt, new SBOParser().parseRaw(StonebreakTestTree.resources().resolve("sbo/items/SB_Sword.sbo")).defaultBytes());
        Path out = project.resolve("SB_Blade.sbo");
        Map<String, Object> exported = service.exportSbo(JSON.createObjectNode().put("omt", omt.toString()).put("objectName", "Blade"),
                out.toString(), false, false);
        assertEquals(true, exported.get("exported"), exported.toString());
        assertEquals("stonebreak:blade", exported.get("objectId"));
        Map<String, Object> draft = service.editorGet(Kind.SBO);
        assertEquals(out.toString(), draft.get("path"));
        assertEquals("texture.omt", document(draft).get("textureFilename"));
    }
}
