package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.Wire;
import com.stonebreak.ui.fidelity.DocumentParts;
import com.stonebreak.ui.fidelity.UiTools;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The canonical preview fixture ({@link GameUiHost#FIXTURE_RESOURCE}) says only what the game
 * host can really produce, and covers every data root and action it offers — so a document
 * previewed in the editor against it binds and invokes exactly what it will in the game (#289
 * review: fixtures and host types were kept in sync by hand, with one parity test for pause).
 */
class GameHostFixtureParityTest {

    @Test
    void theFixtureIsAFaithfulStandInForTheGameHost() throws IOException {
        UiValue host = GameUiHost.declaration().host().describe();
        UiValue fixture = DocumentParts.parse(new String(GameUiHost.fixtureJson(), StandardCharsets.UTF_8));
        UiValue requirements = requirements(host);
        assertEquals(List.of(), Wire.list(
            UiTools.ask("fixture_compatibility", fixture, requirements, host), Wire::text));
    }

    @Test
    void theFixtureCoversEveryRootAndAction() throws IOException {
        UiValue host = GameUiHost.declaration().host().describe();
        UiValue fixture = DocumentParts.parse(new String(GameUiHost.fixtureJson(), StandardCharsets.UTF_8));
        UiValue requirements = requirements(host);
        UiValue read = UiTools.ask("fixture_read", fixture, requirements);
        assertEquals(List.of(), Wire.items(Wire.get(read, "diagnostics")));
        UiValue value = Wire.get(read, "value");
        assertEquals(roots(host), fixtureRoots(value), "data roots");
        assertEquals(actions(host), fixtureActions(value), "actions");
    }

    /** #327: a document observes only the roots of contracts it declares, so the preview must file them identically. */
    @Test
    void everyFixtureRootBelongsToTheGameHostsContract() throws IOException {
        UiValue host = GameUiHost.declaration().host().describe();
        UiValue fixture = DocumentParts.parse(new String(GameUiHost.fixtureJson(), StandardCharsets.UTF_8));
        UiValue requirements = requirements(host);
        UiValue read = UiTools.ask("fixture_read", fixture, requirements);
        assertEquals(List.of(), Wire.items(Wire.get(read, "diagnostics")));
        UiValue value = Wire.get(read, "value");
        for (Map.Entry<String, UiValue> root : Wire.fields(Wire.get(host, "roots")).entrySet()) {
            UiValue preview = fixtureRoot(value, root.getKey());
            assertEquals(Wire.text(Wire.get(root.getValue(), "contract")),
                Wire.text(Wire.get(preview, "contract")), root.getKey());
        }
    }

    private static UiValue requirements(UiValue host) {
        List<UiValue> rows = Wire.fields(Wire.get(host, "hostApis")).entrySet().stream()
            .map(e -> (UiValue) DocumentParts.object("id", UiValue.of(e.getKey()), "version", e.getValue()))
            .toList();
        return DocumentParts.object("uiApi", UiValue.of(1), "layoutSemantics", UiValue.of("flex-1"),
            "hostApis", new UiValue.Arr(rows));
    }

    private static Set<String> roots(UiValue host) {
        return Wire.fields(Wire.get(host, "roots")).keySet().stream()
            .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> actions(UiValue host) {
        return Wire.fields(Wire.get(host, "actions")).keySet().stream()
            .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> fixtureRoots(UiValue value) {
        return Wire.list(Wire.get(value, "roots"), r -> Wire.text(Wire.get(r, "name"))).stream()
            .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> fixtureActions(UiValue value) {
        return Wire.list(Wire.get(value, "actions"), a -> Wire.text(Wire.get(a, "id"))).stream()
            .collect(Collectors.toCollection(TreeSet::new));
    }

    private static UiValue fixtureRoot(UiValue value, String name) {
        return Wire.items(Wire.get(value, "roots")).stream()
            .filter(r -> name.equals(Wire.text(Wire.get(r, "name"))))
            .findFirst().orElseThrow();
    }
}
