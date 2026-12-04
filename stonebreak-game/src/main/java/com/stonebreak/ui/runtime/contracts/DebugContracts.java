package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.ui.data.DataCell;
import com.openmason.engine.ui.data.DataCollection;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.stonebreak.ui.DebugOverlay;
import com.stonebreak.ui.debug.DebugCard;
import com.stonebreak.ui.debug.FrameTimeHistory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The F3 debug overlay ({@code stonebreak:debug} 2, the #301 redo). Two parts, each republished only
 * when the overlay rebuilt it:
 *
 * <ul>
 *   <li>root {@code debugFrame}: the frame readings, already formatted ({@code fps}, {@code frameMs},
 *       {@code low} = 1% low FPS, {@code max} = slowest frame ms), {@code tone} of the FPS figure
 *       ({@code good} from 60, {@code warn} from 30, else {@code bad}; {@code dim} before the first frame)
 *       , {@code samples}: the newest frame times in ms, oldest first, for the graph, and {@code compact}:
 *       show only the FPS and frame time — the goblin view ({@code /goblins}), whose cards are all goblin;</li>
 *   <li>collection {@code debugCards} (identity {@code card}), in display order: {@code column}
 *       ({@code left} = game state, {@code right} = the machine), {@code title}, the usage {@code bar}
 *       ({@code barFraction}, {@code barTone}, {@code barCaption}) and {@code lines}: a section header
 *       ({@code section}; {@code first} when it opens the card) or a {@code label}/{@code value} row with a
 *       value {@code tone} and an optional {@code meter} of {@code meterFraction}.</li>
 * </ul>
 *
 * Tones are names ({@code normal good warn bad dim}): the document owns the palette.
 */
public final class DebugContracts {

    public static final HostContract DEBUG = HostContract.of("stonebreak:debug", 2);

    private static final DataType.ListOf LINES = DataType.list(DataType.object("line", DataType.string(),
        "section", DataType.bool(), "first", DataType.bool(), "label", DataType.string(), "value", DataType.string(),
        "tone", DataType.string(), "meter", DataType.bool(), "meterFraction", DataType.number()), "line");
    public static final DataType.ListOf CARDS = DataType.list(DataType.object("card", DataType.string(),
        "column", DataType.string(), "title", DataType.string(),
        "bar", DataType.bool(), "barFraction", DataType.number(), "barTone", DataType.string(),
        "barCaption", DataType.string(), "lines", LINES), "card");
    public static final DataType.Obj FRAME = DataType.object("fps", DataType.string(), "frameMs", DataType.string(),
        "low", DataType.string(), "max", DataType.string(), "tone", DataType.string(),
        "samples", new DataType.ListOf(DataType.number(), null, false), "compact", DataType.bool());

    private final DataCollection cards = new DataCollection(CARDS);
    private final DataCell frame;
    private List<DebugCard> lastCards;
    private DebugOverlay.Frame lastFrame;

    public DebugContracts(UiHost ui) {
        ui.data().register("debugCards", cards, DEBUG);
        frame = ui.data().register("debugFrame", new DataCell(FRAME, frameValue(null)), DEBUG);
    }

    /** UI thread, right before the overlay paints. */
    public void publish(DebugOverlay.Snapshot now) {
        if (now == null) {
            return;
        }
        if (now.frame() != lastFrame) {
            lastFrame = now.frame();
            frame.set(frameValue(now.frame()));
        }
        if (now.cards() != lastCards) {
            lastCards = now.cards();
            List<UiValue> rows = new ArrayList<>(now.cards().size());
            for (DebugCard c : now.cards()) {
                rows.add(card(c));
            }
            cards.setAll(rows);
        }
    }

    public static UiValue.Obj frameValue(DebugOverlay.Frame f) {
        FrameTimeHistory.Stats s = f == null ? FrameTimeHistory.Stats.EMPTY : f.stats();
        boolean none = s.frames() == 0;
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("fps", UiValue.of(none ? "--" : String.valueOf(Math.round(s.fps()))));
        m.put("frameMs", UiValue.of(none ? "--" : String.format(Locale.ROOT, "%.2f ms", s.frameMs())));
        m.put("low", UiValue.of(none ? "--" : String.valueOf(Math.round(s.lowFps()))));
        m.put("max", UiValue.of(none ? "--" : String.format(Locale.ROOT, "%.1f ms", s.maxMs())));
        m.put("tone", UiValue.of(none ? "dim" : s.fps() >= 60 ? "good" : s.fps() >= 30 ? "warn" : "bad"));
        List<UiValue> samples = new ArrayList<>();
        if (f != null) {
            for (double ms : f.millis()) {
                samples.add(UiValue.of(Math.round(ms * 100.0) / 100.0));
            }
        }
        m.put("samples", new UiValue.Arr(samples));
        m.put("compact", UiValue.of(f != null && f.compact()));
        return new UiValue.Obj(m);
    }

    public static UiValue card(DebugCard c) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("card", UiValue.of(c.id()));
        m.put("column", UiValue.of(c.column().name().toLowerCase(Locale.ROOT)));
        m.put("title", UiValue.of(c.title()));
        DebugCard.Bar bar = c.bar();
        m.put("bar", UiValue.of(bar != null));
        m.put("barFraction", SettingsContract.exact(bar == null ? 0f : (float) bar.fraction()));
        m.put("barTone", UiValue.of(bar == null ? "normal" : bar.tone().wire()));
        m.put("barCaption", UiValue.of(bar == null || bar.caption() == null ? "" : bar.caption()));
        List<UiValue> lines = new ArrayList<>(c.lines().size());
        for (DebugCard.Line l : c.lines()) {
            Map<String, UiValue> line = new LinkedHashMap<>();
            line.put("line", UiValue.of(String.valueOf(lines.size())));
            line.put("section", UiValue.of(l.section()));
            line.put("first", UiValue.of(lines.isEmpty() && bar == null));
            line.put("label", UiValue.of(l.label()));
            line.put("value", UiValue.of(l.value()));
            line.put("tone", UiValue.of(l.tone().wire()));
            line.put("meter", UiValue.of(l.hasMeter()));
            line.put("meterFraction", SettingsContract.exact(l.hasMeter() ? (float) l.meter() : 0f));
            lines.add(new UiValue.Obj(line));
        }
        m.put("lines", new UiValue.Arr(lines));
        return new UiValue.Obj(m);
    }
}
