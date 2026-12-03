package com.stonebreak.ui.debug;

import com.openmason.engine.ui.diag.UiBudgetTracker;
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
            UiBudgetTracker.Snapshot s = e.monitor().snapshot();
            card.section(shortName(e.name()) + " (" + s.budgets().kind().name().toLowerCase(Locale.ROOT) + ")");
            card.row("Lua / frame",
                String.format(Locale.ROOT, "%.3f / %.2f ms", s.scriptMeanMillis(), s.budgets().scriptFrameMillis()),
                tone(s, UiBudgetTracker.Metric.SCRIPT_FRAME));
            card.row("Lua frame max",
                String.format(Locale.ROOT, "%.3f / %.2f ms", s.scriptMaxMillis(), s.budgets().scriptSpikeMillis()),
                tone(s, UiBudgetTracker.Metric.SCRIPT_SPIKE));
            card.row("Lua heap",
                DebugFormat.formatBytes(s.memoryBytes()) + " / " + DebugFormat.formatBytes(s.budgets().memoryBytes()),
                tone(s, UiBudgetTracker.Metric.MEMORY));
            card.row("Relayout max",
                String.format(Locale.ROOT, "%.3f / %.2f ms", s.layoutMaxMillis(), s.budgets().layoutMillisFor(s.nodes())),
                tone(s, UiBudgetTracker.Metric.LAYOUT));
            if (s.overruns() > 0) {
                card.row("Overruns", Long.toString(s.overruns()), DebugCard.Tone.WARN);
            }
        }
        return List.of(card);
    }

    private static DebugCard.Tone tone(UiBudgetTracker.Snapshot s, UiBudgetTracker.Metric m) {
        return s.over().contains(m) ? DebugCard.Tone.BAD : DebugCard.Tone.NORMAL;
    }

    private static String shortName(String name) {
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return slash >= 0 ? name.substring(slash + 1) : name;
    }
}
