package com.stonebreak.player.combat.magic.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_DAMAGE_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_HALF_ANGLE;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_MANA_PER_SECOND;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_MIN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_TICK;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_DAMAGE_FRACTION;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_HALF_ANGLE;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_MANA_PER_SECOND;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_MIN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_TICK;

/**
 * A cantrip channelled as a cone off the left palm for as long as the cast key is held: the Ember's flame (Fire)
 * and the Splash's spray (Water). The caster drains {@link #manaPerSecond()} and sends one sweep every
 * {@link #tick()}; the server strikes what lies within {@link #range()} and {@link #halfAngle()} of the aim with the
 * element's hit. One cone per element, sent over the network as its element.
 */
public enum RuneCone {

    FLAME(RuneType.FIRE, RUNE_EMBER_FLAME_MANA_PER_SECOND, RUNE_EMBER_FLAME_TICK, RUNE_EMBER_FLAME_DAMAGE_FRACTION,
            RUNE_EMBER_FLAME_RANGE, RUNE_EMBER_FLAME_HALF_ANGLE, RUNE_EMBER_FLAME_MIN_SECONDS),
    SPRAY(RuneType.WATER, RUNE_SPLASH_SPRAY_MANA_PER_SECOND, RUNE_SPLASH_SPRAY_TICK, RUNE_SPLASH_SPRAY_DAMAGE_FRACTION,
            RUNE_SPLASH_SPRAY_RANGE, RUNE_SPLASH_SPRAY_HALF_ANGLE, RUNE_SPLASH_SPRAY_MIN_SECONDS);

    private final RuneType element;
    private final float manaPerSecond;
    private final float tick;
    private final float damageFraction;
    private final float range;
    private final float halfAngle;
    private final float minSeconds;

    RuneCone(RuneType element, float manaPerSecond, float tick, float damageFraction, float range, float halfAngle,
             float minSeconds) {
        this.element = element;
        this.manaPerSecond = manaPerSecond;
        this.tick = tick;
        this.damageFraction = damageFraction;
        this.range = range;
        this.halfAngle = halfAngle;
        this.minSeconds = minSeconds;
    }

    /** The element whose hit each sweep strikes with (and the cone's network form). */
    public RuneType element() {
        return element;
    }

    /** Mana drained per second while it runs, before the caster's INT discount. */
    public float manaPerSecond() {
        return manaPerSecond;
    }

    /** Seconds between sweeps (one server spawn each). */
    public float tick() {
        return tick;
    }

    /** Each sweep's hit, as a share of the cantrip's. */
    public float damageFraction() {
        return damageFraction;
    }

    /** Blocks from the palm. */
    public float range() {
        return range;
    }

    /** Degrees off the aim. */
    public float halfAngle() {
        return halfAngle;
    }

    /** Seconds it runs after the wind-up even when the key was only tapped (the cast was paid). */
    public float minSeconds() {
        return minSeconds;
    }

    /** The cone channelled with {@code element}'s cantrip, or null when that cantrip is not a cone. */
    public static RuneCone of(RuneType element) {
        for (RuneCone c : values()) if (c.element == element) return c;
        return null;
    }

    /** The shortest {@link #tick()} of any cone: what the server's spawn budget for cone sweeps allows for. */
    public static float shortestTick() {
        float t = Float.MAX_VALUE;
        for (RuneCone c : values()) t = Math.min(t, c.tick);
        return t;
    }
}
