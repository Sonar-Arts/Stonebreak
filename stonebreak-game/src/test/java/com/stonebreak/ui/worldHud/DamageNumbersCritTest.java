package com.stonebreak.ui.worldHud;

import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiRect;
import com.stonebreak.ui.fidelity.DocumentStage;
import com.stonebreak.ui.runtime.GameUiDocuments;
import com.stonebreak.ui.worldHud.WorldMarker.Kind;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A critical hit's number: larger, longer-lived, and on top of its burst. */
class DamageNumbersCritTest {

    private static final int W = 1280, H = 720;
    private final DamageNumbers numbers = DamageNumbers.getInstance();

    @AfterEach
    void clear() {
        numbers.update(100f);
    }

    private List<WorldMarker> collect() {
        List<WorldMarker> out = new ArrayList<>();
        numbers.collect(new Matrix4f(), W, H, out);
        return out;
    }

    @Test
    void onlyACritHasABurstAndItComesBeforeItsNumber() {
        numbers.spawn(0, 0, 0, 5f, false, false);
        numbers.update(0.3f);
        assertEquals(List.of(Kind.DAMAGE), collect().stream().map(WorldMarker::kind).toList());
        float plainSize = collect().getFirst().size();
        clear();

        numbers.spawn(0, 0, 0, 5f, true, false);
        numbers.update(0.3f);
        List<WorldMarker> crit = collect();
        assertEquals(List.of(Kind.CRIT, Kind.DAMAGE), crit.stream().map(WorldMarker::kind).toList());
        assertEquals(crit.get(1).x(), crit.get(0).x(), "centred on the number");
        assertTrue(crit.get(1).size() > plainSize);
        assertEquals(1f, crit.get(0).fraction(), "still opaque");
    }

    @Test
    void aSavedHitIsSmallerAndGreyAndKeepsItsBurstWhenItCrit() {
        numbers.spawn(0, 0, 0, 5f, false, false);
        numbers.update(0.3f);
        WorldMarker plain = collect().getFirst();
        clear();
        numbers.spawn(0, 0, 0, 5f, false, true);
        numbers.update(0.3f);
        WorldMarker saved = collect().getFirst();
        assertEquals(plain.size() * 0.75f, saved.size(), 1e-3f);
        assertEquals(0xFFFFFF, plain.color() & 0xFFFFFF);
        assertEquals(0xA8A8A8, saved.color() & 0xFFFFFF);
        clear();
        numbers.spawn(0, 0, 0, 5f, true, true);
        numbers.update(0.3f);
        assertEquals(List.of(Kind.CRIT, Kind.DAMAGE), collect().stream().map(WorldMarker::kind).toList());
    }

    @Test
    void aCritOutlivesAPlainHit() {
        numbers.spawn(0, 0, 0, 5f, false, false);
        numbers.spawn(0, 0, 0, 7f, true, false);
        numbers.update(0.8f);
        assertEquals(List.of("", "7"), collect().stream().map(WorldMarker::text).toList());
        numbers.update(0.4f);
        assertEquals(List.of(), collect());
    }

    @Test
    void theDocumentCentresTheBurstBehindTheNumber() throws Exception {
        WorldHudDocumentGateTest.requireLua();
        try (DocumentStage stage = new DocumentStage(GameUiDocuments.readScreen(WorldHud.DOCUMENT_ID), W, H, 1f)) {
            stage.host.worldHud().publish(List.of(WorldMarker.crit("crit:1", 640f, 360f, 64f, 0.5f),
                WorldMarker.text("damage:1", Kind.DAMAGE, 640f, 380f, "12", 59f, 0xFFFFFFFF, 0x991A1A1A)),
                StealthHud.State.NONE);
            stage.paint();
            List<UiElement> rows = stage.view.instance().qAll(".marker");
            UiElement burst = part(rows.get(0), "crit");
            assertFalse(burst.isCollapsed());
            UiRect r = burst.rect();
            assertEquals(640f, r.x() + r.width() / 2f, 1e-3f);
            assertEquals(360f, r.y() + r.height() / 2f, 1e-3f);
            assertEquals(128f, r.width(), 1e-3f);
            assertTrue(part(rows.get(0), "mark-text").isCollapsed());
            assertTrue(part(rows.get(1), "crit").isCollapsed(), "no burst on the number's own row");
        }
    }

    private static UiElement part(UiElement row, String styleClass) {
        return row.children().stream().filter(e -> e.hasClass(styleClass)).findFirst().orElseThrow();
    }
}
