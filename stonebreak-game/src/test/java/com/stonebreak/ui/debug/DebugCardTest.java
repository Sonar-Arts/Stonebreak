package com.stonebreak.ui.debug;

import com.openmason.engine.format.omui.UiValue;
import com.stonebreak.ui.DebugOverlay;
import com.stonebreak.ui.runtime.contracts.DebugContracts;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F3 cards: bar tones, clamped meters, empty cards, column order, and their {@code stonebreak:debug} 2 shape. */
class DebugCardTest {

    @Test
    void barsAreTonedByHowFullTheyAre() {
        assertEquals(DebugCard.Tone.GOOD, new DebugCard("a", "A", DebugCard.Column.LEFT).usageBar(1, 2, "").bar().tone());
        assertEquals(DebugCard.Tone.WARN, new DebugCard("a", "A", DebugCard.Column.LEFT).usageBar(8, 10, "").bar().tone());
        assertEquals(DebugCard.Tone.BAD, new DebugCard("a", "A", DebugCard.Column.LEFT).usageBar(19, 20, "").bar().tone());
        DebugCard.Bar unknown = new DebugCard("a", "A", DebugCard.Column.LEFT).usageBar(5, 0, "5 MB").bar();
        assertEquals(0, unknown.fraction());
        assertEquals(DebugCard.Tone.DIM, unknown.tone(), "no max: a caption without a reading");
        assertEquals(1.0, new DebugCard("a", "A", DebugCard.Column.LEFT).usageBar(30, 20, "").bar().fraction());
    }

    @Test
    void metersAreClampedAndRowsHaveNone() {
        DebugCard c = new DebugCard("a", "A", DebugCard.Column.LEFT)
            .meter("over", "x", 3).meter("nan", "x", Double.NaN).row("plain", "y");
        assertEquals(1.0, c.lines().get(0).meter());
        assertEquals(0.0, c.lines().get(1).meter());
        assertFalse(c.lines().get(2).hasMeter());
    }

    @Test
    void cardsWithOnlySectionsAreEmpty() {
        assertTrue(new DebugCard("a", "A", DebugCard.Column.LEFT).section("S").isEmpty());
        assertFalse(new DebugCard("a", "A", DebugCard.Column.LEFT).usageBar(1, 2, "").isEmpty());
        assertFalse(new DebugCard("a", "A", DebugCard.Column.LEFT).row("k", "v").isEmpty());
    }

    @Test
    void theOverlayOrdersLeftBeforeRightAndDropsEmptyCards() {
        DebugCard ram = new DebugCard("memory", "M", DebugCard.Column.RIGHT).row("k", "v");
        DebugCard player = new DebugCard("player", "P", DebugCard.Column.LEFT).row("k", "v");
        DebugCard gpu = new DebugCard("graphics", "G", DebugCard.Column.RIGHT).row("k", "v");
        DebugCard network = new DebugCard("network", "N", DebugCard.Column.LEFT);
        DebugCard ui = new DebugCard("ui", "U", DebugCard.Column.RIGHT).row("k", "v");
        List<DebugCard> out = DebugOverlay.ordered(List.of(ram), List.of(player, gpu, network), List.of(ui));
        assertEquals(List.of(player, ram, gpu, ui), out);
    }

    @Test
    void cardsPublishTheirLinesTonesAndMeters() {
        DebugCard c = new DebugCard("vram", "Video Memory", DebugCard.Column.RIGHT).usageBar(9, 10, "9 / 10")
            .section("By category").meter("Chunks", "1 GB", 0.5).row("Plan", "96%", DebugCard.Tone.BAD);
        UiValue.Obj v = (UiValue.Obj) DebugContracts.card(c);
        assertEquals(UiValue.of("right"), v.get("column"));
        assertEquals(UiValue.of("bad"), v.get("barTone"), "90% full");
        UiValue.Arr lines = (UiValue.Arr) v.get("lines");
        UiValue.Obj section = (UiValue.Obj) lines.items().get(0);
        assertEquals(UiValue.of(true), section.get("section"));
        assertEquals(UiValue.of(false), section.get("first"), "a bar sits above it");
        UiValue.Obj meter = (UiValue.Obj) lines.items().get(1);
        assertEquals(UiValue.of(true), meter.get("meter"));
        assertEquals(0.5, ((UiValue.Num) meter.get("meterFraction")).value(), 1e-6);
        assertEquals(UiValue.of("bad"), ((UiValue.Obj) lines.items().get(2)).get("tone"));
    }

    @Test
    void theFrameRecordFormatsTheReadings() {
        UiValue.Obj empty = DebugContracts.frameValue(null);
        assertEquals(UiValue.of("--"), empty.get("fps"));
        assertEquals(UiValue.of("dim"), empty.get("tone"));
        DebugOverlay.Frame f = DebugOverlayFixtures.frame(false);
        UiValue.Obj v = DebugContracts.frameValue(f);
        assertEquals(UiValue.of("good"), v.get("tone"));
        assertEquals(DebugOverlay.GRAPH_SAMPLES, ((UiValue.Arr) v.get("samples")).items().size());
        assertNull(v.get("height"), "v1's measured height is gone");
    }
}
