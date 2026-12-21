package com.stonebreak.player.combat.arcanist;

import static com.stonebreak.player.PlayerConstants.RUNE_HELD_MANA_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_HOLD_REPORT_INTERVAL;
import static com.stonebreak.player.PlayerConstants.RUNE_STREAM_TICK;

import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.SpellCost;
import com.stonebreak.player.combat.magic.runes.SpellStep;

/**
 * The spell slot being held, on the caster's side. The press has cast it once (and paid); while the key stays down
 * this drains {@value com.stonebreak.player.PlayerConstants#RUNE_HELD_MANA_FRACTION} of the spelling's base cost a
 * second (INT-discounted), casts a held volley or stream again at its interval, and keeps the server told the key is
 * down. When the held step comes later in the spell, nothing drains until its area is out ({@link
 * RuneSpellLauncher#heldAreaOut}). Letting go, running dry or the area ending lets the spell go. One spell at a time.
 */
final class HeldCast {

    /** Extra seconds a held area may take to appear (the trip to the server and back) before the hold gives up. */
    private static final float APPEAR_SLACK = 1.5f;

    private final RuneSpellLauncher launcher;
    private RuneCast cast;
    private int slot;
    private boolean keyDown;
    private float elapsed;
    private float sinceVolley;
    private float sinceReport;
    /** A later step's area has been out: once it is gone the hold is over. */
    private boolean areaSeen;

    HeldCast(RuneSpellLauncher launcher) {
        this.launcher = launcher;
    }

    /** The slot's press cast {@code cast}; holds it when there is something to hold. */
    void begin(int slot, RuneCast cast) {
        if (!cast.plan().held()) return;
        this.cast = cast;
        this.slot = slot;
        keyDown = true;
        elapsed = 0f;
        sinceVolley = 0f;
        sinceReport = 0f;
        areaSeen = false;
    }

    boolean active() {
        return cast != null;
    }

    /** Whether {@code slot}'s cast key is down this frame. */
    void setHeld(int slot, boolean held) {
        if (slot == this.slot) keyDown = held;
    }

    void tick(float deltaTime, Player caster) {
        if (cast == null) return;
        float dt = Float.isFinite(deltaTime) && deltaTime > 0f ? deltaTime : 0f;
        elapsed += dt;
        RuneEffect first = cast.plan().first();
        boolean wanted = keyDown || (first.form() == SpellStep.Form.STREAM && elapsed < RUNE_STREAM_TICK);
        if (!wanted || !sustained(dt, first, caster)) {
            end(caster);
            return;
        }
        sinceReport += dt;
        if (sinceReport >= RUNE_HOLD_REPORT_INTERVAL) {
            sinceReport = 0f;
            launcher.hold(caster, cast.id(), true);
        }
        if (first.held() && !first.heldArea()) {
            sinceVolley += dt;
            while (sinceVolley >= first.interval()) {
                sinceVolley -= first.interval();
                launcher.cast(caster, cast);
            }
        }
    }

    /** Pays for this frame of holding; false when there is no mana for it, or nothing (left) to hold. */
    private boolean sustained(float dt, RuneEffect first, Player caster) {
        if (!first.held()) {
            boolean out = launcher.heldAreaOut(caster, cast.id());
            if (!out) return !areaSeen && elapsed <= cast.plan().secondsToHeld() + APPEAR_SLACK;
            areaSeen = true;
        }
        return caster.getManaController().trySpend(drainPerSecond(caster) * dt);
    }

    /** Mana the spell burns per second, after the caster's INT discount (never below the spell floor). */
    float drainPerSecond(Player caster) {
        return SpellCost.manaPaid(cast.pattern().baseManaCost() * RUNE_HELD_MANA_FRACTION,
                caster.getCharacterStats().getIntelligence(), 1f);
    }

    private void end(Player caster) {
        launcher.hold(caster, cast.id(), false);
        cast = null;
    }

    /** The arm held out for a stream; {@link PlayerGesture#NONE} for anything else. */
    PlayerGesture gesture() {
        if (cast == null || cast.plan().first().form() != SpellStep.Form.STREAM) return PlayerGesture.NONE;
        return PlayerGesture.holdOf(RuneCone.of(cast.plan().first().element()));
    }

    /** Lets the spell go now, whatever the key does. */
    void interrupt(Player caster) {
        if (cast != null) end(caster);
    }

    /** Drops the hold without a word (world reload). */
    void reset() {
        cast = null;
    }
}
