package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.SpellCost;

/**
 * A cantrip channelled as a {@link RuneCone} (the Ember's flame, the Splash's spray). The press pays and commits the
 * cast like any cantrip and starts the wind-up gesture; at its release the cone starts and runs for as long as the
 * cast key stays held and the mana lasts (the hold gesture loops on the body), draining {@link RuneCone#manaPerSecond()}
 * (INT-discounted) and sweeping the cone every {@link RuneCone#tick()}. A key let go during the wind-up still throws
 * {@link RuneCone#minSeconds()} of it (the cast was paid). Afterwards the arm rests {@link WindupLauncher#REST_SECONDS}
 * so remote bodies see it end.
 */
final class ConeChannel implements GestureLauncher {

    private enum Phase { IDLE, WINDUP, RUNNING, REST }

    private final RuneSpellLauncher inner;
    private final RuneCone cone;
    private final PlayerGesture windup;
    private final PlayerGesture hold;
    private Phase phase = Phase.IDLE;
    /** Seconds into the phase (the wind-up's clock runs on through the cone, for the gesture switch). */
    private float elapsed;
    private float runSeconds;
    private float sinceSweep;
    private float sweepDamage;
    private boolean held;

    /** {@code cone} cast with {@code windup}, then held with the looping {@code hold}, sent through {@code inner}. */
    ConeChannel(RuneSpellLauncher inner, RuneCone cone, PlayerGesture windup, PlayerGesture hold) {
        this.inner = inner;
        this.cone = cone;
        this.windup = windup;
        this.hold = hold;
    }

    /** Starts the wind-up of the cast {@code effect} (its damage sets each sweep's); false while busy. */
    @Override
    public boolean launch(Player caster, RuneEffect effect) {
        if (phase != Phase.IDLE) return false;
        sweepDamage = effect.damage() * cone.damageFraction();
        phase = Phase.WINDUP;
        elapsed = 0f;
        held = true; // launched by the press: the key is down
        return true;
    }

    @Override
    public void setHeld(boolean held) {
        this.held = held;
    }

    @Override
    public void tick(float deltaTime, Player caster) {
        if (phase == Phase.IDLE) return;
        float dt = Float.isFinite(deltaTime) && deltaTime > 0f ? deltaTime : 0f;
        elapsed += dt;
        switch (phase) {
            case WINDUP -> {
                if (elapsed >= windup.releaseSeconds()) {
                    phase = Phase.RUNNING;
                    runSeconds = 0f;
                    sinceSweep = 0f;
                    inner.cone(caster, cone, sweepDamage); // the first sweep leaves with the push
                }
            }
            case RUNNING -> {
                runSeconds += dt;
                boolean wanted = held || runSeconds < cone.minSeconds();
                if (!wanted || !caster.getManaController().trySpend(drainPerSecond(caster) * dt)) {
                    phase = Phase.REST;
                    elapsed = 0f;
                    return;
                }
                sinceSweep += dt;
                while (sinceSweep >= cone.tick()) {
                    sinceSweep -= cone.tick();
                    inner.cone(caster, cone, sweepDamage);
                }
            }
            case REST -> {
                if (elapsed >= WindupLauncher.REST_SECONDS) phase = Phase.IDLE;
            }
            default -> {
            }
        }
    }

    /** Mana the cone burns per second, after the caster's INT discount (never below the spell floor). */
    float drainPerSecond(Player caster) {
        return SpellCost.manaPaid(cone.manaPerSecond(), caster.getCharacterStats().getIntelligence(), 1f);
    }

    @Override
    public boolean busy() {
        return phase != Phase.IDLE;
    }

    /** The rune gathering in the hand before the cone: every other cast waits for it. */
    @Override
    public boolean winding() {
        return phase == Phase.WINDUP;
    }

    /** The wind-up clip plays to its end (the push settles into the hold pose), then the hold loops. */
    @Override
    public PlayerGesture gesture() {
        return switch (phase) {
            case WINDUP -> windup;
            case RUNNING -> elapsed < windup.seconds() ? windup : hold;
            default -> PlayerGesture.NONE;
        };
    }

    @Override
    public void reset() {
        phase = Phase.IDLE;
        held = false;
    }
}
