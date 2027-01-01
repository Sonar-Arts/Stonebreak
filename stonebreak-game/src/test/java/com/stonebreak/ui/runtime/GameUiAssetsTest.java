package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiDocument;
import com.openmason.engine.ui.runtime.UiFinding;
import com.stonebreak.ui.fidelity.DocumentParts;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A deployed game resolves SBUI shared dependencies with no Open Mason workspace (#285). */
class GameUiAssetsTest {

    private static final String PACKAGED_TEX = "stonebreak:ui-test/textures/panel";

    @Test
    void sharedRowsResolveFromThePackagedRoot() throws Exception {
        byte[] bytes = packagedBytes();
        UiDocument document = document(bytes, hash(bytes));
        assertTrue(document.findings().isEmpty(), document.findings()::toString);

        UiHost host = new UiHost();
        host.offer(HostContract.of("stonebreak:screen.pause", 1));
        List<UiFinding> checked = document.check(host);
        assertTrue(checked.isEmpty(), checked::toString);

        UiDocument mismatch = document(bytes, "0".repeat(64));
        assertEquals(1, mismatch.findings().size());
        assertEquals("HASH_MISMATCH", mismatch.findings().getFirst().code());
    }

    @Test
    void aMissingHostContractMakesTheScreenIncompatible() throws Exception {
        byte[] bytes = packagedBytes();
        UiDocument document = document(bytes, hash(bytes));
        List<UiFinding> findings = document.check(new UiHost());
        assertTrue(findings.stream().anyMatch(f -> f.isError()
            && f.message().contains("stonebreak:screen.pause")), findings::toString);
    }

    private static UiDocument document(byte[] bytes, String hash) throws Exception {
        UiValue.Obj root = DocumentParts.node("root", "Box", Map.of(),
            Map.of("background-image", UiValue.of(PACKAGED_TEX)), List.of());
        UiValue.Obj manifest = DocumentParts.object("documentId", UiValue.of("stonebreak:ui-test/menu"),
            "hostApis", new UiValue.Arr(List.<UiValue>of(DocumentParts.object(
                "id", UiValue.of("stonebreak:screen.pause"), "version", UiValue.of(1)))));
        UiValue.Obj document = DocumentParts.object("root", root);
        UiValue.Obj dependency = DocumentParts.object("id", UiValue.of(PACKAGED_TEX),
            "kind", UiValue.of("texture"), "sha256", UiValue.of(hash), "size", UiValue.of(bytes.length),
            "mode", UiValue.of("shared"));
        Map<String, UiValue> parts = Map.of("dependencies",
            DocumentParts.object("dependencies", new UiValue.Arr(List.<UiValue>of(dependency))));
        return DocumentParts.document(GameUiAssets.CONTENT, manifest, document, parts, true);
    }

    private static byte[] packagedBytes() throws Exception {
        try (InputStream in = GameUiAssets.class.getResourceAsStream(
                "/" + GameUiAssets.RESOURCE_ROOT + "stonebreak/ui-test/textures/panel.sbt")) {
            assertNotNull(in, "test resource on the game classpath");
            return in.readAllBytes();
        }
    }

    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
