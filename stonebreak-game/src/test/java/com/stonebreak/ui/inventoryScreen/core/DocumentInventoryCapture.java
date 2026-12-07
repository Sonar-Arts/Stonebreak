package com.stonebreak.ui.inventoryScreen.core;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.format.sbui.SbuiArchive;
import com.openmason.engine.ui.fidelity.FidelityCase;
import com.openmason.engine.ui.fidelity.MigrationGate;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiRect;
import com.openmason.engine.ui.runtime.paint.UiDocumentView;
import com.stonebreak.items.Inventory;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.ui.fidelity.UiRaster;
import com.stonebreak.ui.inventoryScreen.handlers.ContainerSlotInput;
import com.stonebreak.ui.runtime.GameUiDocuments;
import com.stonebreak.ui.runtime.GameUiHost;
import com.stonebreak.ui.runtime.GameUiScriptServices;
import com.stonebreak.ui.runtime.contracts.SettingsContract;
import com.stonebreak.ui.runtime.providers.GameDrawProviders;
import com.stonebreak.ui.runtime.screens.ContainerDocument;
import com.stonebreak.ui.runtime.screens.UiLayer;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The candidate side of the inventory screen's fidelity gate (#300): the shipped export
 * {@code screens/inventory.omui}, opened as the game opens it ({@code GameUiDocuments.openBound}
 * against a {@link GameUiHost} whose open container is a real {@link InventoryInputManager} over an
 * {@link InventoryFixtures} player and whose character is that player's, Lua code-behind running, the
 * game's draw providers) and painted on a {@link UiRaster} stage.
 *
 * <p>Rects are named as in {@link InventoryFixtures#rects}. Not a test class.
 */
public final class DocumentInventoryCapture implements MigrationGate.Renderer {

    private final SbuiArchive shipped;
    private final boolean oracleRects;

    public DocumentInventoryCapture(SbuiArchive shipped) {
        this(shipped, false);
    }

    private DocumentInventoryCapture(SbuiArchive shipped, boolean oracleRects) {
        this.shipped = shipped;
        this.oracleRects = oracleRects;
    }

    /**
     * Re-freezing the reference after an intended visual change (the Daedalus tab strip): the document's pixels with
     * {@link InventoryFixtures#rects}' legacy-formula geometry, an oracle independent of the document.
     */
    public static DocumentInventoryCapture reference() throws java.io.IOException {
        return new DocumentInventoryCapture(GameUiDocuments.readScreen(InventoryScreen.DOCUMENT_ID), true);
    }

    /** What the game ships ({@code GameUiDocuments.readScreen("inventory")}). */
    public static DocumentInventoryCapture shipped() throws java.io.IOException {
        return new DocumentInventoryCapture(GameUiDocuments.readScreen(InventoryScreen.DOCUMENT_ID));
    }

    /** The document open on a raster stage, bound to a game host whose open container is a real inventory screen. */
    public static final class Stage implements AutoCloseable {
        public final UiRaster raster;
        public final InventoryFixtures.Player3 player;
        public final InventoryInputManager input;
        public final GameUiHost host;
        public final List<String> requests = new ArrayList<>();
        final GameDrawProviders providers;
        public final UiDocumentView view;
        final MasonryUI masonry;
        final float scale;

        public Stage(SbuiArchive sbui, int w, int h, float scale, InventoryFixtures.Player3 player) throws Exception {
            raster = new UiRaster(w, h, scale);
            this.scale = scale;
            this.player = player;
            input = InventoryFixtures.input(player);
            host = new GameUiHost(services(input, player, w, h, requests), MultiplayerSession.Mode.SINGLEPLAYER);
            providers = new GameDrawProviders(null, raster.backend()::getMinecraftTypeface);
            // the paper doll's 3D figure is GL: the raster stage stands it in, as the character sheet's does
            Map<String, com.openmason.engine.ui.runtime.paint.UiPaintHost.UiDrawProvider> drawn =
                new java.util.HashMap<>(providers.providers());
            drawn.put(com.stonebreak.ui.runtime.providers.EntityPreviewProvider.ID,
                com.stonebreak.ui.fidelity.DocumentStage.NO_GL);
            view = GameUiDocuments.openBound(sbui, Map.of(), raster.backend()::getMinecraftTypeface,
                drawn, host.host(), null, new GameUiScriptServices(null), UiLayer.SCREEN);
            view.input().setSettings(ContainerDocument.SETTINGS);
            masonry = new MasonryUI(raster.backend());
            settle();
        }

        /** Scripts, bindings and layout caught up (the game's frame, minus painting). */
        public void settle() {
            for (int i = 0; i < 4; i++) {
                host.drain();
                GameUiDocuments.frame(view, 0.016, 0);
                view.layout(raster.width, raster.height, scale, 1f);
            }
        }

        public void paint() {
            GameUiDocuments.render(view, masonry, raster.width, raster.height, scale);
        }

        public UiElement q(String selector) {
            return view.instance().q(selector);
        }

        /** The element of a legacy-oracle name: craftN, output, mainN, hotN, tabN, equipN, statusN, a button, panel. */
        public UiElement element(String name) {
            if (name.equals("str")) {
                return q("#str");
            }
            if (name.startsWith("craftall")) {
                return q("#craftall");
            }
            if (name.startsWith("craft")) {
                return view.instance().qAll("#craft .grid-slot").get(Integer.parseInt(name.substring(5)));
            }
            if (name.startsWith("main")) {
                return view.instance().qAll("#main .grid-slot").get(Integer.parseInt(name.substring(4)));
            }
            if (name.startsWith("hot")) {
                return view.instance().qAll("#hotbar .grid-slot").get(Integer.parseInt(name.substring(3)));
            }
            return q("#" + name);
        }

        public float[] centre(String name) {
            UiRect r = element(name).rect();
            return new float[]{r.x() + r.width() / 2f, r.y() + r.height() / 2f};
        }

        /** The parity scripts' targets: {@code outside} (5,5), {@code panel} (just inside its corner), else a centre. */
        public float[] centreOrPoint(String name) {
            return switch (name) {
                case "outside" -> new float[]{5, 5};
                case "panel" -> {
                    UiRect r = q("#panel").rect();
                    yield new float[]{r.x() + 1, r.y() + 1};
                }
                default -> centre(name);
            };
        }

        /** A whole press and release of {@code button} at a point. */
        public void click(float x, float y, int button, int mods) {
            view.input().pointerMove(x, y);
            view.input().pointerDown(x, y, button, mods);
            view.input().pointerUp(x, y, button, mods);
            settle();
        }

        @Override
        public void close() {
            try {
                masonry.dispose();
                GameUiDocuments.close(view);
                providers.close();
            } finally {
                raster.close();
            }
        }
    }

    static GameUiHost.Services services(ContainerSlotInput screen, InventoryFixtures.Player3 p, int w, int h,
                                        List<String> requests) {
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
            @Override public ContainerSlotInput openContainer() { return screen; }
            @Override public int[] screenSize() { return new int[]{w, h}; }
            @Override public Inventory inventory() { return p.inventory(); }
            @Override public com.stonebreak.player.CharacterStats characterStats() { return p.stats(); }
            @Override public String openRecipeBook() {
                requests.add("recipes");
                return null;
            }
            @Override public String inventoryTab(String tab) {
                requests.add("tab:" + tab);
                return null;
            }
            // the Character tab's attribute arrows: the game's rule on the fixture's stats; refunds are recorded
            @Override public String pressAbility(int index, int delta) {
                if (delta > 0) {
                    p.stats().incrementAbilityScore(index);
                } else {
                    p.stats().refundSessionAbilityPoint(index, baseline);
                }
                return null;
            }
            @Override public String refundAbility(int index) {
                requests.add("refund:" + index);
                return null;
            }
            // Confirm: pending while the stats differ from the baseline the stage opened (or last confirmed) with
            private com.stonebreak.player.CharacterStats.RpgSnapshot baseline = p.stats().snapshotRpgState();
            @Override public int[] confirmedAbilityScores() {
                return baseline.abilityScores();
            }
            @Override public boolean progressionPending() {
                return p.stats().hasChangedSince(baseline);
            }
            @Override public String confirmProgression() {
                baseline = p.stats().snapshotRpgState();
                requests.add("confirm");
                return null;
            }
        };
    }

    @Override
    public MigrationGate.Capture render(FidelityCase c) {
        int w = c.viewport().width();
        int h = c.viewport().height();
        String hover = InventoryFixtures.hover(c.variant());
        try (Stage stage = new Stage(shipped, w, h, c.viewport().uiScale(),
                InventoryFixtures.player(InventoryFixtures.content(c.variant())))) {
            if (!hover.isEmpty()) {
                float[] at = stage.centre(hover);
                stage.view.input().pointerMove(at[0], at[1]);
                stage.settle();
            }
            stage.paint();
            return new MigrationGate.Capture(stage.raster.capture(), oracleRects
                ? InventoryFixtures.rects(w, h, !stage.input.getCraftingManager().getCraftingOutputSlot().isEmpty())
                : rects(stage));
        } catch (Exception e) {
            throw new IllegalStateException("could not capture the inventory document for " + c.id(), e);
        }
    }

    /** Rects named as in {@link InventoryFixtures#rects}; {@code craftall} only while it shows. */
    static Map<String, float[]> rects(Stage stage) {
        Map<String, float[]> out = new LinkedHashMap<>();
        put(out, "panel", stage.q("#panel"));
        for (int i = 0; i < 2; i++) {
            put(out, "tab" + i, stage.q("#tab" + i));
        }
        for (int i = 0; i < 4; i++) {
            put(out, "craft" + i, stage.element("craft" + i));
        }
        put(out, "output", stage.q("#output"));
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            put(out, "main" + i, stage.element("main" + i));
        }
        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            put(out, "hot" + i, stage.element("hot" + i));
        }
        put(out, "recipes", stage.q("#recipes"));
        put(out, "sort", stage.q("#sort"));
        if (!stage.input.getCraftingManager().getCraftingOutputSlot().isEmpty()) {
            put(out, "craftall", stage.q("#craftall"));
        }
        for (int i = 0; i < 10; i++) {
            put(out, "equip" + i, stage.q("#equip" + i));
        }
        for (int i = 0; i < 6; i++) {
            put(out, "status" + i, stage.q("#status" + i));
        }
        return out;
    }

    private static void put(Map<String, float[]> out, String name, UiElement el) {
        if (el != null) {
            UiRect r = el.rect();
            out.put(name, new float[]{r.x(), r.y(), r.width(), r.height()});
        }
    }
}
