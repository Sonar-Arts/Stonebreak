package com.stonebreak.player.combat;

import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.player.Player;
import com.stonebreak.ui.worldHud.DamageNumbers;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

/**
 * Client side of a hit the SERVER applied for the local player ({@code KillCreditS2C}, #371/#374).
 * The attacker's feedback and on-hit effects run from what actually landed, not from the
 * client's prediction: a hit the server refused (range, cooldown, the real mob's i-frames)
 * sends no result, so it shows no number, plays no sound and pays out nothing.
 *
 * <ul>
 *   <li>damage number (the applied amount, multipliers included) at the server's anchor, which
 *       a lethal hit's despawn cannot take away. The hurt/death voice is not played here: the
 *       server replicates it to every player near the victim ({@code SoundEventS2C}, #344),
 *       this one included;</li>
 *   <li>melee: Rage, Quarry and T3 lifesteal via {@link Player#onMeleeHitLanded}, and the stealth
 *       break a silent kill escapes;</li>
 *   <li>arrows: the Ranger's Quarry/Study — arrows simulate on the server, so this result is
 *       the only place the shooter learns what they hit.</li>
 * </ul>
 */
public final class HitResultFeedback {

    private HitResultFeedback() {}

    /**
     * @param target the hit entity's copy on this client, or null when it is gone already
     * @param kind   null for an unknown wire value (feedback only)
     * @param crit   whether it was a critical hit
     * @param saved  whether the target's saving throw halved it
     * @param anchor where the damage number shows (the victim's head, as the server saw it)
     */
    public static void apply(Player player, LivingEntity target, LivingEntity.DamageSource source,
                             HitKind kind, float dealt, boolean killed, boolean crit, boolean saved, Vector3dc anchor) {
        // DamageNumbers keeps float world coordinates (UI-owned); narrowed at that boundary only.
        DamageNumbers.getInstance().spawn((float) anchor.x(), (float) anchor.y(), (float) anchor.z(), dealt, crit,
                saved);
        if (player == null) {
            return;
        }
        if (kind == HitKind.MELEE) {
            if (!killed) {
                // A swing breaks stealth unless it killed an unaware target outright (#321); the
                // swing itself already broke it for any other target, making this a no-op there.
                player.getStealth().onAttack(player);
            }
            player.onMeleeHitLanded(target, dealt);
        }
        if (source == LivingEntity.DamageSource.ARROW && target != null) {
            player.getRangerAbilities().onPlayerArrowHit(player, target);
        }
    }

    /** Float-anchor form kept for callers not yet on double positions (network). */
    public static void apply(Player player, LivingEntity target, LivingEntity.DamageSource source,
                             HitKind kind, float dealt, boolean killed, boolean crit, boolean saved, Vector3fc anchor) {
        apply(player, target, source, kind, dealt, killed, crit, saved,
                new org.joml.Vector3d(anchor.x(), anchor.y(), anchor.z()));
    }
}
