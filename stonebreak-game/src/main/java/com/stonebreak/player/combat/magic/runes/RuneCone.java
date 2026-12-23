package com.stonebreak.player.combat.magic.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_CANTRIP_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_CANTRIP_SWEEP_DAMAGE;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_HALF_ANGLE;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_MANA_PER_SECOND;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_MIN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_TICK;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_HALF_ANGLE;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_MANA_PER_SECOND;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_MIN_SECONDS;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_SPLASH_SPRAY_TICK;
import static com.stonebreak.player.PlayerConstants.RUNE_STREAM_HALF_ANGLE;
import static com.stonebreak.player.PlayerConstants.RUNE_STREAM_RANGE;
import static com.stonebreak.player.PlayerConstants.RUNE_STREAM_TICK;

/**
 * A cone channelled off the left palm for as long as the cast key is held. Fire and Water have cantrips that are
 * cones (the Ember's flame, the Splash's spray); every element has one for spell slots' streams (an element with
 * Duration and no shape rune), which take only its shape from here. A cantrip's caster drains {@link #manaPerSecond()} and sends one sweep every
 * {@link #tick()}; the server strikes what lies within {@link #range()} and {@link #halfAngle()} of the aim with the
 * element's hit. One cone per element, sent over the network as its element.
 */
public enum RuneCone {

    FLAME(RuneType.FIRE, RUNE_EMBER_FLAME_MANA_PER_SECOND, RUNE_EMBER_FLAME_TICK,
            RUNE_CANTRIP_SWEEP_DAMAGE / RUNE_CANTRIP_DAMAGE,
            RUNE_EMBER_FLAME_RANGE, RUNE_EMBER_FLAME_HALF_ANGLE, RUNE_EMBER_FLAME_MIN_SECONDS),
    SPRAY(RuneType.WATER, RUNE_SPLASH_SPRAY_MANA_PER_SECOND, RUNE_SPLASH_SPRAY_TICK,
            RUNE_CANTRIP_SWEEP_DAMAGE / RUNE_CANTRIP_DAMAGE,
            RUNE_SPLASH_SPRAY_RANGE, RUNE_SPLASH_SPRAY_HALF_ANGLE, RUNE_SPLASH_SPRAY_MIN_SECONDS),
    ARCS(RuneType.ELECTRICITY),
    GALE(RuneType.WIND),
    FORCE(RuneType.KINETIC),
    RAYS(RuneType.LUMINOSITY),
    MIASMA(RuneType.BLIGHT);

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

    /** A cone only spell slots channel (no cantrip): its shape alone matters. */
    RuneCone(RuneType element) {
        this(element, 0f, RUNE_STREAM_TICK, 0f, RUNE_STREAM_RANGE, RUNE_STREAM_HALF_ANGLE, 0f);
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

    /** Whether a cantrip channels it (the Ember's flame, the Splash's spray); the others are spell slots' streams. */
    public boolean isCantrip() {
        return damageFraction > 0f;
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

    /** The cone of {@code element}, or null when it is not an element. */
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
