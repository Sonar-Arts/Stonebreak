package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.ui.data.DataCell;
import com.openmason.engine.ui.data.DataCollection;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.stonebreak.config.Settings;
import com.stonebreak.player.Player;
import com.stonebreak.player.combat.ConstrainedGuard;
import com.stonebreak.player.combat.arcanist.ArcanistAbilityController;
import com.stonebreak.ui.hotbar.core.ConstrainedCue;
import com.stonebreak.ui.hotbar.core.HealthHeartsLayout;
import com.stonebreak.ui.HotbarScreen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The gameplay HUD around the hotbar ({@code stonebreak:hud} 3, #300), as the HUD document reads it:
 * <ul>
 *   <li>root {@code hud}: {@code present}, {@code heartSize} (device px, the heart sprite's native size
 *       snapped near 28), {@code hearts} (how many: 2 HP each), {@code stamina}/{@code mana} {@code {shown, fraction}} (mana only for the
 *       Arcanist), {@code dodge {ready, fraction, text}}, {@code classId} (whose gauge the
 *       {@code stonebreak:class-gauge} provider paints) and {@code tooltip {shown, text, alpha, slot}} (the
 *       selected item's name over hotbar slot {@code slot}: 1.5 s, then a 0.5 s fade, from {@link HotbarScreen});</li>
 *   <li>collection {@code hearts}: one row per heart ({@code heart:i}, 2 HP each) with its
 *       {@code state} full, half or empty (thresholds 0.75 / 0.25);</li>
 *   <li>root {@code hurt} (version 2): the damage vignette's 0..1 intensities from
 *       {@link com.stonebreak.player.combat.DamageFeedback}: {@code flash} (a hit, fading),
 *       {@code lowHealth} (the heartbeat pulse under 30% health) and {@code vignette} (the two combined;
 *       what the HUD document's {@code stonebreak:screen-vignette} provider is bound to);</li>
 *   <li>root {@code constrained} (version 3): the cue of a player held in a Dire Vulture's talons, a
 *       {@link ConstrainedCue.State}: {@code held}, {@code talons} (they reach into view: first person),
 *       {@code shake} and {@code sway} (-1..1) and {@code message} (the refusal message's opacity).</li>
 * </ul>
 * Hotbar slots are the {@code stonebreak:hotbar} contract. Republished only when a shown value
 * changed (a regenerating bar changes every frame: that is the HUD's high-frequency path).
 */
public final class HudContracts {

    public static final HostContract HUD = HostContract.of("stonebreak:hud", 3);

    private static final DataType.Obj BAR = DataType.object("shown", DataType.bool(), "fraction", DataType.number());
    public static final DataType.Obj TYPE = DataType.object("present", DataType.bool(), "heartSize", DataType.integer(),
        "hearts", DataType.integer(), "stamina", BAR, "mana", BAR,
        "dodge", DataType.object("ready", DataType.bool(), "fraction", DataType.number(), "text", DataType.string()),
        "classId", DataType.string(),
        "tooltip", DataType.object("shown", DataType.bool(), "text", DataType.string(), "alpha", DataType.number(),
            "slot", DataType.integer()));
    public static final DataType.Obj HURT = DataType.object("flash", DataType.number(),
        "lowHealth", DataType.number(), "vignette", DataType.number());
    public static final DataType.Obj CONSTRAINED = DataType.object("held", DataType.bool(), "talons", DataType.bool(),
        "shake", DataType.number(), "sway", DataType.number(), "message", DataType.number());
    /** Hurt values are published in steps of this size (a fade does not republish every frame for nothing). */
    private static final float HURT_STEP = 1f / 256f;
    public static final DataType.ListOf HEARTS = DataType.list(
        DataType.object("heart", DataType.string(), "state", DataType.string()), "heart");

    /** The game behind the HUD. */
    public interface Services {
        /** The local player, or null outside a world. */
        default Player hudPlayer() {
            return null;
        }

        /** The hotbar's tooltip state, or null. */
        default HotbarScreen hotbarScreen() {
            return null;
        }

        /** The heart sprite's drawn edge in device px ({@link HealthHeartsLayout#heartSize()}). */
        default int heartSize() {
            return HealthHeartsLayout.heartSize();
        }

        /** Seconds, from any origin: what the constrained cue is timed by. */
        default double hudSeconds() {
            return System.nanoTime() / 1e9;
        }
    }

    /** What the HUD shows, as primitives: equal snapshots publish nothing. */
    private record Snapshot(boolean present, int heartSize, int hearts, boolean staminaShown, float stamina,
                            boolean manaShown, float mana, float dodge, String classId, boolean tooltipShown,
                            String tooltip, float tooltipAlpha, int slot) {
    }

    private final Services services;
    private final DataCell cell;
    private final DataCell hurt;
    private int lastFlash = -1;
    private int lastLow = -1;
    private final DataCell constrained;
    private final ConstrainedCue cue = new ConstrainedCue();
    private ConstrainedCue.State lastCue = ConstrainedCue.State.FREE;
    private final DataCollection hearts = new DataCollection(HEARTS);
    private Snapshot last;
    private String[] heartStates = new String[0];
    private int heartSize = -1;

    public HudContracts(UiHost ui, Services services) {
        this.services = services;
        cell = ui.data().register("hud", new DataCell(TYPE, value(empty())), HUD);
        ui.data().register("hearts", hearts, HUD);
        hurt = ui.data().register("hurt", new DataCell(HURT, hurtValue(0, 0)), HUD);
        constrained = ui.data().register("constrained", new DataCell(CONSTRAINED, constrainedValue(lastCue)), HUD);
    }

    /** UI thread, once per frame. An unchanged HUD allocates only its snapshot. */
    public void poll() {
        Player p = services.hudPlayer();
        if (p != null && heartSize < 0) {
            heartSize = services.heartSize(); // textures load once; the size never changes after
        }
        Snapshot now = p == null ? empty() : snapshot(p, services.hotbarScreen());
        if (!now.equals(last)) {
            last = now;
            cell.set(value(now));
        }
        publishHearts(p);
        publishHurt(p);
        publishConstrained(p);
    }

    /** Back to no player (world left). */
    public void clear() {
        last = empty();
        cell.set(value(last));
        heartStates = new String[0];
        hearts.setAll(List.of());
        publishHurt(null);
        publishConstrained(null);
    }

    /** The cue of being held in talons, republished while it moves. */
    private void publishConstrained(Player p) {
        ConstrainedGuard guard = p == null ? null : p.getConstrained();
        boolean held = guard != null && ConstrainedGuard.isConstrained(p);
        ConstrainedCue.State now = cue.at(services.hudSeconds(), held, held ? guard.refusals() : 0,
            held && !p.isThirdPerson(), !Settings.getInstance().isReducedMotion());
        if (!now.equals(lastCue)) {
            lastCue = now;
            constrained.set(constrainedValue(now));
        }
    }

    private static UiValue.Obj constrainedValue(ConstrainedCue.State s) {
        return new UiValue.Obj(Map.of("held", UiValue.of(s.held()), "talons", UiValue.of(s.talons()),
            "shake", SettingsContract.exact(s.shake()), "sway", SettingsContract.exact(s.sway()),
            "message", SettingsContract.exact(s.message())));
    }

    /** The damage vignette's intensities, republished when either moved by a {@link #HURT_STEP}. */
    private void publishHurt(Player p) {
        var fb = p == null ? null : p.getDamageFeedback();
        int flash = fb == null ? 0 : Math.round(fb.flash() / HURT_STEP);
        int low = fb == null ? 0 : Math.round(fb.lowHealth() / HURT_STEP);
        if (flash == lastFlash && low == lastLow) {
            return;
        }
        lastFlash = flash;
        lastLow = low;
        hurt.set(hurtValue(flash * HURT_STEP, low * HURT_STEP));
    }

    private static UiValue.Obj hurtValue(float flash, float low) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("flash", SettingsContract.exact(flash));
        m.put("lowHealth", SettingsContract.exact(low));
        m.put("vignette", SettingsContract.exact(Math.max(flash, low)));
        return new UiValue.Obj(m);
    }

    private Snapshot snapshot(Player p, HotbarScreen hotbar) {
        float maxStamina = p.getMaxStamina();
        String classId = p.getCharacterStats() == null ? "" : Objects.toString(p.getCharacterStats().getSelectedClassId(), "");
        // Arcanist as primary (even before its first rank) or as any multiclass
        boolean mana = ArcanistAbilityController.isArcanist(p.getCharacterStats()) && p.getMaxMana() > 0;
        float dodge = p.getDodge() == null ? 1f : Math.max(0f, Math.min(1f, p.getDodge().getCooldownProgress()));
        boolean tip = hotbar != null && hotbar.shouldShowTooltip() && hotbar.getTooltipText() != null;
        return new Snapshot(true, heartSize, (int) Math.ceil(p.getMaxHealth() / 2.0f), maxStamina > 0,
            maxStamina > 0 ? Math.max(0f, Math.min(1f, p.getStamina() / maxStamina)) : 0f,
            mana, mana ? Math.max(0f, Math.min(1f, p.getMana() / p.getMaxMana())) : 0f,
            dodge, classId, tip, tip ? hotbar.getTooltipText() : "", tip ? hotbar.getTooltipAlpha() : 0f,
            hotbar == null ? 0 : hotbar.getSelectedSlotIndex());
    }

    private static Snapshot empty() {
        return new Snapshot(false, 0, 0, false, 0, false, 0, 1, "", false, "", 0, 0);
    }

    private static UiValue.Obj value(Snapshot s) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("present", UiValue.of(s.present()));
        m.put("heartSize", UiValue.of(s.heartSize()));
        m.put("hearts", UiValue.of(s.hearts()));
        m.put("stamina", bar(s.staminaShown(), s.stamina()));
        m.put("mana", bar(s.manaShown(), s.mana()));
        Map<String, UiValue> d = new LinkedHashMap<>();
        boolean ready = s.dodge() >= 1f;
        d.put("ready", UiValue.of(ready));
        d.put("fraction", SettingsContract.exact(s.dodge()));
        d.put("text", UiValue.of(ready ? "Dodge: Ready" : "Dodge"));
        m.put("dodge", new UiValue.Obj(d));
        m.put("classId", UiValue.of(s.classId()));
        Map<String, UiValue> t = new LinkedHashMap<>();
        t.put("shown", UiValue.of(s.tooltipShown()));
        t.put("text", UiValue.of(s.tooltip()));
        t.put("alpha", SettingsContract.exact(s.tooltipAlpha()));
        t.put("slot", UiValue.of(s.slot()));
        m.put("tooltip", new UiValue.Obj(t));
        return new UiValue.Obj(m);
    }

    private static UiValue.Obj bar(boolean shown, float fraction) {
        return new UiValue.Obj(Map.of("shown", UiValue.of(shown), "fraction", SettingsContract.exact(fraction)));
    }

    /** One row per heart, republished when the count or any heart's sprite changed. */
    private void publishHearts(Player p) {
        int total = p == null ? 0 : (int) Math.ceil(p.getMaxHealth() / 2.0f);
        float filled = p == null ? 0f : p.getHealth() / 2.0f;
        boolean changed = total != heartStates.length;
        if (!changed) {
            for (int i = 0; i < total; i++) {
                if (!heartStates[i].equals(HealthHeartsLayout.heartState(Math.max(0f, Math.min(1f, filled - i))))) {
                    changed = true;
                    break;
                }
            }
        }
        if (!changed) {
            return;
        }
        heartStates = new String[total];
        List<UiValue> rows = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            heartStates[i] = HealthHeartsLayout.heartState(Math.max(0f, Math.min(1f, filled - i)));
            rows.add(new UiValue.Obj(Map.of("heart", UiValue.of("heart:" + i), "state", UiValue.of(heartStates[i]))));
        }
        hearts.setAll(rows);
    }
}
