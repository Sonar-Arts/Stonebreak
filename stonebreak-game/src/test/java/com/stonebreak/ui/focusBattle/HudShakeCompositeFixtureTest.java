package com.stonebreak.ui.focusBattle;

import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.stonebreak.util.easing.EasingFunctions;
import com.stonebreak.util.easing.EasingType;
import com.stonebreak.battle.api.BattleEvent;
import com.stonebreak.battle.api.BattlePhase;
import com.stonebreak.battle.api.CombatantId;
import com.stonebreak.battle.api.FakeBattleView;
import com.stonebreak.ui.fidelity.DocumentParts;
import com.stonebreak.ui.fidelity.Elements;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #301 additive-layer fixture against {@link HudAnimator}: the battle HUD's party window slides out
 * for the intro cinematic while a hit shakes it, and the {@code stonebreak:battle} contract places it
 * at {@code (shakeX, shakeY + slide)}. A document reproduces that with a replacing slide clip plus an
 * <b>additive</b> shake clip, both sampled from the {@code battle} clock (C1) the host sets each
 * frame, never interpolated from the frame clock. The clips are dense key tables of
 * {@code HudAnimator}'s own curves, so this pins the composition and the clock wiring, not the
 * curve shapes.
 */
class HudShakeCompositeFixtureTest {

    private static final float DT = 1f / 60f;
    private static final double KEY_STEP = 1.0 / 240.0;
    /** The bottom HUD's slide-out distance at scale 1 for this fixture. */
    private static final double SLIDE_PX = 100;
    private static final String BATTLE = "battle";

    /** HitShake for a 30 HP blow on the 180 HP monk: amplitude 3 + 7 × min(1, 30 / 36). */
    private static final double AMPLITUDE = 3 + 7 * Math.min(1.0, 30.0 / (180.0 * 0.2));

    private static double decay(double age) {
        double t = Math.min(1, age / HudAnimator.SHAKE_SECONDS);
        return (1 - t) * (1 - t);
    }

    /** A track of the party window: {@code f} as a dense table of linear keys. */
    private static UiValue track(String property, double duration, DoubleUnaryOperator f) {
        List<UiValue> keys = new ArrayList<>();
        int n = (int) Math.round(duration / KEY_STEP);
        for (int i = 0; i <= n; i++) {
            double t = i * KEY_STEP;
            keys.add(DocumentParts.object("time", UiValue.of(t), "value", UiValue.of(f.applyAsDouble(t)),
                "easing", UiValue.of("linear")));
        }
        return DocumentParts.object("target", UiValue.of("party"), "property", UiValue.of("style:" + property),
            "keys", new UiValue.Arr(keys));
    }

    private static UiValue clip(String id, double duration, UiValue... tracks) {
        return DocumentParts.object("id", UiValue.of(id), "duration", UiValue.of(duration), "loop", UiValue.of("once"),
            "tracks", new UiValue.Arr(List.of(tracks)));
    }

    private static final UiValue SLIDE_OUT = clip("slide-out", HudAnimator.CINEMATIC_SLIDE_SECONDS,
        track("translate-y", HudAnimator.CINEMATIC_SLIDE_SECONDS,
            t -> SLIDE_PX * EasingFunctions.apply((float) Math.min(1, t / HudAnimator.CINEMATIC_SLIDE_SECONDS),
                EasingType.EaseInOutCubic)));

    private static final UiValue PARTY_SHAKE = clip("party-shake", HudAnimator.SHAKE_SECONDS,
        track("translate-x", HudAnimator.SHAKE_SECONDS,
            t -> t >= HudAnimator.SHAKE_SECONDS ? 0 : AMPLITUDE * decay(t) * Math.sin(t * 88.0)),
        track("translate-y", HudAnimator.SHAKE_SECONDS,
            t -> t >= HudAnimator.SHAKE_SECONDS ? 0 : AMPLITUDE * 0.6 * decay(t) * Math.cos(t * 67.0)));

    private static UiDocumentInstance hud() throws IOException {
        UiValue.Obj party = DocumentParts.node("party", "Box", Map.of(),
            Map.of("width", UiValue.of(200), "height", UiValue.of(80)), List.of());
        return DocumentParts.instance(DocumentParts.document("t:ui/battle-hud",
            DocumentParts.node("root", "Box", Map.of(), Map.of(), List.of(party))));
    }

    /** On the battle clock, holding its last value; {@code add}: its values are laid over what is shown. */
    private static void play(UiDocumentInstance ui, UiValue clip, boolean add) {
        ui.call("play", UiValue.of(0), clip, UiValue.of(""), DocumentParts.object("clock", UiValue.of(BATTLE), "speed", UiValue.of(1),
            "fill", UiValue.of("hold"), "restart", UiValue.of(true), "add", UiValue.of(add)), UiValue.of(0));
    }

    /** Runs the scenario; {@code add} is how the shake is played. Returns the worst mismatch in px. */
    private static double run(boolean add) throws IOException {
        FakeBattleView view = new FakeBattleView();
        BattleMenuState menu = new BattleMenuState();
        BattleHudAnimState anim = new BattleHudAnimState();
        HudAnimator animator = new HudAnimator(anim);
        animator.reset(view, menu);

        UiDocumentInstance ui = hud();
        ui.clocks().set(BATTLE, 0);
        ui.call("resolve_styles");

        double battleTime = 0;
        double worst = 0;
        for (int frame = 0; frame < 40; frame++) {
            List<BattleEvent> events = List.of();
            if (frame == 3) {
                // The intro starts during this step: the slide runs from the previous reading.
                view.phase = BattlePhase.INTRO;
                play(ui, SLIDE_OUT, false);
            }
            battleTime += DT;
            ui.clocks().set(BATTLE, battleTime); // C1, set by the host; the UI clock below is irrelevant
            if (frame == 5) {
                events = List.of(new BattleEvent.DamageDealt(CombatantId.MONK, 30f, BattleEvent.DamageFlavor.NORMAL));
                play(ui, PARTY_SHAKE, add);
            }
            animator.update(DT, view, menu, events);
            ui.call("advance", UiValue.of(0.5)); // a wildly different frame step must not matter
            ui.call("resolve_styles");

            double wantX = anim.partyShakeX;
            double wantY = anim.partyShakeY + anim.bottomHudSlideOut * SLIDE_PX;
            worst = Math.max(worst, Math.abs(Elements.number(ui.find("party"), "translate-x", 0) - wantX));
            worst = Math.max(worst, Math.abs(Elements.number(ui.find("party"), "translate-y", 0) - wantY));
        }
        ui.close();
        return worst;
    }

    @Test
    void anAdditiveShakeOverASlideMatchesHudAnimatorFrameForFrame() throws IOException {
        assertEquals(0, run(true), 2e-3, "document = HudAnimator within float noise");
    }

    @Test
    void lastWriterWinsWouldDropTheSlideUnderTheShake() throws IOException {
        assertTrue(run(false) > 50, "a replacing shake takes translate-y off the slide");
    }
}
