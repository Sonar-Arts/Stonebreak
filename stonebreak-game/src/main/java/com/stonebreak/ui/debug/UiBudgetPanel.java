package com.stonebreak.ui.debug;

import com.openmason.engine.ui.diag.UiFrameMonitor;
import com.stonebreak.ui.runtime.GameUiDiagnostics;

import java.util.List;
import java.util.Locale;

/**
 * The F3 "UI Documents" card (#296, right column): per monitored document, Lua time per frame, Lua
 * heap and relayout time against the document's budgets; a metric over its budget shows in the
 * {@link DebugCard.Tone#BAD bad} tone. Absent while no document is monitored.
 */
public final class UiBudgetPanel implements DebugPanel {

    @Override
    public List<DebugCard> build() {
        List<GameUiDiagnostics.Entry> live = GameUiDiagnostics.live();
        if (live.isEmpty()) {
            return List.of();
        }
        DebugCard card = new DebugCard("ui", "UI Documents", DebugCard.Column.RIGHT);
        for (GameUiDiagnostics.Entry e : live) {
            UiFrameMonitor.Snapshot s = e.snapshot();
            card.section(shortName(e.name()) + " (" + s.kind().name().toLowerCase(Locale.ROOT) + ")");
            card.row("Lua / frame",
                String.format(Locale.ROOT, "%.3f / %.2f ms", s.scriptMeanMillis(), s.scriptBudgetMillis()),
                tone(s, UiFrameMonitor.Metric.SCRIPT_FRAME));
            card.row("Lua frame max",
                String.format(Locale.ROOT, "%.3f / %.2f ms", s.scriptMaxMillis(), s.spikeBudgetMillis()),
                tone(s, UiFrameMonitor.Metric.SCRIPT_SPIKE));
            card.row("Lua heap",
                DebugFormat.formatBytes(s.memoryBytes()) + " / " + DebugFormat.formatBytes(s.memoryBudgetBytes()),
                tone(s, UiFrameMonitor.Metric.MEMORY));
            card.row("Relayout max",
                String.format(Locale.ROOT, "%.3f / %.2f ms", s.layoutMaxMillis(), s.layoutBudgetMillis()),
                tone(s, UiFrameMonitor.Metric.LAYOUT));
            if (s.overrunCount() > 0) {
                card.row("Overruns", Long.toString(s.overrunCount()), DebugCard.Tone.WARN);
            }
        }
        return List.of(card);
    }

    private static DebugCard.Tone tone(UiFrameMonitor.Snapshot s, UiFrameMonitor.Metric m) {
        return s.over().contains(m) ? DebugCard.Tone.BAD : DebugCard.Tone.NORMAL;
    }

    private static String shortName(String name) {
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return slash >= 0 ? name.substring(slash + 1) : name;
    }
}
