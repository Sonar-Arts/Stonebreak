package com.stonebreak.player.combat.arcanist;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LightOrb;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.rendering.models.entities.BodySockets;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The Glint cantrip's (Luminosity) "launch": nothing flies at a target. An orb of light leaves the caster's index
 * fingertip and floats up to the top right of the view ({@link LightOrb}), where it shines for
 * {@value com.stonebreak.player.PlayerConstants#RUNE_LIGHT_ORB_SECONDS} s; casting again while it shines refreshes
 * its time. The server summons it (replicated to everyone); with no session, a local orb. The compiled effect's
 * damage and reach mean nothing to a light and are ignored.
 */
final class LightOrbLauncher implements RuneSpellLauncher {

    /** How far past the index fingertip the orb starts, blocks (clear of the drawn finger). */
    private static final double FINGERTIP_LIFT = 0.03;
    /** Without a posed hand, the orb starts this far ahead of the eye. */
    private static final double EYE_AHEAD = 0.5;

    @Override
    public boolean launch(Player caster, RuneEffect effect) {
        Vector3f look = caster.getCamera().getFront();
        Vector3d at = caster.getRaycastEngine().eyeOrigin().fma(EYE_AHEAD, new Vector3d(look.x, look.y, look.z));
        return summon(caster, at);
    }

    @Override
    public boolean launchFromHand(Player caster, RuneEffect effect, PlayerGesture.Hand hand) {
        Vector3d tip = BodySockets.leftIndexTip(caster, FINGERTIP_LIFT, new Vector3d());
        return tip != null ? summon(caster, tip) : launch(caster, effect);
    }

    private static boolean summon(Player caster, Vector3d at) {
        if (MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_LIGHT_ORB, at, new Vector3f())) {
            return true;
        }
        EntityManager em = Game.getEntityManager();
        if (em == null) return false;
        LightOrb shining = em.lightOrbOf(-1);
        if (shining != null) return shining.refresh();
        em.spawnLightOrb(at, (eye, look) -> {
            if (caster.isDead()) return false;
            eye.set(caster.getRaycastEngine().eyeOrigin());
            look.set(caster.getCamera().getFront());
            return true;
        });
        return true;
    }
}
