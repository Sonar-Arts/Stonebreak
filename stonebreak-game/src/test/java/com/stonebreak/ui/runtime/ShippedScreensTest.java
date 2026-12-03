package com.stonebreak.ui.runtime;

import com.openmason.engine.format.omui.UiDiagnostic;
import com.openmason.engine.format.sbui.SbuiArchive;
import com.openmason.engine.ui.assets.AssetResolver;
import com.openmason.engine.ui.assets.AssetSource;
import com.openmason.engine.ui.assets.HostCompatibility;
import com.openmason.engine.ui.data.UiHost;
import com.openmason.engine.ui.runtime.binding.UiActivation;
import com.openmason.engine.ui.runtime.paint.ResolvedUiAssets;
import com.stonebreak.ui.runtime.screens.ShippedDocuments;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The build step of the UI's Unity/Unreal model (2026-12-03): screens ship as their source
 * ({@code ui/content/UI/stonebreak/ui/screens/<id>.omui}, the in-repo Open Mason project), so the checks the
 * editor's export and "Deploy to game" ran per screen run here over every screen, against the game's real host
 * declaration. A screen passes when it is found by its id, imports (the editor's export, shared mode: not
 * blocked, no errors) and the game's activation and asset gates would open it.
 */
class ShippedScreensTest {

    /** The screens folder in the source tree (tests run from the module folder). */
    static final Path SCREENS = Path.of("src/main/resources", ShippedDocuments.resourcePath("x")).getParent();

    static List<String> screenIds() throws Exception {
        try (Stream<Path> files = Files.list(SCREENS)) {
            return files.map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith(".omui"))
                .map(n -> n.substring(0, n.length() - ".omui".length()))
                .sorted()
                .toList();
        }
    }

    @Test
    void everyScreenIsShippedAsItsSource() throws Exception {
        List<String> ids = screenIds();
        assertTrue(ids.size() >= 28, "screens found in " + SCREENS + ": " + ids);
        for (String id : ids) {
            assertTrue(ShippedDocuments.shipped(id), id + " is not on the game classpath");
        }
    }

    @Test
    void everyScreenImportsAndPassesTheGamesGates() throws Exception {
        UiHost declared = GameUiHost.declaration().host();
        List<AssetSource> sources = GameUiAssets.sources(Map.of());
        List<String> problems = new ArrayList<>();
        for (String id : screenIds()) {
            SbuiArchive sbui;
            try {
                sbui = GameUiDocuments.readScreen(id); // also checks the declared id against the file name
            } catch (Exception e) {
                problems.add(id + ": does not import: " + e.getMessage());
                continue;
            }
            assertEquals(ShippedDocuments.documentId(id), sbui.source().manifest().documentId());
            List<UiDiagnostic> found = new ArrayList<>(UiActivation.check(sbui,
                new ResolvedUiAssets(AssetResolver.forExport(sbui, sources), sources, null), declared));
            HostCompatibility compat = HostCompatibility.check(sbui, declared.profile(), sources);
            found.addAll(compat.host());
            found.addAll(compat.assets());
            found.stream().filter(UiDiagnostic::isError).forEach(d -> problems.add(id + ": " + d.message()));
        }
        assertTrue(problems.isEmpty(), "screens the game would refuse:\n  " + String.join("\n  ", problems));
    }
}
