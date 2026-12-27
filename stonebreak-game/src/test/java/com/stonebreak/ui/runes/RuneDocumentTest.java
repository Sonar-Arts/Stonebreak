package com.stonebreak.ui.runes;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.format.sbui.SbuiArchive;
import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.data.CallSite;
import com.openmason.engine.ui.data.UiScope;
import com.openmason.engine.ui.runtime.paint.UiDocumentView;
import com.stonebreak.items.Inventory;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.combat.ManaController;
import com.stonebreak.player.combat.magic.runes.RestParams;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneOrigin;
import com.stonebreak.player.combat.magic.runes.RunePouch;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.ui.fidelity.UiRaster;
import com.stonebreak.ui.runtime.GameUiDocuments;
import com.stonebreak.ui.runtime.GameUiHost;
import com.stonebreak.ui.runtime.GameUiScriptServices;
import com.stonebreak.ui.runtime.contracts.SettingsContract;
import com.stonebreak.ui.runtime.providers.GameDrawProviders;
import com.stonebreak.ui.runtime.screens.UiLayer;
import com.stonebreak.ui.support.UiTestFixtures;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The shipped {@code runes.omui} opens bound to the game host (its activation, asset and input gates
 * pass, its code-behind runs), and the {@code stonebreak:runes} actions it sends land on the screen's
 * rules: writing a spelling saves it, and the slot fills itself from the pouch.
 */
@Tag("regression")
class RuneDocumentTest {

    private static final int W = 1920;
    private static final int H = 1080;

    @Test
    void aSpellingWrittenThroughTheDocumentFillsItsSlot() throws Exception {
        if (!MasonPaint.isAvailable()) {
            assumeTrue(Boolean.getBoolean("ui.script.allowMissingNative"), "the native UI library is not built");
            throw new AssertionError("the native UI library is not built (scripts/openmason-local.sh)");
        }
        SbuiArchive sbui = GameUiDocuments.readScreen("runes");
        RunePouch pouch = new RunePouch();
        pouch.restore(RunePouchSnapshot.EMPTY.withFresh(RuneCounts.of(RuneType.FIRE)));
        RuneScreenController controller = new RuneScreenController(new RuneScreenController.Context(
                pouch, new ManaController(50f, 0f), () -> RestParams.BASE, () -> 1L, () -> true));
        controller.open(RuneScreenController.Source.POUCH);
        Inventory inv = UiTestFixtures.emptyInventory();
        GameUiHost host = new GameUiHost(services(controller, inv), MultiplayerSession.Mode.SINGLEPLAYER);

        try (UiRaster raster = new UiRaster(W, H, 1f);
             GameDrawProviders providers = new GameDrawProviders((t, s) -> { },
                 raster.backend()::getMinecraftTypeface)) {
            host.drain();
            UiDocumentView view = GameUiDocuments.openBound(sbui, Map.of(), raster.backend()::getMinecraftTypeface,
                providers.providers(), host.host(), null, new GameUiScriptServices(null), UiLayer.SCREEN);
            assertNotNull(view, "the document passes its activation, asset and input gates");
            for (int f = 0; f < 3; f++) {
                host.drain();
                GameUiDocuments.frame(view, 0.016, 0);
                view.layout(W, H, 1f, 1f);
            }

            UiScope scope = host.host().openScope("stonebreak:ui/screens/runes", null, p -> { });
            CallSite site = scope.site("test", CallSite.Origin.SCRIPT);
            invoke(host, scope, site, "edit", Map.of("slot", UiValue.of(0)));
            invoke(host, scope, site, "draft-add", Map.of("index", UiValue.of(RuneType.FIRE.ordinal())));
            invoke(host, scope, site, "draft-save", Map.of());
            assertEquals(SpellPattern.of(RuneType.FIRE), pouch.slot(0).pattern());
            assertTrue(pouch.slot(0).isArmed(), "filled from the pouch, no dragging");
            assertEquals(0, pouch.pool(RuneOrigin.FRESH).get(RuneType.FIRE));
            scope.close();
            GameUiDocuments.close(view);
        }
    }

    /**
     * The cantrip is a drop-down: a click on it opens the list through the contract, and a click on a
     * row there chooses that element and closes the list.
     */
    @Test
    void aCantripPickedFromTheDropDownReplacesIt() throws Exception {
        if (!MasonPaint.isAvailable()) {
            assumeTrue(Boolean.getBoolean("ui.script.allowMissingNative"), "the native UI library is not built");
            throw new AssertionError("the native UI library is not built (scripts/openmason-local.sh)");
        }
        SbuiArchive sbui = GameUiDocuments.readScreen("runes");
        RunePouch pouch = new RunePouch();
        RuneScreenController controller = new RuneScreenController(new RuneScreenController.Context(
                pouch, new ManaController(50f, 0f), () -> RestParams.BASE, () -> 1L, () -> false));
        controller.open(RuneScreenController.Source.POUCH);
        GameUiHost host = new GameUiHost(services(controller, UiTestFixtures.emptyInventory()),
                MultiplayerSession.Mode.SINGLEPLAYER);

        try (UiRaster raster = new UiRaster(W, H, 1f);
             GameDrawProviders providers = new GameDrawProviders((t, s) -> { },
                 raster.backend()::getMinecraftTypeface)) {
            host.drain();
            UiDocumentView view = GameUiDocuments.openBound(sbui, Map.of(), raster.backend()::getMinecraftTypeface,
                providers.providers(), host.host(), null, new GameUiScriptServices(null), UiLayer.SCREEN);
            assertNotNull(view);
            settle(host, view);
            assertEquals(RuneType.FIRE, pouch.cantrip(), "a new pouch starts on Fire");

            assertFalse(controller.isCantripListOpen());
            click(view, "#cantrip");
            settle(host, view);
            assertTrue(controller.isCantripListOpen(), "a click on the cantrip opens its list");
            assertTrue(view.instance().q("#cantrip").hasClass("open"));
            assertEquals(0f, view.instance().q("#cant" + RuneType.FIRE.ordinal()).rect().height(),
                    "the chosen cantrip is not offered again");

            click(view, "#cant" + RuneType.WATER.ordinal());
            settle(host, view);
            assertEquals(RuneType.WATER, pouch.cantrip(), "chosen anywhere, no crafting spot needed");
            assertFalse(controller.isCantripListOpen(), "a pick closes the list");
            assertFalse(view.instance().q("#cantrip").hasClass("open"));

            // the last element's row (Blight) picks it too
            click(view, "#cantrip");
            settle(host, view);
            click(view, "#cant" + RuneType.BLIGHT.ordinal());
            settle(host, view);
            assertEquals(RuneType.BLIGHT, pouch.cantrip(), "every element has a row, Blight included");
            GameUiDocuments.close(view);
        }
    }

    private static void click(UiDocumentView view, String selector) {
        var r = view.instance().q(selector).rect();
        float x = r.x() + r.width() / 2f;
        float y = r.y() + r.height() / 2f;
        view.input().pointerMove(x, y);
        view.input().pointerDown(x, y, 0, 0);
        view.input().pointerUp(x, y, 0, 0);
    }

    private static void settle(GameUiHost host, UiDocumentView view) {
        for (int f = 0; f < 4; f++) {
            host.drain();
            GameUiDocuments.frame(view, 0.016, 0);
            view.layout(W, H, 1f, 1f);
        }
    }

    private static void invoke(GameUiHost host, UiScope scope, CallSite site, String action, Map<String, UiValue> args) {
        var call = scope.invoke("stonebreak:runes." + action, new UiValue.Obj(args), site);
        host.drain();
        assertTrue(call.error() == null, action + ": " + call.error());
    }

    private static GameUiHost.Services services(RuneScreenController controller, Inventory inv) {
        return new GameUiHost.Services() {
            @Override public void resume() { }
            @Override public void openStatistics() { }
            @Override public void openGlossary() { }
            @Override public void openSettings() { }
            @Override public void quitToMenu() { }
            @Override public int resync() { return -1; }
            @Override public UiValue.Obj settings() {
                return SettingsContract.read(com.stonebreak.config.Settings.getInstance());
            }
            @Override public void applySettings(UiValue.Obj value) { }
            @Override public int[] screenSize() { return new int[]{W, H}; }
            @Override public Inventory inventory() { return inv; }
            @Override public RuneScreenController runeScreen() { return controller; }
        };
    }
}
