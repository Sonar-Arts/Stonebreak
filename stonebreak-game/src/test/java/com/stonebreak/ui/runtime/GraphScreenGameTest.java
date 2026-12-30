package com.stonebreak.ui.runtime;

import com.openmason.engine.input.InputCodes;
import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.runtime.UiDocument;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.openmason.engine.ui.runtime.UiDocumentView;
import com.openmason.engine.ui.runtime.UiDocuments;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiMetrics;
import com.openmason.engine.ui.runtime.UiRect;
import com.openmason.engine.ui.script.UiScriptRuntime;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.ui.fidelity.Elements;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The #291 acceptance screen in Stonebreak: the engine's graph-only pause sample (the archive the
 * Open Mason preview runs on its fixture host), exported to an SBUI whose {@code derived/} Lua
 * the game runs as is, on {@link GameUiHost}: open animation, conditional visibility, pause
 * navigation and an awaited resync, with no code-behind at all.
 */
class GraphScreenGameTest {

    static final Path SAMPLE = Path.of("src/test/resources/openmason-fixtures/ui/script/graph_pause.omui");

    private static final class FakeServices implements GameUiHost.Services {
        final List<String> calls = new ArrayList<>();

        @Override public void resume() { calls.add("resume"); }
        @Override public void openStatistics() { calls.add("statistics"); }
        @Override public void openGlossary() { calls.add("glossary"); }
        @Override public void openSettings() { calls.add("settings"); }
        @Override public void quitToMenu() { calls.add("quit"); }
        @Override public int resync() { calls.add("resync"); return 42; }
        @Override public UiValue.Obj settings() {
            return new UiValue.Obj(Map.of("uiScale", UiValue.of(1), "uiTextScale", UiValue.of(1),
                "reducedMotion", UiValue.FALSE, "renderDistance", UiValue.of(8), "maxFps", UiValue.of(120)));
        }
        @Override public void applySettings(UiValue.Obj value) { }
    }

    @Test
    void theGraphSampleRunsFromItsDerivedLuaOnTheGameHost() throws Exception {
        if (!MasonPaint.isAvailable()) {
            assumeTrue(Boolean.getBoolean("ui.script.allowMissingNative"), "the native UI library is not built");
            throw new AssertionError("the native UI library is not built (the Open Mason engine-core jar has no Cenda library for this platform: scripts/openmason-local.sh): "
                + com.openmason.engine.ui.script.UiNativeHealth.check().problems());
        }
        assumeTrue(Files.exists(SAMPLE), "engine sample missing: " + SAMPLE.toAbsolutePath());
        UiDocument doc = UiDocument.of(GameUiAssets.CONTENT, Files.readAllBytes(SAMPLE), true);
        FakeServices services = new FakeServices();
        GameUiHost game = new GameUiHost(services, MultiplayerSession.Mode.HOST);
        UiDocumentView view = UiDocuments.open(doc,
            UiDocuments.Options.of(null, Map.of()).withTrustedGraphs(true));
        UiDocumentInstance ui = view.instance();
        ui.setMetrics(UiMetrics.of(800, 600, 1));
        ui.update();
        boolean[] closed = {false};
        try {
            UiScriptRuntime scripts = UiDocuments.scripts(view, game.host(),
                new GameUiScriptServices(() -> closed[0] = true), null);
            assertTrue(scripts.diagnostics().isEmpty(), "the derived cache was current: " + scripts.diagnostics());
            assertEquals(Set.of("pause"), scripts.graphChunks().keySet(), "the game ran the shipped Lua");

            frame(view, 0.5);
            assertEquals(1, Elements.number(ui.find("panel"), "opacity", 0), 1e-6, "opened with its fade-in");
            assertEquals("flex", Elements.keyword(ui.find("online"), "display", "?"), "hosting is online");
            assertEquals("flex", Elements.keyword(ui.find("resync"), "display", "?"));
            assertEquals("resume", view.input().focus().focused().key());

            click(view, ui.find("resync"));
            assertEquals("Resyncing...", ui.find("status").text("text"));
            game.drain();
            frame(view, 0.016);
            assertEquals("Audited 42 chunks (1)", ui.find("status").text("text"));

            click(view, ui.find("resume"));
            frame(view, 0.25);
            frame(view, 0.016);
            game.drain();
            click(view, ui.find("quit"));
            game.drain();
            assertEquals(List.of("resync", "resume", "quit"), services.calls);
        } finally {
            view.close();
        }
    }

    private static void frame(UiDocumentView view, double dt) {
        view.input().tick(dt);
        view.frame(dt);
        view.instance().update();
        view.input().sync();
        view.instance().update();
    }

    private static void click(UiDocumentView view, UiElement el) {
        UiRect r = el.rect();
        float x = r.x() + r.width() / 2;
        float y = r.y() + r.height() / 2;
        view.input().pointerDown(x, y, InputCodes.MOUSE_BUTTON_LEFT, 0);
        view.input().pointerUp(x, y, InputCodes.MOUSE_BUTTON_LEFT, 0);
        view.instance().update();
    }
}
