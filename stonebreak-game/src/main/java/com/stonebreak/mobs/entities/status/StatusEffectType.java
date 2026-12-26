package com.stonebreak.mobs.entities.status;

/**
 * Kinds of timed debuffs that can be applied to a {@link com.stonebreak.mobs.entities.LivingEntity}.
 * Kept intentionally small — only the effects the Berserker's and Ranger's abilities actually produce.
 */
public enum StatusEffectType {
    /** Damage-over-time. {@code magnitude} is damage per second. */
    BURNING,
    /** Prevents AI/movement updates while active. {@code magnitude} is unused. */
    STUNNED,
    /** Increases incoming damage. {@code magnitude} is a fractional bonus (e.g. 0.35 = +35% damage taken). */
    ARMOR_BREAK,
    /** Damage-over-time. {@code magnitude} is damage per second. */
    BLEED,
    /** Suppresses locomotion (AI keeps running) while active. {@code magnitude} is unused. */
    ROOT,
    /** Increases incoming damage from all sources. {@code magnitude} is a fractional bonus (e.g. 0.25 = +25% damage taken). */
    EXPOSED,
    /** Reduces movement speed. {@code magnitude} is a fractional reduction (e.g. 0.6 = 60% slower). */
    CRIPPLE,
    /**
     * Increases incoming magical damage while active. {@code magnitude} is a fractional
     * bonus (e.g. 0.20 = +20% magical damage taken). Refreshes on reapplication.
     */
    AMPLIFIED,
    /**
     * The next arcane spell hit deals bonus damage, then consumes the mark — one proc per
     * application. {@code magnitude} is unused (the bonus is a global constant).
     */
    SPELLMARKED,
    /**
     * Adds a fractional attack hesitation delay (Illusionist Doubt). {@code magnitude} is the
     * delay in seconds applied per stack; stacks are tracked player-side in DoubtController and
     * this effect is refreshed whenever Doubt stacks change.
     */
    SHAKEN,
    /**
     * Marks a creature as visible through terrain (an Illusionist's destroyed decoy, a Luminosity rune).
     * {@code magnitude} is unused; the presence of the effect drives the through-terrain render outline.
     * What is revealed cannot hide: it strips {@link #VEILED} and {@link #EYES_DARK} and keeps them off.
     */
    REVEALED,
    /**
     * Caught off guard by a stealthed attacker. While active, attackers gain bonus crit chance
     * against this target (see the stealth class config). {@code magnitude} is unused. Duration-based;
     * also cleared when the target becomes ALERTED.
     */
    FLAT_FOOTED,
    /**
     * Wrapped in the Vestige's veil: drawn almost see-through, only its eyes still faintly glowing.
     * {@code magnitude} is unused. Replicated like any effect, which is how clients learn to fade it.
     */
    VEILED,
    /**
     * Just threw down a smokescreen. {@code magnitude} is unused; clients puff smoke on the rising
     * edge of this effect, so it only needs to last long enough to replicate.
     */
    SMOKESCREEN,
    /**
     * The Vestige has dimmed its eyes: veiled, they no longer glow through, so a player tracking it
     * loses it entirely. {@code magnitude} is unused. Replicated so clients draw the eyes dark.
     */
    EYES_DARK,
    /**
     * Rotting from a Blight rune spell: damage-over-time. {@code magnitude} is damage per second.
     * Server-applied only (rune spells are simulated there). Fire burns it away: {@link #BURNING}
     * clears it and, while it burns, keeps it off.
     */
    BLIGHTED,
    /**
     * Soaked by a Water rune or by rain: Electricity jumps between soaked creatures. {@code magnitude} unused.
     * Refreshes on reapplication.
     */
    SOAKED
}
