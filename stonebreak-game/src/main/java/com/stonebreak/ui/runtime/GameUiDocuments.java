package com.stonebreak.ui.runtime;

import com.openmason.engine.format.omui.OmuiArchive;
import com.openmason.engine.format.sbui.SbuiArchive;
import com.openmason.engine.format.omui.OmuiReader;
import com.openmason.engine.ui.assets.export.ExportMode;
import com.openmason.engine.ui.assets.export.ExportPlanner;
import com.openmason.engine.ui.assets.export.UiExportService;
import com.openmason.engine.ui.assets.AssetSource;
import com.openmason.engine.ui.assets.HostCompatibility;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.openmason.engine.ui.runtime.UiRuntimeDiagnostic;
import com.openmason.engine.ui.runtime.binding.UiActivation;
import com.openmason.engine.ui.runtime.binding.UiActivationException;
import com.openmason.engine.ui.runtime.binding.UiConverters;
import com.openmason.engine.ui.data.UiHost;
import com.openmason.engine.format.omui.UiDiagnostic;
import com.openmason.engine.ui.runtime.input.UiInputGate;
import com.openmason.engine.ui.runtime.paint.ResolvedUiAssets;
import com.openmason.engine.ui.runtime.paint.UiDocumentView;
import com.openmason.engine.ui.runtime.paint.UiPaintHost;
import com.openmason.engine.ui.diag.UiBudgets;
import com.openmason.engine.ui.diag.UiFrameMonitor;
import com.openmason.engine.ui.hosting.UiDocuments;
import com.openmason.engine.ui.script.UiScriptOptions;
import com.openmason.engine.ui.script.UiScriptRuntime;
import com.openmason.engine.ui.script.UiScriptServices;
import com.stonebreak.rendering.UI.masonryUI.textures.MTextureRegistry;
import com.stonebreak.ui.runtime.screens.ShippedDocuments;
import com.stonebreak.ui.runtime.screens.UiLayer;
import io.github.humbleui.skija.Typeface;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Hosts OMUI/SBUI documents in the game window (#287) on the engine's {@link UiDocuments} (#381:
 * the runtime context, asset resolution and painter the editor preview uses too), with the
 * game's own parts: its packaged assets, texture cache ({@link MTextureRegistry}), host, input
 * stack, shipped screens and budget monitor.
 *
 * <p>Screens migrate onto this in #297 onward through
 * {@link com.stonebreak.ui.runtime.screens.DocumentScreenHost}, which opens shipped exports with
 * {@link #openScreen} ({@link #openBound}: activation, asset and input gates). The
 * {@link DevDocumentOverlay} shows any document over every game state for comparison with the
 * editor preview.
 */
public final class GameUiDocuments {

    private GameUiDocuments() {
    }

    /** A view of an exported screen, resolving shared rows through the packaged root and {@code packs}. */
    public static UiDocumentView open(SbuiArchive sbui, Map<String, Path> packs, Supplier<Typeface> typeface,
                                      Map<String, UiPaintHost.UiDrawProvider> providers) throws IOException {
        return UiDocuments.open(sbui, GameUiAssets.sources(packs), MTextureRegistry.cache(), typeface, providers);
    }

    /** A view of an authoring document (dev and tests): embedded rows plus the packaged root. */
    public static UiDocumentView open(OmuiArchive omui, Supplier<Typeface> typeface,
                                      Map<String, UiPaintHost.UiDrawProvider> providers) throws IOException {
        return UiDocuments.open(omui, GameUiAssets.sources(Map.of()), MTextureRegistry.cache(), typeface, providers);
    }

    /**
     * A view of an authoring document whose shared rows resolve through {@code projectSources}
     * first (the UI editor's project, #293), then the packaged root.
     */
    public static UiDocumentView open(OmuiArchive omui, List<AssetSource> projectSources, Supplier<Typeface> typeface,
                                      Map<String, UiPaintHost.UiDrawProvider> providers) throws IOException {
        List<AssetSource> sources = UiDocuments.withFallback(projectSources, GameUiAssets.sources(Map.of()));
        return UiDocuments.open(omui, sources, MTextureRegistry.cache(), typeface, providers);
    }

    /** Reads {@code .sbui} or {@code .omui} from disk. */
    public static UiDocumentView open(Path file, Supplier<Typeface> typeface) throws IOException {
        return open(read(file), typeface, GameUiProviders.all());
    }

    /** The editable tree of a {@code .sbui} (its embedded source) or {@code .omui} file. */
    public static OmuiArchive read(Path file) throws IOException {
        return UiDocuments.read(file);
    }

    /**
     * The input part of a migration gate (#288): needs of the running document (components
     * included) in {@code locale} that the game window lacks ({@link GameUiInput#CAPABILITIES}).
     * Each is also recorded as an {@code INPUT_GATE_BLOCKED} diagnostic on the instance.
     */
    public static List<UiInputGate.Block> inputGate(UiDocumentView view, Locale locale) {
        List<UiInputGate.Block> blocks = UiInputGate.check(view.instance(), locale, GameUiInput.CAPABILITIES);
        for (UiInputGate.Block b : blocks) {
            view.instance().reportDiagnostic(UiRuntimeDiagnostic.error(UiRuntimeDiagnostic.Code.INPUT_GATE_BLOCKED,
                b.nodeId(), b.reason()));
        }
        return blocks;
    }

    /**
     * Refuses a migrated screen whose input needs the game cannot meet: the legacy screen stays
     * in place instead of the document running with input quietly missing.
     *
     * @throws IllegalStateException listing every unmet need
     */
    public static void requireInputGate(UiDocumentView view, Locale locale) {
        List<UiInputGate.Block> blocks = inputGate(view, locale);
        if (!blocks.isEmpty()) {
            throw new IllegalStateException("UI document " + view.instance().document().manifest().documentId()
                + " is blocked by its input gate: " + blocks.stream().map(UiInputGate.Block::reason).toList());
        }
    }

    // ── host bindings (#289) ────────────────────────────────────────────────

    /**
     * Opens an exported screen bound to {@code host} in the {@link UiLayer#SCREEN} layer. See
     * {@link #openBound(SbuiArchive, Map, Supplier, Map, UiHost, UiConverters, UiScriptServices, UiLayer)}.
     */
    public static UiDocumentView openBound(SbuiArchive sbui, Map<String, Path> packs, Supplier<Typeface> typeface,
                                           Map<String, UiPaintHost.UiDrawProvider> providers, UiHost host,
                                           UiConverters converters, UiScriptServices services) throws IOException {
        return openBound(sbui, packs, typeface, providers, host, converters, services, UiLayer.SCREEN);
    }

    /**
     * Opens an exported screen bound to {@code host}: the production path every migrated screen
     * takes (#297 onward, C9). The screen is refused, before anything runs, when
     * <ul>
     *   <li>its activation gate fails: a required host contract, provider, feature or data root
     *       the host lacks ({@link UiActivation});</li>
     *   <li>a required dependency does not resolve, or the export does not fit the game's host
     *       profile ({@link HostCompatibility}): no blank textures at runtime;</li>
     *   <li>its input gate fails: an input need the game window cannot meet ({@link #requireInputGate}).</li>
     * </ul>
     * The caller keeps the legacy screen instead of showing a broken one. Its Lua code-behind (#292)
     * and behavior graphs (#291, from the SBUI's {@code derived/} Lua while it is current) are loaded
     * and opened, and the view joins the game window's input stack ({@link GameUiInput}) in
     * {@code layer}; close it with {@link #close}. {@code view.frame(dt)} drives it per frame.
     *
     * @param converters Java converters for names no script declares, or null
     * @throws UiActivationException listing every unmet activation or asset need
     * @throws IllegalStateException when the input gate blocks the screen
     * @throws com.openmason.engine.ui.cenda.CendaLuaUnavailableException when the screen has
     *         code-behind and the Lua host cannot load
     */
    public static UiDocumentView openBound(SbuiArchive sbui, Map<String, Path> packs, Supplier<Typeface> typeface,
                                           Map<String, UiPaintHost.UiDrawProvider> providers, UiHost host,
                                           UiConverters converters, UiScriptServices services, UiLayer layer)
            throws IOException {
        return openBound(sbui, packs, typeface, providers, host, converters, services, layer, false);
    }

    /**
     * As above; {@code firstParty} marks a screen the game itself ships ({@link #readScreen}): its
     * {@code derived/} graph Lua was compiled by the game's own import and is trusted. Documents from
     * anywhere else have their graphs compiled at load (#292 review).
     */
    static UiDocumentView openBound(SbuiArchive sbui, Map<String, Path> packs, Supplier<Typeface> typeface,
                                    Map<String, UiPaintHost.UiDrawProvider> providers, UiHost host,
                                    UiConverters converters, UiScriptServices services, UiLayer layer,
                                    boolean firstParty) throws IOException {
        List<AssetSource> sources = GameUiAssets.sources(packs);
        ResolvedUiAssets assets = activate(sbui, sources, host);
        UiDocumentView view = UiDocuments.view(sbui.source(), assets, typeface, providers);
        try {
            requireInputGate(view, Locale.getDefault());
            UiScriptOptions options = budgets(view, layer).scriptOptions();
            scripts(view, host, converters, services, firstParty ? options.withTrustedDerivedGraphs(true) : options);
            GameUiInput.get().open(view, layer);
            OPEN_ASSETS.put(view, assets);
            return view;
        } catch (RuntimeException e) {
            view.close();
            throw e;
        }
    }

    /** The assets of {@code sbui}, once {@code host} is known to offer everything the screen needs. */
    private static ResolvedUiAssets activate(SbuiArchive sbui, List<AssetSource> sources, UiHost host) {
        ResolvedUiAssets assets = UiDocuments.exportAssets(sbui, sources, MTextureRegistry.cache()); // + graph Lua (#291)
        UiActivation.require(sbui, assets, host);
        requireAssets(sbui, host, sources);
        List<UiDiagnostic> unresolved = assets.check().stream().filter(UiDiagnostic::isError).toList();
        if (!unresolved.isEmpty()) { // resolution through the runtime's own tables (fallbacks, hashes)
            throw new UiActivationException(sbui.source().manifest().documentId(), unresolved);
        }
        return assets;
    }

    /** What each open view reads its assets through, for {@link #reloadOpen}. */
    private static final Map<UiDocumentView, ResolvedUiAssets> OPEN_ASSETS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Hot reload: every open screen of {@code ids} becomes its new version in place. Elements keep their state by
     * key and code-behind keeps its globals; a version the game cannot run is logged and the old one stays.
     */
    public static void reloadOpen(java.util.Collection<String> ids) {
        java.util.Set<String> before = drawnTextures();
        com.stonebreak.ui.runtime.screens.DocumentScreenHost.ifCreated().ifPresent(host -> host.screens().forEach(s -> {
            UiDocumentView view = s.view();
            ResolvedUiAssets assets = view == null ? null : OPEN_ASSETS.get(view);
            if (assets != null && ids.contains(s.id())) reload(s.id(), view, assets);
        }));
        before.removeAll(drawnTextures());
        OPEN_ASSETS.values().stream().findAny().ifPresent(any -> any.forget(before)); // one cache for all
    }

    private static java.util.Set<String> drawnTextures() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        synchronized (OPEN_ASSETS) {
            OPEN_ASSETS.values().forEach(a -> keys.addAll(a.textureKeys()));
        }
        return keys;
    }

    private static void reload(String id, UiDocumentView view, ResolvedUiAssets assets) {
        try {
            SbuiArchive sbui = readScreen(id);
            activate(sbui, GameUiAssets.sources(Map.of()), GameUiHost.get().host());
            assets.replace(sbui);
            assets.check();
            view.instance().reload(sbui.source());
            var scripts = com.openmason.engine.ui.script.UiScripts.of(view);
            if (scripts != null) scripts.reload();
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Screen {} could not take its new version", id, e);
        }
    }

    /**
     * Refuses an export whose required dependencies do not resolve here or that does not fit the
     * host's profile: a missing texture would otherwise draw nothing, silently (#285 review).
     */
    static void requireAssets(SbuiArchive sbui, UiHost host, List<AssetSource> sources) {
        HostCompatibility compat = HostCompatibility.check(sbui, host.profile(), sources);
        if (!compat.runnable()) {
            List<UiDiagnostic> all = new java.util.ArrayList<>(compat.host());
            all.addAll(compat.assets());
            throw new UiActivationException(sbui.source().manifest().documentId(), all);
        }
    }

    /** Takes {@code view} out of the input stack and closes it (scripts, bindings and monitor with it). */
    public static void close(UiDocumentView view) {
        OPEN_ASSETS.remove(view);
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
        UiDocumentView view = openBound(readScreen(id), Map.of(), typeface, GameUiProviders.all(),
            GameUiHost.get().host(), null, services, layer, true);
        monitor(view, id, layer);
        return view;
    }

    /**
     * The runtime budgets of {@code view} in {@code layer}: HUD-layer documents run every gameplay
     * frame and get the tighter {@link UiBudgets#HUD} (#296 review).
     */
    static UiBudgets budgets(UiDocumentView view, UiLayer layer) {
        return UiBudgets.forDocument(view.instance().document(), layer == UiLayer.HUD);
    }

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(GameUiDocuments.class);

    /**
     * Screen {@code id} imported for the runtime: its source document read from the UI content root and run
     * through the editor's own export ({@link UiExportService}, shared mode, against the game's packaged content),
     * the way Unity imports a source asset. The result is byte-identical to what the editor's export would have
     * shipped (proved for every screen when screens moved to source, 2026-12-03): the requirement union over
     * components, the resolution table and compiled graph Lua. Imported once per id.
     *
     * @throws java.io.FileNotFoundException when the game ships no such screen
     * @throws com.openmason.engine.format.omui.UiFormatException when the source is invalid, declares another
     *                                                            id, or its import is blocked
     */
    public static SbuiArchive readScreen(String id) throws IOException {
        return GameAssets.screen(id);
    }

    /** {@link #readScreen}'s import, reading everything the screen is made of through {@code resources}. */
    public static SbuiArchive importScreen(String id, com.openmason.engine.assets.AssetSource.Opener resources)
            throws IOException {
        String path = ShippedDocuments.resourcePath(id);
        byte[] bytes;
        try (java.io.InputStream in = resources.open("/" + path)) {
            if (in == null) {
                throw new java.io.FileNotFoundException("no shipped UI document " + path);
            }
            bytes = in.readAllBytes();
        }
        OmuiArchive source = OmuiReader.read(bytes).archive();
        String declared = source.manifest().documentId();
        if (!ShippedDocuments.documentId(id).equals(declared)) {
            com.openmason.engine.format.omui.UiDiagnostics d = new com.openmason.engine.format.omui.UiDiagnostics();
            d.error(UiDiagnostic.Code.INCONSISTENT_MANIFEST, "manifest.json", "/documentId",
                path + " declares " + declared + ", expected " + ShippedDocuments.documentId(id));
            throw new com.openmason.engine.format.omui.UiFormatException("Screen " + id + " has the wrong id", d.list());
        }
        UiExportService.Result r = UiExportService.export(source, List.of(GameUiAssets.packaged(resources)),
            ExportPlanner.Request.of(ExportMode.SHARED), null);
        for (UiDiagnostic d : r.diagnostics()) {
            if (d.severity() == UiDiagnostic.Severity.WARNING || d.isError()) {
                LOGGER.warn("UI screen {}: {}", id, d.message());
            }
        }
        return r.sbui();
    }

    /**
     * Connects an open view to {@code host}: bindings, Lua/graph host calls and their lifetime go
     * through one scope that closes with the view. The game passes {@link GameUiHost}; the editor
     * preview a {@code FixtureHost}. Prefer {@link #scripts}, which also runs code-behind.
     */
    public static UiDocumentView bind(UiDocumentView view, UiHost host, UiConverters converters) {
        return UiDocuments.bind(view, host, converters);
    }

    /**
     * Binds {@code view} to {@code host} (when given) and runs its Lua code-behind (#292): the
     * scripts' converters come first, then {@code fallback}. The runtime closes with the view.
     */
    public static UiScriptRuntime scripts(UiDocumentView view, UiHost host, UiConverters fallback,
                                          UiScriptServices services) {
        // Hard limits from the document's budgets (#296): 4 MiB / 50 ms, 32 MiB for Canvas minigames
        return UiDocuments.scripts(view, host, fallback, services);
    }

    /**
     * Attaches the runtime budget monitor (#296) to {@code view} and lists it under {@code name}
     * in the F3 overlay's UI card; overruns are logged. Call after {@link #scripts} so the first
     * frame is not charged with loading the code-behind. It closes with the view.
     */
    public static UiFrameMonitor monitor(UiDocumentView view, String name) {
        return monitor(view, name, UiLayer.OVERLAY);
    }

    /** As {@link #monitor(UiDocumentView, String)} with the budgets of {@code layer} (HUD: every gameplay frame). */
    public static UiFrameMonitor monitor(UiDocumentView view, String name, UiLayer layer) {
        UiFrameMonitor m = UiFrameMonitor.attach(view, budgets(view, layer));
        GameUiDiagnostics.register(name, m);
        return m;
    }

    /**
     * As {@link #scripts(UiDocumentView, UiHost, UiConverters, UiScriptServices)} with explicit
     * options: the editor preview passes {@code withGraphDebug(true)} so graphs (#291) compile
     * with trace calls for its highlighting, watches and breakpoints. The game never does.
     */
    public static UiScriptRuntime scripts(UiDocumentView view, UiHost host, UiConverters fallback,
                                          UiScriptServices services, UiScriptOptions options) {
        return UiDocuments.scripts(view, host, fallback, services, options);
    }

    /** Activation findings of an already open view's document against {@code host} (dev overlay, preview). */
    public static List<UiDiagnostic> activationGate(UiDocumentView view, UiHost host) {
        return UiDocuments.activationGate(view, host);
    }

    /**
     * Re-reads {@code file} into {@code view}, keeping instance state of surviving elements, then
     * hot-swaps its code-behind (a module that no longer compiles keeps the previous version).
     */
    public static UiDocumentInstance.ReloadReport reload(UiDocumentView view, Path file) throws IOException {
        return UiDocuments.reload(view, file);
    }

    /**
     * One host frame of a document (#295): the {@code game} clock advances only while gameplay
     * runs, so clips on it freeze under the pause menu, while the UI clock (and with it every
     * transition, tween and UI clip) always advances by the unscaled frame time {@code dt}.
     *
     * @param gameRunning false while gameplay is paused or not in a world
     */
    public static void frame(UiDocumentView view, double dt, boolean gameRunning) {
        frame(view, dt, gameRunning ? dt : 0);
    }

    /**
     * One host frame with separate clocks: {@code uiDt} for the {@code ui} clock and scripts,
     * {@code gameDt} (simulation time stepped this frame, {@link UiFrameClock#gameDt()}) for the
     * {@code game} clock.
     */
    public static void frame(UiDocumentView view, double uiDt, double gameDt) {
        UiDocuments.frame(view, uiDt, gameDt);
    }

    /** True while gameplay advances (in a world and not paused): what {@link #frame}'s game clock follows. */
    public static boolean gameRunning() {
        Game game = Game.getInstance();
        return game != null && game.getState() == GameState.PLAYING && !game.isPaused();
    }

    /**
     * Paints {@code view} as one Masonry frame over whatever is on screen: layout, then the draw
     * providers' GL phase (item icons, model previews render into their textures) outside the
     * Skia frame, then the paint inside it.
     *
     * <p>UI space is framebuffer pixels: {@code width}/{@code height} are the framebuffer size
     * (engine {@code Window.width()}, from {@code glfwGetFramebufferSize}) and pointer input arrives in
     * the same space ({@code Window.toUiX}), so layout and hit-testing agree on HiDPI
     * displays. The pixel ratio stays 1, as for every legacy Skija screen: the player's UI scale
     * setting is the only magnification, so documents match the legacy screens they replace.
     *
     * @param masonry a per-view Masonry handle on the game backend
     */
    public static void render(UiDocumentView view, MasonryUI masonry, int width, int height, float uiScale) {
        UiDocuments.render(view, masonry, width, height, uiScale);
    }
}
