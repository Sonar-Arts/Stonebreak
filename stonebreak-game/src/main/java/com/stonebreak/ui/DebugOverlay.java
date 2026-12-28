package com.stonebreak.ui;

import com.stonebreak.core.Game;
import com.openmason.engine.rendering.debug.DebugDraw;
import com.stonebreak.rendering.models.entities.EntityRenderer;
import com.stonebreak.ui.debug.DebugCard;
import com.stonebreak.ui.debug.DebugDiagnostics;
import com.stonebreak.ui.debug.DebugInfoPanel;
import com.stonebreak.ui.debug.DebugPanel;
import com.stonebreak.ui.debug.FrameTimeHistory;
import com.stonebreak.ui.debug.GoblinWatchView;
import com.stonebreak.ui.debug.GpuInfoProbe;
import com.stonebreak.ui.debug.MobPathWireframeDrawer;
import com.stonebreak.ui.debug.PerceptionDebug;
import com.stonebreak.ui.debug.RamPanel;
import com.stonebreak.ui.debug.UiBudgetPanel;
import com.stonebreak.ui.debug.VramPanel;

import java.util.ArrayList;
import java.util.List;

/**
 * The F3 debug overlay coordinator: owns the visibility toggle, the frame-time history, the card
 * rebuild cadences and the {@code debug_overlay} document that shows them. The numbers come from
 * {@link DebugPanel}s, the entity wireframes from {@link MobPathWireframeDrawer}.
 *
 * <p><b>Goblin view.</b> While the goblin watch is on ({@code /goblins}, {@link GoblinWatchView}) the
 * overlay shows whatever F3 says: only the goblin cards the server sends, a compact frame readout
 * (FPS and frame time, no graph) and the goblins' wireframes and routes — every other card is hidden.
 *
 * <p>Frame times are recorded every frame, shown or not, so the graph already has history when F3
 * opens on a hitch. Cards are rebuilt on cadences (game state 20 Hz, machine resources 4 Hz) and the
 * frame readings at 30 Hz: reading MXBeans and the GPU every frame would cost more than it shows.
 */
public class DebugOverlay {
    private boolean visible = false;

    // Collaborators: diagnostics gathering, GPU queries, panel builders, wireframes.
    private final DebugDiagnostics diagnostics = new DebugDiagnostics();
    private final GpuInfoProbe gpuInfo = new GpuInfoProbe();
    private final DebugPanel ramPanel = new RamPanel();
    private final DebugPanel vramPanel = new VramPanel(gpuInfo);
    private final DebugPanel infoPanel = new DebugInfoPanel(diagnostics, gpuInfo);
    private final DebugPanel uiBudgetPanel = new UiBudgetPanel();
    private final MobPathWireframeDrawer wireframes = new MobPathWireframeDrawer();
    private final PerceptionDebug perception = new PerceptionDebug();
    private final FrameTimeHistory frames = new FrameTimeHistory();

    private static final long RESOURCE_INTERVAL_MS = 250L;
    private static final long INFO_INTERVAL_MS = 50L;
    private static final long FRAME_INTERVAL_MS = 33L;
    /** Frame times the graph plots (oldest first). */
    public static final int GRAPH_SAMPLES = 160;

    // 0 = never: wall-clock millis are far past every interval, so the first refresh builds everything.
    private long lastResourceMs;
    private long lastInfoMs;
    private long lastFrameMs;
    private List<DebugCard> resourceCards = List.of();
    private List<DebugCard> infoCards = List.of();
    private List<DebugCard> budgetCards = List.of();
    /** Whether the last snapshot was the goblin view, so a switch rebuilds everything. */
    private boolean lastGoblinView;

    /** The shipped document: {@code screens/debug_overlay.omui} (#301). */
    public static final String DOCUMENT_ID = "debug_overlay";

    /**
     * The frame readings at one moment: the stats and the newest frame times in ms, oldest first;
     * {@code compact}: show only the FPS and frame time (the goblin view), not the graph and the rest.
     */
    public record Frame(FrameTimeHistory.Stats stats, double[] millis, boolean compact) {
        public Frame(FrameTimeHistory.Stats stats, double[] millis) {
            this(stats, millis, false);
        }
    }

    /**
     * What the document shows: the frame readings and the cards in display order (left column first,
     * then the right). Each part is replaced, never mutated, when it is rebuilt, so publishers compare
     * by identity.
     */
    public record Snapshot(Frame frame, List<DebugCard> cards) {
    }

    private final com.stonebreak.ui.runtime.screens.PresentationSlot slot =
        new com.stonebreak.ui.runtime.screens.PresentationSlot();
    private boolean installed;
    private Snapshot snapshot;

    public DebugOverlay() {
    }

    /** Installs (or, with null, removes) the document presentation; tests install their own before the first sync. */
    public void setPresentation(com.stonebreak.ui.runtime.screens.ScreenPresentation p) {
        installed = true;
        slot.install(p);
    }

    /**
     * Main thread, every frame (#301): records the frame's time, and the F3 document shows while the
     * overlay is visible, in every state, above everything (an overlay-layer document the frame
     * renderer paints last).
     */
    public void sync() {
        frames.record(Game.getDeltaTime());
        boolean visible = isVisible();
        if (visible && !installed) {
            setPresentation(new com.stonebreak.ui.runtime.screens.PresentedDocument(DOCUMENT_ID,
                com.stonebreak.ui.runtime.screens.DocumentScreenHost.get(),
                com.stonebreak.ui.runtime.screens.DocumentScreen.Options.overlay()));
        }
        if (visible && !slot.showing()) {
            // Data before the document opens: its first (cold) layout builds every card at once, instead of an
            // empty layout now and a ~9 ms "warm" one when the cards arrive next frame.
            refresh(System.currentTimeMillis());
            com.stonebreak.ui.runtime.GameUiHost.get().debug().publish(snapshot);
        }
        slot.setVisible(visible);
    }

    /** Whether the overlay shows: F3 is on, or the goblin watch is. */
    public boolean isVisible() {
        return visible || goblinView();
    }

    /**
     * Whether the overlay is in its goblin view: the goblin watch is on, but not over the settings
     * sheet, which the overlay never covers.
     */
    public boolean goblinView() {
        if (!GoblinWatchView.active()) {
            return false;
        }
        Game game = Game.getInstance();
        com.stonebreak.ui.settingsMenu.SettingsOverlay settings = game == null ? null : game.getSettingsOverlay();
        return settings == null || !settings.isShowing();
    }

    public void toggleVisibility() {
        visible = !visible;
    }

    /**
     * Forces the debug overlay to hide. Called automatically when leaving
     * gameplay (world exit or opening the settings sheet).
     */
    public void hide() {
        visible = false;
    }

    /**
     * Publishes the frame readings and the cards, then paints the F3 document (#301).
     *
     * <p>Called from the main render loop <em>outside</em> the NanoVG UI frame,
     * because Skia has its own GL state bracketing.
     */
    public void renderResourcePanels(int sw, int sh) {
        if (!isVisible()) return;
        refresh(System.currentTimeMillis());
        if (slot.showing()) {
            com.stonebreak.ui.runtime.GameUiHost.get().debug().publish(snapshot);
            slot.paint(sw, sh);
        }
    }

    /** Rebuilds what is due on its cadence and replaces the snapshot when anything was rebuilt. */
    private void refresh(long now) {
        boolean goblins = goblinView();
        if (goblins != lastGoblinView) {
            lastGoblinView = goblins;
            snapshot = null; // the other view: everything afresh
            lastResourceMs = lastInfoMs = lastFrameMs = 0L;
        }
        if (goblins) {
            refreshGoblinView(now);
            return;
        }
        boolean cardsChanged = false;
        if (now - lastResourceMs >= RESOURCE_INTERVAL_MS) {
            List<DebugCard> next = new ArrayList<>(ramPanel.build());
            next.addAll(vramPanel.build());
            resourceCards = next;
            budgetCards = uiBudgetPanel.build();
            lastResourceMs = now;
            cardsChanged = true;
        }
        if (now - lastInfoMs >= INFO_INTERVAL_MS) {
            infoCards = infoPanel.build();
            lastInfoMs = now;
            cardsChanged = true;
        }
        Frame frame = snapshot == null ? null : snapshot.frame();
        if (frame == null || now - lastFrameMs >= FRAME_INTERVAL_MS) {
            frame = new Frame(frames.stats(), frames.recentMillis(GRAPH_SAMPLES));
            lastFrameMs = now;
        }
        List<DebugCard> cards = cardsChanged || snapshot == null ? ordered(resourceCards, infoCards, budgetCards) : snapshot.cards();
        if (snapshot == null || frame != snapshot.frame() || cards != snapshot.cards()) {
            snapshot = new Snapshot(frame, cards);
        }
    }

    /** The goblin view: the server's goblin cards (swapped whole on each update) and the compact frame line. */
    private void refreshGoblinView(long now) {
        Frame frame = snapshot == null ? null : snapshot.frame();
        if (frame == null || now - lastFrameMs >= FRAME_INTERVAL_MS) {
            frame = new Frame(frames.stats(), new double[0], true);
            lastFrameMs = now;
        }
        List<DebugCard> goblinCards = GoblinWatchView.cards();
        List<DebugCard> cards = snapshot != null && source == goblinCards ? snapshot.cards() : ordered(goblinCards);
        source = goblinCards;
        if (snapshot == null || frame != snapshot.frame() || cards != snapshot.cards()) {
            snapshot = new Snapshot(frame, cards);
        }
    }

    /** The goblin card list the current snapshot was built from. */
    private List<DebugCard> source;

    /**
     * Left-column cards first, then the right column's; within a column, by group in the order given
     * and then each panel's own order. Empty cards are left out.
     */
    @SafeVarargs
    public static List<DebugCard> ordered(List<DebugCard>... groups) {
        List<DebugCard> out = new ArrayList<>();
        for (DebugCard.Column column : DebugCard.Column.values()) {
            for (List<DebugCard> group : groups) {
                for (DebugCard c : group) {
                    if (c.column() == column && !c.isEmpty()) out.add(c);
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * Adds what F3 shows in the world to the frame's debug shapes:
     * behaviour-coloured model outlines plus each mob's planned route, and the
     * stealth vision cones and hearing radii. See {@link MobPathWireframeDrawer}
     * and {@link PerceptionDebug}.
     */
    public void drawShapes(DebugDraw debug, EntityRenderer models) {
        if (!isVisible()) {
            return;
        }
        if (goblinView()) {
            wireframes.draw(debug, models, com.stonebreak.mobs.entities.EntityType.GOBLIN);
            return;
        }
        wireframes.draw(debug, models, null);
        perception.draw(debug);
    }
}
