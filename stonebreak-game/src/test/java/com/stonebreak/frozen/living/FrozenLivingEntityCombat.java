package com.stonebreak.frozen.living;

import java.util.HashMap;
import java.util.Map;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.mobs.entities.HitKind;

/** {@code LivingEntityCombat} as it was in Java (#481), without packets, numbers, sounds, the local player's credit and who takes notice. Never edit. */
final class FrozenLivingEntityCombat {

    private static final float INVULNERABILITY_DURATION = 0.5f; // 500ms after taking damage

    /**
     * What an invulnerability window blocks: further hits from the same weapon. Melee is keyed
     * on the item swung, so switching weapons lands a fresh hit; everything else (arrows, fire,
     * abilities) on its source alone ({@link FrozenLivingEntity#NO_WEAPON}); damage-over-time ticks on
     * {@link FrozenLivingEntity#DOT_TICK}, so a tick and a direct hit never block each other.
     */
    private record HitKey(DamageSource source, int weaponId) {}

    private final FrozenLivingEntity owner;

    /** Seconds of invulnerability left, per weapon that recently landed a hit. */
    private final Map<HitKey, Float> invulnerability = new HashMap<>();

    /**
     * Position of the most recent attacker, set per damage application. Lets knockback push
     * away from the actual attacker (e.g. a remote player on a host) instead of always the
     * local player. Null when the attacker is unknown or is the local player.
     */
    private Vector3d lastAttackerPosition;

    /**
     * Illusionist Fracture stubs. {@code bewilderedTimer} counts down while the entity is in a
     * panic/friendly-fire state; {@code forcedAttackTarget} names an entity the AI should attack
     * next instead of its normal selection. Both are inert today (no hostile mob AI exists yet)
     * and will be consulted once hostile target selection is implemented.
     */
    private float bewilderedTimer;
    private FrozenLivingEntity forcedAttackTarget;

    FrozenLivingEntityCombat(FrozenLivingEntity owner) {
        this.owner = owner;
    }

    /** Counts down the post-hit invulnerability windows. */
    void updateInvulnerability(float deltaTime) {
        if (invulnerability.isEmpty()) return;
        invulnerability.replaceAll((key, seconds) -> seconds - deltaTime);
        invulnerability.values().removeIf(seconds -> seconds <= 0f);
    }

    /** Ticks the Illusionist Bewildered/panic timer; clears the forced target when it lapses. */
    void updateBewildered(float deltaTime) {
        if (bewilderedTimer > 0f) {
            bewilderedTimer -= deltaTime;
            if (bewilderedTimer <= 0f) {
                bewilderedTimer = 0f;
                forcedAttackTarget = null;
            }
        }
    }

    /**
     * Authoritative damage application.
     *
     * <p>On a network shadow this never mutates local state: the authoritative entity lives
     * on the server, so the hit is forwarded as an {@code EntityDamageC2S} intent. The damage
     * number comes back with the server's {@code KillCreditS2C} and the hurt voice as a
     * {@code SoundEventS2C}, so hits the server rejects (i-frames, range) show nothing. (Mutating the shadow would also
     * wedge it permanently invulnerable — shadows never tick, so i-frames would never expire.)
     *
     * @param roll              the damage, and whether it was a critical hit (shown with its number)
     * @param weaponId          item id of the melee weapon swung, or {@link FrozenLivingEntity#NO_WEAPON};
     *                          the invulnerability window only blocks that same weapon
     * @param attackerPos       authoritative attacker position for knockback direction, or
     *                          null when unknown (then no knockback)
     * @param creditLocalPlayer whether PLAYER-source stats/XP credit the local player; the
     *                          server passes false for remote attackers so the host isn't
     *                          credited for their kills
     * @param kind              on a shadow, which server rules validate the forwarded intent
     * @return whether the hit counted: forwarded to the server for a shadow (no network id,
     *         e.g. a remote player, means it was dropped), applied for a local entity
     *         (false when dead or invulnerable to this weapon)
     */
    boolean damage(DamageRoll roll, DamageSource source, DamageType type, int weaponId,
                   Vector3dc attackerPos, boolean creditLocalPlayer, HitKind kind) {
        float amount = roll.amount();
        float resistance = owner.getType().resistance(type);
        if (owner.isNetworkShadow()) {
            if (owner.getNetworkId() < 0 || !(amount > 0f)) {
                return false;
            }
            // No predicted damage number / hurt voice: the server may refuse the hit
            // (range, cooldown, the real mob's i-frames). The number comes from its result
            // (KillCreditS2C); the voice from the hit itself, replicated to everyone near.
            owner.sent("hit " + roll.amount() + source + type + kind);
            return true;
        }
        HitKey key = new HitKey(source, weaponId);
        if (!owner.alive || invulnerability.containsKey(key)) return false;
        float effectiveAmount = amount * owner.getIncomingDamageMultiplier(source) * resistance;
        if (source == DamageSource.ARCANE && weaponId != FrozenLivingEntity.DOT_TICK) { // a mark waits for a spell hit
            effectiveAmount *= owner.statusEffects().consumeSpellmark();
        }
        owner.applyBaseDamage(effectiveAmount);
        invulnerability.put(key, INVULNERABILITY_DURATION);
        owner.struck(effectiveAmount, source);
        lastAttackerPosition = attackerPos != null ? new Vector3d(attackerPos) : null;
        owner.onDamage(effectiveAmount, source);
        return true;
    }

    /**
     * Applies knockback away from the attacking player. Without a known attacker there is no
     * direction to push in, so there is no knockback — never a guess from the client's local
     * player, which is another thread's state when this runs on the server tick (#340).
     */
    void applyPlayerKnockback() {
        Vector3d attackerPos = lastAttackerPosition;
        if (attackerPos == null) {
            return;
        }
        Vector3f knockbackDir = com.stonebreak.util.Positions.offset(attackerPos, owner.position);
        knockbackDir.y = 0;
        if (knockbackDir.length() > 0.01f) {
            knockbackDir.normalize();
            owner.applyKnockback(knockbackDir, 3.0f, 1.5f);
        }
    }

    /** World position of the most recent attacker (null if unknown / the local player). */
    Vector3d getLastAttackerPosition() { return lastAttackerPosition; }

    /** Puts this entity into the Bewildered panic state for {@code duration} seconds. */
    void setBewildered(float duration) {
        this.bewilderedTimer = Math.max(this.bewilderedTimer, duration);
    }

    /** True while this entity is panicked (Fracture at full Doubt). */
    boolean isBewildered() { return bewilderedTimer > 0f; }

    void setForcedAttackTarget(FrozenLivingEntity target) { this.forcedAttackTarget = target; }
    FrozenLivingEntity getForcedAttackTarget() { return forcedAttackTarget; }
}
