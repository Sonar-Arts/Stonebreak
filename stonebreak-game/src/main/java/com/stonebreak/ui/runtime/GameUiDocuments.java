package com.stonebreak.ui.runtime;

import com.openmason.engine.assets.AssetSource;
import com.openmason.engine.ui.data.UiHost;
import com.openmason.engine.ui.diag.UiFrameMonitor;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.paint.Typeface;
import com.openmason.engine.ui.runtime.UiDocument;
import com.openmason.engine.ui.runtime.UiDocumentView;
import com.openmason.engine.ui.runtime.UiDocuments;
import com.openmason.engine.ui.runtime.UiDrawProvider;
import com.openmason.engine.ui.runtime.UiFinding;
import com.openmason.engine.ui.runtime.UiRuntimeDiagnostic;
import com.openmason.engine.ui.runtime.input.UiInputGate;
import com.openmason.engine.ui.script.UiScriptRuntime;
import com.openmason.engine.ui.script.UiScriptServices;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.ui.runtime.screens.DocumentScreenHost;
import com.stonebreak.ui.runtime.screens.ShippedDocuments;
import com.stonebreak.ui.runtime.screens.UiLayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Opens UI documents in the game window, on the engine's {@link UiDocuments} with the game's own parts: its packaged
 * content ({@link GameUiAssets#CONTENT}), host, input stack, shipped screens and budget monitor.
 *
 * <p>Screens open through {@link DocumentScreenHost} with {@link #openScreen} ({@link #openBound}: activation, asset
 * and input gates). The {@link DevDocumentOverlay} shows any document over every game state.
 */
public final class GameUiDocuments {

    private static final Logger LOGGER = LoggerFactory.getLogger(GameUiDocuments.class);

    private GameUiDocuments() {
    }

    /** A view of a document that is not checked against the host first (the dev overlay). */
    static UiDocumentView open(UiDocument document, Supplier<Typeface> typeface) {
        return UiDocuments.open(document, UiDocuments.Options.of(typeface, GameUiProviders.all()));
    }

    /**
     * What the running document (components included) needs of its input in {@code locale} that the game window lacks
     * ({@link GameUiInput#CAPABILITIES}). Each is also recorded as an {@code INPUT_GATE_BLOCKED} diagnostic on the
     * instance.
     */
    static List<UiInputGate.Block> inputGate(UiDocumentView view, Locale locale) {
        List<UiInputGate.Block> blocks = UiInputGate.check(view.instance(), locale, GameUiInput.CAPABILITIES);
        for (UiInputGate.Block b : blocks) {
            view.instance().reportDiagnostic(UiRuntimeDiagnostic.error(UiRuntimeDiagnostic.Code.INPUT_GATE_BLOCKED,
                b.nodeId(), b.reason()));
        }
        return blocks;
    }

    /**
     * Refuses a screen whose input needs the game cannot meet: it never runs with input quietly missing.
     *
     * @throws IllegalStateException listing every unmet need
     */
    static void requireInputGate(UiDocument document, UiDocumentView view, Locale locale) {
        List<UiInputGate.Block> blocks = inputGate(view, locale);
        if (!blocks.isEmpty()) {
            throw new IllegalStateException("UI document " + document.id() + " is blocked by its input gate: "
                + blocks.stream().map(UiInputGate.Block::reason).toList());
        }
    }

    /**
     * Opens {@code document} bound to {@code host}: the path every screen takes. It is refused, before anything runs,
     * when
     * <ul>
     *   <li>the host lacks a contract, provider, feature or data root it requires, or a required asset does not
     *       resolve: no blank textures at runtime;</li>
     *   <li>its input gate fails: an input need the game window cannot meet ({@link #requireInputGate}).</li>
     * </ul>
     * Its Lua code-behind and behavior graphs are loaded and opened, and the view joins the game window's input stack
     * ({@link GameUiInput}) in {@code layer}; close it with {@link #close}. {@code view.frame(dt)} drives it per frame.
     *
     * @throws com.openmason.engine.ui.runtime.UiActivationException listing every unmet activation or asset need
     * @throws IllegalStateException when the input gate blocks the screen
     */
    public static UiDocumentView openBound(UiDocument document, Supplier<Typeface> typeface,
                                           Map<String, UiDrawProvider> providers, UiHost host,
                                           UiScriptServices services, UiLayer layer) {
        return openBound(document, typeface, providers, host, services, layer, false);
    }

    /**
     * As above; {@code firstParty} marks a screen the game itself ships ({@link #readScreen}): the graph Lua its own
     * import compiled is trusted. Documents from anywhere else have their graphs compiled at load.
     */
    private static UiDocumentView openBound(UiDocument document, Supplier<Typeface> typeface,
                                            Map<String, UiDrawProvider> providers, UiHost host,
                                            UiScriptServices services, UiLayer layer, boolean firstParty) {
        // HUD-layer documents run every gameplay frame and get the tighter budgets for that.
        UiDocumentView view = UiDocuments.open(document, UiDocuments.Options.of(typeface, providers).requiring(host)
            .withHud(layer == UiLayer.HUD).withTrustedGraphs(firstParty));
        try {
            requireInputGate(document, view, Locale.getDefault());
            scripts(view, host, services);
            GameUiInput.get().open(view, layer);
            return view;
        } catch (RuntimeException e) {
            view.close();
            throw e;
        }
    }

    /**
     * Hot reload: every open screen of {@code ids} becomes its new version in place. Elements keep their state by
     * key and code-behind keeps its globals; a version the game cannot run is logged and the old one stays.
     */
    public static void reloadOpen(Collection<String> ids) {
        DocumentScreenHost.ifCreated().ifPresent(host -> host.screens().forEach(s -> {
            if (s.view() != null && ids.contains(s.id())) {
                reload(s.id(), s.view());
            }
        }));
    }

    private static void reload(String id, UiDocumentView view) {
        try {
            view.instance().replace(readScreen(id), GameUiHost.get().host());
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Screen {} could not take its new version", id, e);
        }
    }

    /** Takes {@code view} out of the input stack and closes it (scripts, bindings and monitor with it). */
    public static void close(UiDocumentView view) {
        GameUiDiagnostics.closing(view.instance());
        GameUiInput.get().close(view);
        view.close();
    }

    /**
     * Opens the shipped screen {@code id} (its source {@code screens/<id>.omui} in the UI content root,
     * {@link ShippedDocuments}) bound to the game's host through {@link #openBound}.
     *
     * @throws java.io.FileNotFoundException when the game ships no such screen
     */
    public static UiDocumentView openScreen(String id, Supplier<Typeface> typeface, UiScriptServices services,
                                            UiLayer layer) throws IOException {
        UiDocumentView view = openBound(readScreen(id), typeface, GameUiProviders.all(), GameUiHost.get().host(),
            services, layer, true);
        monitor(view, id);
        return view;
    }

    /**
     * Screen {@code id} imported for the runtime: its source document run through the editor's own export against the
     * game's packaged content, the way Unity imports a source asset. Imported once per id, and again when one of its
     * files changes (hot reload).
     *
     * @throws java.io.FileNotFoundException when the game ships no such screen
     * @throws com.openmason.engine.ui.runtime.UiFormatException when the source is invalid, declares another id, or
     *                                                           its import is blocked
     */
    public static UiDocument readScreen(String id) throws IOException {
        return GameAssets.screen(id);
    }

    /** {@link #readScreen}'s import, reading everything the screen is made of through {@code resources}. */
    public static UiDocument importScreen(String id, AssetSource.Opener resources) throws IOException {
        UiDocument screen = UiDocument.screen(GameUiAssets.CONTENT, id, ShippedDocuments.resourcePath(id),
            ShippedDocuments.documentId(id), GameUiAssets.reader(resources));
        for (UiFinding f : screen.findings()) {
            if (f.severity() == UiFinding.Severity.WARNING || f.isError()) {
                LOGGER.warn("UI screen {}: {}", id, f.message());
            }
        }
        return screen;
    }

    /**
     * Binds {@code view} to {@code host} and runs its Lua code-behind within the document's budgets. It closes with
     * the view.
     */
    static UiScriptRuntime scripts(UiDocumentView view, UiHost host, UiScriptServices services) {
        return UiDocuments.scripts(view, host, services, null);
    }

    /**
     * Measures {@code view} against its runtime budgets from now on and lists it under {@code name} in the F3 overlay's
     * UI card; overruns are logged. Call after {@link #scripts} so the first frame is not charged with loading the
     * code-behind. It closes with the view.
     */
    static void monitor(UiDocumentView view, String name) {
        GameUiDiagnostics.register(name, UiFrameMonitor.attach(view.instance()));
    }

    /**
     * One host frame with separate clocks: {@code uiDt} for the {@code ui} clock and scripts,
     * {@code gameDt} (simulation time stepped this frame, {@link UiFrameClock#gameDt()}) for the
     * {@code game} clock.
     */
    public static void frame(UiDocumentView view, double uiDt, double gameDt) {
        UiDocuments.frame(view, uiDt, gameDt);
    }

    /**
     * Paints {@code view} as one Masonry frame over whatever is on screen: layout, then the draw
     * providers' GL phase (item icons, model previews render into their textures) outside the
     * Skia frame, then the paint inside it.
     *
     * <p>UI space is framebuffer pixels: {@code width}/{@code height} are the framebuffer size
     * (engine {@code Window.width()}, the framebuffer's) and pointer input arrives in
     * the same space ({@code Window.toUiX}), so layout and hit-testing agree on HiDPI
     * displays. The pixel ratio stays 1: the player's UI scale setting is the only magnification.
     *
     * @param masonry a per-view Masonry handle on the game backend
     */
    public static void render(UiDocumentView view, MasonryUI masonry, int width, int height, float uiScale) {
        UiDocuments.render(view, masonry, width, height, uiScale);
    }
}
