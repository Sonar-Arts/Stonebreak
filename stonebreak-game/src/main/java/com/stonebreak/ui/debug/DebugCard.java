package com.stonebreak.ui.debug;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * One card of the F3 overlay: a titled group of rows the {@code debug_overlay} document draws
 * (#301 redo). Built fresh by a {@link DebugPanel} on its cadence and never changed after
 * {@link com.stonebreak.ui.DebugOverlay} publishes it, so the contract can skip cards that were not rebuilt.
 *
 * <p>A card sits in a {@link Column} (game state on the left, the machine on the right), may
 * carry one usage {@link #bar}, and holds {@link Line}s: section headers and label/value rows. A
 * row can carry a {@link Tone} (its value's colour) and a meter (a 0..1 fill drawn behind the row).
 *
 * @see com.stonebreak.ui.runtime.contracts.DebugContracts
 */
public final class DebugCard {

    /** Which edge of the screen the card stacks on. */
    public enum Column { LEFT, RIGHT }

    /** The colour of a row's value (and a bar's fill), named rather than given so the document owns the palette. */
    public enum Tone {
        NORMAL, GOOD, WARN, BAD, DIM;

        public String wire() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        /** Green under 70 %, amber under 90 %, red from there: the usual "how full" reading. */
        public static Tone ofFill(double fraction) {
            return fraction < 0.70 ? GOOD : fraction < 0.90 ? WARN : BAD;
        }
    }

    /** A section header ({@code section}, label only) or a label/value row. {@code meter} < 0 = none. */
    public record Line(boolean section, String label, String value, Tone tone, double meter) {
        public Line {
            label = label == null ? "" : label;
            value = value == null ? "" : value;
            tone = tone == null ? Tone.NORMAL : tone;
        }

        public boolean hasMeter() {
            return meter >= 0;
        }
    }

    /** The card's usage bar: {@code fraction} in [0, 1], coloured by {@code tone}, with a caption on its right. */
    public record Bar(double fraction, Tone tone, String caption) {
    }

    private final String id;
    private final String title;
    private final Column column;
    private Bar bar;
    private final List<Line> lines = new ArrayList<>();

    /**
     * @param id    stable identity in the contract's collection ({@code ram}, {@code player}, ...)
     * @param title what the card header says
     */
    public DebugCard(String id, String title, Column column) {
        this.id = Objects.requireNonNull(id, "id");
        this.title = Objects.requireNonNull(title, "title");
        this.column = Objects.requireNonNull(column, "column");
    }

    /** A usage bar of {@code used / max} coloured by how full it is ({@link Tone#ofFill}); no bar without a max. */
    public DebugCard usageBar(long used, long max, String caption) {
        if (max > 0) {
            double f = Math.clamp((double) used / max, 0.0, 1.0);
            bar = new Bar(f, Tone.ofFill(f), caption);
        } else {
            bar = new Bar(0, Tone.DIM, caption);
        }
        return this;
    }

    public DebugCard section(String name) {
        lines.add(new Line(true, name, "", Tone.NORMAL, -1));
        return this;
    }

    public DebugCard row(String label, String value) {
        return row(label, value, Tone.NORMAL);
    }

    public DebugCard row(String label, String value, Tone tone) {
        lines.add(new Line(false, label, value, tone, -1));
        return this;
    }

    /** A row with a meter: {@code fraction} (clamped to [0, 1]) of the row filled behind it. */
    public DebugCard meter(String label, String value, double fraction) {
        double f = Double.isFinite(fraction) ? Math.clamp(fraction, 0.0, 1.0) : 0.0;
        lines.add(new Line(false, label, value, Tone.NORMAL, f));
        return this;
    }

    public String id() {
        return id;
    }

    public String title() {
        return title;
    }

    public Column column() {
        return column;
    }

    /** The usage bar, or null. */
    public Bar bar() {
        return bar;
    }

    public List<Line> lines() {
        return Collections.unmodifiableList(lines);
    }

    /** Whether the card has nothing to show (no bar and no rows): the overlay leaves such cards out. */
    public boolean isEmpty() {
        return bar == null && lines.stream().allMatch(Line::section);
    }
}
