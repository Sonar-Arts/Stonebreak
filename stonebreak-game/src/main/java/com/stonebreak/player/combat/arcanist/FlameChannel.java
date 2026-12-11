package com.stonebreak.player.combat.arcanist;

import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_DAMAGE_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_MANA_PER_SECOND;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_MIN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_TICK;

import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.SpellCost;

/**
 * The Ember cantrip (Fire) as a held flamethrower. The press pays and commits the cast like any cantrip and starts
 * the wind-up ({@link PlayerGesture#CAST_EMBER}); at its release the flame starts and burns for as long as the cast
 * key stays held and the mana lasts ({@link PlayerGesture#CAST_EMBER_HOLD} loops on the body), draining
 * {@link com.stonebreak.player.PlayerConstants#RUNE_EMBER_FLAME_MANA_PER_SECOND} (INT-discounted) and sweeping the
 * cone every {@link com.stonebreak.player.PlayerConstants#RUNE_EMBER_FLAME_TICK}. A key let go during the wind-up
 * still throws {@link com.stonebreak.player.PlayerConstants#RUNE_EMBER_FLAME_MIN_SECONDS} of flame (the cast was
 * paid). After the flame the arm rests {@link WindupLauncher#REST_SECONDS} so remote bodies see it end.
 */
final class FlameChannel implements GestureLauncher {

    private enum Phase { IDLE, WINDUP, FLAME, REST }

    private static final PlayerGesture WINDUP = PlayerGesture.CAST_EMBER;
    private static final PlayerGesture HOLD = PlayerGesture.CAST_EMBER_HOLD;

    private final RuneSpellLauncher inner;
    private Phase phase = Phase.IDLE;
    /** Seconds into the phase (the wind-up's clock runs on through the flame, for the gesture switch). */
    private float elapsed;
    private float flameSeconds;
    private float sinceSweep;
    private float sweepDamage;
    private boolean held;

    FlameChannel(RuneSpellLauncher inner) {
        this.inner = inner;
    }

    /** Starts the wind-up of the cast {@code effect} (its damage sets each sweep's); false while busy. */
    @Override
    public boolean launch(Player caster, RuneEffect effect) {
        if (phase != Phase.IDLE) return false;
        sweepDamage = effect.damage() * RUNE_EMBER_FLAME_DAMAGE_FRACTION;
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
                if (elapsed >= WINDUP.releaseSeconds()) {
                    phase = Phase.FLAME;
                    flameSeconds = 0f;
                    sinceSweep = 0f;
                    inner.flame(caster, sweepDamage); // the first lick leaves with the push
                }
            }
            case FLAME -> {
                flameSeconds += dt;
                boolean wanted = held || flameSeconds < RUNE_EMBER_FLAME_MIN_SECONDS;
                if (!wanted || !caster.getManaController().trySpend(drainPerSecond(caster) * dt)) {
                    phase = Phase.REST;
                    elapsed = 0f;
                    return;
                }
                sinceSweep += dt;
                while (sinceSweep >= RUNE_EMBER_FLAME_TICK) {
                    sinceSweep -= RUNE_EMBER_FLAME_TICK;
                    inner.flame(caster, sweepDamage);
                }
            }
            case REST -> {
                if (elapsed >= WindupLauncher.REST_SECONDS) phase = Phase.IDLE;
            }
            default -> {
            }
        }
    }

    /** Mana the flame burns per second, after the caster's INT discount (never below the spell floor). */
    static float drainPerSecond(Player caster) {
        return SpellCost.manaPaid(RUNE_EMBER_FLAME_MANA_PER_SECOND, caster.getCharacterStats().getIntelligence(), 1f);
    }

    @Override
    public boolean busy() {
        return phase != Phase.IDLE;
    }

    /** The rune condensing in the hand before the flame: every other cast waits for it. */
    @Override
    public boolean winding() {
        return phase == Phase.WINDUP;
    }

    /** The wind-up clip plays to its end (the push settles into the hold pose), then the hold loops. */
    @Override
    public PlayerGesture gesture() {
        return switch (phase) {
            case WINDUP -> WINDUP;
            case FLAME -> elapsed < WINDUP.seconds() ? WINDUP : HOLD;
            default -> PlayerGesture.NONE;
        };
    }

    @Override
    public void reset() {
        phase = Phase.IDLE;
        held = false;
    }
}
