package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.diag.UiFrameMonitor;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * The game's list of monitored UI documents (#296): what the F3 overlay's "UI Documents" card
 * shows, and where overruns are logged ({@code [ui-budget]} warnings). A document drops off the
 * list when it closes. Render-thread only.
 */
public final class GameUiDiagnostics {

    private static final Logger LOGGER = LoggerFactory.getLogger(GameUiDiagnostics.class);
    /** Overruns are read about once a second. */
    private static final int READ_EVERY = 60;

    /** One monitored document. */
    public record Entry(String name, UiFrameMonitor monitor) {

        /** Its figures now, null once it closed; what went over since the last reading is logged. */
        public UiFrameMonitor.Snapshot snapshot() {
            UiFrameMonitor.Snapshot s = monitor.snapshot();
            if (s != null) {
                s.overruns().forEach(message -> LOGGER.warn("[ui-budget] {}: {}", name, message));
            }
            return s;
        }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static int frames;

    private GameUiDiagnostics() {
    }

    public static void register(String name, UiFrameMonitor monitor) {
        prune();
        if (ENTRIES.stream().noneMatch(e -> e.monitor().instance() == monitor.instance())) {
            ENTRIES.add(new Entry(name, monitor));
        }
    }

    /** Live monitored documents, oldest first. */
    public static List<Entry> live() {
        prune();
        return List.copyOf(ENTRIES);
    }

    /** Once per host frame: logs overruns now and then. */
    public static void poll() {
        if (++frames % READ_EVERY == 0) {
            live().forEach(Entry::snapshot);
        }
    }

    /** Before {@code ui} closes: logs what was not read yet. */
    public static void closing(UiDocumentInstance ui) {
        ENTRIES.removeIf(e -> {
            boolean itsOwn = e.monitor().instance() == ui;
            if (itsOwn) {
                e.snapshot();
            }
            return itsOwn;
        });
    }

    private static void prune() {
        ENTRIES.removeIf(e -> e.monitor().isClosed());
    }
}
