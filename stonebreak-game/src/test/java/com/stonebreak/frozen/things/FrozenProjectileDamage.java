package com.stonebreak.frozen.things;

import com.stonebreak.mobs.entities.*;

import com.stonebreak.core.Game;
import com.stonebreak.items.weapon.DamageRoll;

/**
 * Damage application for projectile/ability entities, attribution-aware for the two-world
 * model. Projectiles now simulate on the AUTHORITATIVE server world, where the old
 * {@code le.damage(amount, source)} 2-arg path would silently credit the HOST's local
 * player for every hit (its default {@code creditLocalPlayer=true} resolves the Game
 * singleton). This helper:
 * <ul>
 *   <li>credits the local player directly only in local-fallback mode (projectile living
 *       in the rendered world — no session);</li>
 *   <li>on the server, routes the credit to the launching player via
 *       {@code KillCreditS2C} using the projectile's {@code ownerPlayerId} (set by
 *       {@code ServerEntityHandler.handleProjectileSpawn}).</li>
 * </ul>
 */
public final class FrozenProjectileDamage {

    private FrozenProjectileDamage() {}

    /** Deal {@code roll} from {@code projectile} to {@code target} with correct credit. */
    public static void deal(FrozenEntity projectile, LivingEntity target, DamageRoll roll,
                            LivingEntity.DamageSource source) {
        deal(projectile.getWorld(), projectile.getOwnerPlayerId(), target, roll, source);
    }

    /**
     * Deal {@code roll} to {@code target} in {@code world} from a spell with no entity of its own (the Ember
     * cantrip's flame sweep), crediting player {@code ownerPlayerId} (-1 = nobody) as {@link #deal(FrozenEntity,
     * LivingEntity, DamageRoll, LivingEntity.DamageSource)} credits a projectile's owner. Returns the health it cost.
     */
    public static float deal(com.stonebreak.world.World world, int ownerPlayerId, LivingEntity target, DamageRoll roll,
                            LivingEntity.DamageSource source) {
        return deal(world, ownerPlayerId, target, roll, source, LivingEntity.NO_WEAPON);
    }

    /**
     * As {@link #deal(com.stonebreak.world.World, int, LivingEntity, DamageRoll, LivingEntity.DamageSource)}, with the
     * invulnerability window of {@code hitKey} (e.g. {@link LivingEntity#CHAIN_JUMP}) rather than a direct hit's.
     *
     * @return the health it cost; 0 when the target was still invulnerable
     */
    public static float deal(com.stonebreak.world.World world, int ownerPlayerId, LivingEntity target, DamageRoll roll,
                            LivingEntity.DamageSource source, int hitKey) {
        boolean localFallback = Game.getWorld() == world;
        float healthBefore = target.getHealth();
        target.damage(roll, source, source.defaultDamageType(), hitKey, null, localFallback);
        float dealt = healthBefore - Math.max(0f, target.getHealth());
        if (localFallback) {
            // No server to send a KillCreditS2C (the battle-test arena): the local player shot
            // it, so the arrow's Quarry/Study hook runs here, on the main thread that ticks
            // this world. The number and voice already came from the local damage above.
            com.stonebreak.player.Player player = Game.getPlayer();
            if (player != null && dealt > 0f && source == LivingEntity.DamageSource.ARROW) {
                player.getRangerAbilities().onPlayerArrowHit(player, target);
            }
        } else if (ownerPlayerId >= 0) {
            if (dealt > 0f) {
                com.stonebreak.network.MultiplayerSession.sendKillCredit(
                    ownerPlayerId, target, dealt, !target.isAlive(), source, roll);
            }
        }
        return dealt;
    }
}
