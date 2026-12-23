package com.stonebreak.mobs.entities;

import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;
import com.stonebreak.player.interaction.RaycastEngine;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The local player's swing at someone else's Glint orb of light: the swing puts it out when the orb is the first
 * thing under the crosshair within melee reach (before any creature behind it). The server checks the blow again
 * and puts its orb out ({@code ServerEntityHandler}); with no session the local orb goes out at once.
 */
public final class LightOrbStrike {

    private LightOrbStrike() {
    }

    /**
     * Strikes the orb under {@code player}'s crosshair, if one is nearer than {@code creature} (the creature the
     * swing would otherwise hit, or null). Never the player's own orb. True when the swing went to an orb.
     */
    public static boolean tryMelee(Player player, EntityManager em, LivingEntity creature) {
        if (player == null || em == null) return false;
        Vector3d eye = player.getRaycastEngine().eyeOrigin();
        Vector3f dir = player.getCamera().getFront();
        int me = MultiplayerSession.localPlayerId();
        LightOrb hit = null;
        float nearest = RaycastEngine.ENTITY_ATTACK_RANGE;
        for (LightOrb orb : LightOrb.lit()) {
            if (!orb.isAlive() || orb.isShattered() || orb.getOwnerPlayerId() == me) continue;
            float t = orb.getBoundingBox().rayIntersect(eye, dir);
            if (t < nearest) {
                nearest = t;
                hit = orb;
            }
        }
        if (hit == null) return false;
        if (creature != null && creature.getHitBox().rayIntersect(eye, dir) < nearest) return false;
        if (hit.isNetworkShadow()) {
            MultiplayerSession.onLocalEntityDamage(hit, DamageRoll.plain(1f), LivingEntity.DamageSource.PLAYER,
                    DamageType.BLUNT, HitKind.MELEE);
        } else {
            hit.shatter();
        }
        return true;
    }
}
