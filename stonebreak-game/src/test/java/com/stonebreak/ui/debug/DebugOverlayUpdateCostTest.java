package com.stonebreak.ui.debug;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.stonebreak.ui.DebugOverlay;
import com.stonebreak.ui.fidelity.DocumentStage;
import com.stonebreak.ui.runtime.GameUiDocuments;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The F3 overlay's steady-state cost at the game's cadences: every republish changes numbers (positions,
 * counters, the FPS figures), every fifth one also moves the usage bars and meters (the 4 Hz resource
 * cards). Every changing label sits in a box its style fixes (new text only repaints), bars and meters
 * slide by translate and cards are placed by translate (visual properties): so no republish reaches Yoga.
 * Only a structural change (a row or card appearing, a value growing onto a second line) relayouts.
 */
@Tag("regression")
@Tag("timing")
class DebugOverlayUpdateCostTest {

    private static final int W = 1920;
    private static final int H = 1080;
    private static final int TICKS = 1000;
    private static final int RESOURCE_EVERY = 5;

    @Test
    void republishingNeverRelaysOut() throws Exception {
        assumeTrue(MasonPaint.isAvailable(), "the native UI library is not built");
        // as DebugOverlay.sync does: the cards are published before the document opens, so its first (cold)
        // layout builds them; the ticks after it only place cards (translate: visual) and change numbers
        try (DocumentStage stage = new DocumentStage(GameUiDocuments.readScreen(DebugOverlay.DOCUMENT_ID), W, H, 1f,
                new com.stonebreak.ui.fidelity.RecordingServices(), com.stonebreak.network.MultiplayerSession.Mode.SINGLEPLAYER,
                java.util.Map.of(), host -> host.debug().publish(snapshot(0)))) {
            for (int i = 1; i < 100; i++) { // warm-up: JIT, Lua
                tick(stage, i);
                UiDocumentInstance.UpdateStats u = stage.view.instance().lastUpdate();
                assertEquals(0, u.remeasured(), "tick " + i + " after open re-measured a label");
                assertEquals(0, u.recordsPushed(), "tick " + i + " after open pushed layout records"
                    + " (placing cards, bars and meters must not relayout)");
            }
            long[] times = new long[TICKS];
            long total = 0;
            for (int i = 0; i < TICKS; i++) {
                long dt = tick(stage, 100 + i);
                UiDocumentInstance.UpdateStats stats = stage.view.instance().lastUpdate();
                assertEquals(0, stats.remeasured(), "tick " + i + ": a changed number re-measured a label");
                assertFalse(stats.laidOut(), "tick " + i + ": a republish ran Yoga");
                times[i] = dt;
                total += dt;
            }
            Arrays.sort(times);
            double mean = total / 1e6 / TICKS;
            System.out.printf(Locale.ROOT, "[f3-cost] %d republishes over %d elements: mean %.3f ms, p50 %.3f, p99 %.3f,"
                    + " max %.3f ms%n", TICKS, stage.view.instance().elementCount(), mean, times[TICKS / 2] / 1e6,
                times[TICKS * 99 / 100] / 1e6, times[TICKS - 1] / 1e6);
            assertTrue(mean < 0.10, "F3 update mean " + mean + " ms (budget 0.10)");
        }
    }

    /** Publishes snapshot {@code i} and runs the game's frame up to layout; returns the layout's nanos. */
    private static long tick(DocumentStage stage, int i) {
        stage.host.debug().publish(snapshot(i));
        stage.host.drain();
        GameUiDocuments.frame(stage.view, 0.05, 0);
        long t0 = System.nanoTime();
        stage.view.layout(W, H, 1f, 1f);
        return System.nanoTime() - t0;
    }

    /** The hitchy fixture with the numbers a live game changes between rebuilds. */
    static DebugOverlay.Snapshot snapshot(int i) {
        int resourceTick = i / RESOURCE_EVERY;
        List<DebugCard> cards = new ArrayList<>();
        for (DebugCard c : DebugOverlayFixtures.cards(true)) {
            DebugCard copy = new DebugCard(c.id(), c.title(), c.column());
            if (c.bar() != null) {
                copy.usageBar((long) ((c.bar().fraction() - (resourceTick % 7) * 0.01) * 1000), 1000,
                    c.bar().caption().replaceFirst("^[0-9.]+", String.format(Locale.ROOT, "%.2f", 1 + (i % 50) / 100.0)));
            }
            int row = 0;
            for (DebugCard.Line l : c.lines()) {
                if (l.section()) {
                    copy.section(l.label());
                    continue;
                }
                // every third row changes its number on every rebuild, like positions, counters and pools do;
                // the change never crosses the one-line/two-line boundary
                String value = row++ % 3 == 0 ? l.value().replaceFirst("[0-9]", String.valueOf(i % 10)) : l.value();
                if (l.hasMeter()) {
                    copy.meter(l.label(), value, Math.max(0, l.meter() - (resourceTick % 5) * 0.01));
                } else {
                    copy.row(l.label(), value, l.tone());
                }
            }
            cards.add(copy);
        }
        return new DebugOverlay.Snapshot(DebugOverlayFixtures.frame(i % 2 == 0), cards);
    }
}
