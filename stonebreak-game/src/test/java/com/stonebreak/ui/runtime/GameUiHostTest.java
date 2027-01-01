package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.data.ActionSpec;
import com.openmason.engine.ui.data.DataState;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiDocument;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.openmason.engine.ui.runtime.UiDocumentView;
import com.openmason.engine.ui.runtime.UiDocuments;
import com.stonebreak.blocks.furnace.FurnaceState;
import com.stonebreak.config.Settings;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.ui.fidelity.DocumentParts;
import com.stonebreak.ui.fidelity.Elements;
import com.stonebreak.ui.runtime.contracts.SettingsContract;
import com.stonebreak.util.BlockPos;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The game's UI host (#289): pause and furnace pilots on live cells, actions, settings edits, preview equivalence. */
class GameUiHostTest {

    /** Records what the game was asked to do instead of doing it. */
    private static final class FakeServices implements GameUiHost.Services {
        final List<String> calls = new ArrayList<>();
        UiValue.Obj settings = SettingsContract.read(Settings.defaults());

        @Override public void resume() { calls.add("resume"); }
        @Override public void openStatistics() { calls.add("statistics"); }
        @Override public void openGlossary() { calls.add("glossary"); }
        @Override public void openSettings() { calls.add("settings"); }
        @Override public void quitToMenu() { calls.add("quit"); }
        @Override public int resync() { calls.add("resync"); return 42; }
        @Override public UiValue.Obj settings() { return settings; }
        @Override public void applySettings(UiValue.Obj value) {
            calls.add("apply");
            Map<String, UiValue> merged = new java.util.LinkedHashMap<>(settings.fields());
            value.fields().forEach((k, v) -> {
                if (!(v instanceof UiValue.Null)) {
                    merged.put(k, v);
                }
            });
            settings = new UiValue.Obj(merged);
        }
    }

    /** Pause-shaped: root reads session; resync shows only online; a bar follows furnace progress. */
    private static UiDocument pauseLike() throws IOException {
        List<UiValue> resyncBindings = List.of(DocumentParts.object(
            "target", UiValue.of("style:display"), "path", UiValue.of(".online"),
            "converter", UiValue.of("display_if")));
        List<UiValue> barBindings = List.of(DocumentParts.binding("style:opacity", "furnace.progress"));
        UiValue.Obj resync = DocumentParts.with(
            DocumentParts.node("resync", "Button", Map.of(), Map.of(), List.of()),
            "bindings", new UiValue.Arr(resyncBindings));
        UiValue.Obj bar = DocumentParts.with(
            DocumentParts.node("bar", "Box", Map.of(), Map.of(), List.of()),
            "bindings", new UiValue.Arr(barBindings));
        UiValue.Obj root = DocumentParts.with(
            DocumentParts.node("root", "Box", Map.of(), Map.of(), List.of(resync, bar)),
            "dataSource", UiValue.of("session"));
        List<UiValue> hostApis = List.of(
            DocumentParts.object("id", UiValue.of("stonebreak:furnace"), "version", UiValue.of(1)),
            DocumentParts.object("id", UiValue.of("stonebreak:network.resync"), "version", UiValue.of(1),
                "optional", UiValue.TRUE),
            DocumentParts.object("id", UiValue.of("stonebreak:screen.pause"), "version", UiValue.of(1)),
            DocumentParts.object("id", UiValue.of("stonebreak:session"), "version", UiValue.of(1)));
        UiValue.Obj manifest = DocumentParts.object("documentId", UiValue.of("stonebreak:ui/pause_menu"),
            "hostApis", new UiValue.Arr(hostApis));
        UiValue.Obj document = DocumentParts.object("root", root, "codeBehind", UiValue.of("pause"));
        UiValue script = UiValue.of("ui.converter('display_if', {result = 'string', to = function(v) "
            + "return v == true and 'flex' or 'none' end})");
        return DocumentParts.document(manifest, document,
            Map.of("scripts", DocumentParts.object("pause", script)));
    }

    private static String display(UiDocumentInstance ui) {
        ui.call("resolve_styles");
        return Elements.keyword(ui.find("resync"), "display", "flex");
    }

    @Test
    void pauseOnlineStateFollowsTheSessionWithoutPolling() throws Exception {
        GameUiHost game = new GameUiHost(new FakeServices(), MultiplayerSession.Mode.SINGLEPLAYER);
        UiDocument doc = pauseLike();
        assertTrue(doc.check(game.host()).isEmpty(), "the game offers every pause contract");
        UiDocumentView view = UiDocuments.open(doc, UiDocuments.Options.of(null, Map.of()));
        try {
            UiDocumentInstance ui = view.instance();
            UiDocuments.scripts(view, game.host(), new GameUiScriptServices(null), null);
            assertEquals("none", display(ui));
            game.sessionChanged(MultiplayerSession.Mode.HOST); // the session thread posts
            assertEquals("none", display(ui));
            game.drain();
            assertEquals("flex", display(ui));
        } finally {
            view.close();
        }
    }

    @Test
    void furnaceProgressArrivesByNotificationFromAnyThread() throws Exception {
        GameUiHost game = new GameUiHost(new FakeServices(), MultiplayerSession.Mode.SINGLEPLAYER);
        UiDocumentView view = UiDocuments.open(pauseLike(), UiDocuments.Options.of(null, Map.of()));
        try {
            UiDocumentInstance ui = view.instance();
            FurnaceState furnace = new FurnaceState(new BlockPos(1, 2, 3));
            UiDocuments.scripts(view, game.host(), new GameUiScriptServices(null), null);
            game.furnaceOpened(furnace);
            Thread echo = new Thread(() -> furnace.applyStateString("furnace:state=Lit;burn=50;burnTotal=100;cook=10", 0));
            echo.start();
            echo.join();
            game.drain();
            ui.call("resolve_styles");
            double expected = furnace.getCookProgressRatio();
            assertTrue(expected > 0);
            assertEquals(expected, Elements.number(ui.find("bar"), "opacity", -1), 1e-6);
            game.furnaceClosed();
            furnace.applyStateString("furnace:state=Lit;burn=50;burnTotal=100;cook=20", 0);
            game.drain();
            ui.call("resolve_styles");
            assertEquals(0, Elements.number(ui.find("bar"), "opacity", -1), 1e-6, "closed: no longer mirrored");
        } finally {
            view.close();
        }
    }

    @Test
    void leavingTheWorldCancelsPendingWork() {
        FakeServices services = new FakeServices();
        GameUiHost game = new GameUiHost(services, MultiplayerSession.Mode.HOST);
        game.host().actions().register(ActionSpec.of("t:test.wait", HostContract.of("t:test", 1), null, DataType.ANY),
            (_, _) -> new CompletableFuture<>());
        HostProbe scope = HostProbe.on(game.host(), "stonebreak:ui/pause_menu");
        assertEquals(HostProbe.State.PENDING, scope.invoke("t:test.wait", null, "x").state());
        assertEquals(List.of("t:test.wait"), scope.pendingActions());
        game.sessionChanged(MultiplayerSession.Mode.MENU);
        game.drain();
        assertEquals(List.of(), scope.pendingActions());
        assertEquals(HostProbe.at(game.sessionCell().value(), "session.online"), UiValue.FALSE);
        scope.close();
    }

    @Test
    void pauseActionsRunTheGameRulesAndCheckTheirContract() {
        FakeServices services = new FakeServices();
        GameUiHost game = new GameUiHost(services, MultiplayerSession.Mode.JOIN);
        HostProbe scope = HostProbe.on(game.host(), "stonebreak:ui/pause_menu",
            Set.of("stonebreak:screen.pause", "stonebreak:network.resync"));
        String site = "resync";
        HostProbe.Call resync = scope.invoke("stonebreak:network.resync", null, site);
        assertEquals(new UiValue.Obj(Map.of("audited", UiValue.of(42))), resync.result());
        scope.invoke("stonebreak:screen.pause.resume", null, site);
        assertEquals(List.of("resync", "resume"), services.calls);
        HostProbe.Refused e = assertThrows(HostProbe.Refused.class, () -> scope.invoke("stonebreak:screen.pause.quit",
            new UiValue.Obj(Map.of("now", UiValue.TRUE)), site));
        assertTrue(e.getMessage().contains("document stonebreak:ui/pause_menu, node resync"), e.getMessage());
        assertEquals("CAPABILITY_MISSING", assertThrows(HostProbe.Refused.class,
            () -> scope.invoke("stonebreak:settings.apply", null, site)).code());
        scope.close();
    }

    @Test
    void settingsEditsValidateBeforeTheyApply() {
        FakeServices services = new FakeServices();
        GameUiHost game = new GameUiHost(services, MultiplayerSession.Mode.SINGLEPLAYER);
        HostProbe scope = HostProbe.on(game.host(), "stonebreak:ui/settings",
            Set.of("stonebreak:settings"));
        String site = "scale";
        assertNotNull(scope.stage("settings.uiScale", UiValue.of(5), site));
        assertNull(scope.stage("settings.uiScale", UiValue.of(1.5), site));
        assertTrue(services.calls.isEmpty(), "staging never saves");
        HostProbe.Call apply = scope.applyEdits("settings", site);
        assertEquals(HostProbe.State.SUCCEEDED, apply.state());
        assertEquals(List.of("apply"), services.calls);
        assertEquals(UiValue.of(1.5), services.settings.get("uiScale"));
        assertTrue(scope.dirtyRoots().isEmpty());
        scope.close();
    }

    @Test
    void documentsOnlyObserveTheGameRootsTheyDeclare() {
        GameUiHost game = new GameUiHost(new FakeServices(), MultiplayerSession.Mode.SINGLEPLAYER);
        HostProbe scope = HostProbe.on(game.host(), "stonebreak:ui/pause_menu",
            Set.of("stonebreak:session", "stonebreak:screen.pause"));
        String site = "hud";
        assertTrue(scope.read("session.online").isReady());
        for (String path : List.of("vitals.health", "settings.uiScale", "carried.count", "furnace.lit")) {
            assertInstanceOf(DataState.Failed.class, scope.read(path), path);
            HostProbe.Refused e = assertThrows(HostProbe.Refused.class, () -> scope.requireDeclared(path, site), path);
            assertEquals("CAPABILITY_MISSING", e.code());
        }
        assertTrue(assertThrows(HostProbe.Refused.class,
            () -> scope.requireDeclared("carried.count", site)).getMessage().contains("stonebreak:inventory"),
            "carried belongs to the inventory contract");
        assertFalse(scope.watch("inventory", (_, _) -> { }));
        assertNotNull(scope.stage("settings.uiScale", UiValue.of(1.5), site));
        scope.close();
    }
}
