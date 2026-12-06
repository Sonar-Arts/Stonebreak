package com.stonebreak.player.combat.magic.runes;

/**
 * A runic spell resolved into numbers: what one cast does in the world. Built by
 * {@link RuneEffectCompiler}; carried to the server in the spawn intent.
 *
 * @param element      the element rune, which picks the on-hit effect
 * @param damage       damage of the hit (impact or burst)
 * @param range        how far the bolt flies; 0 means no bolt, the spell bursts at the caster
 * @param radius       area of the hit; 0 means a single target
 * @param zoneDuration seconds a lingering zone stays after the hit; 0 means none
 * @param pulseDamage  damage of each zone pulse
 */
public record RuneEffect(RuneType element, float damage, float range, float radius,
                         float zoneDuration, float pulseDamage) {

    public boolean isBolt() {
        return range > 0f;
    }

    public boolean leavesZone() {
        return zoneDuration > 0f;
    }
}
