package com.stonebreak.player.combat.arcanist;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.player.Player;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Launches runic spells as server-authoritative spawns (replicated to everyone), with a local
 * spawn only when there is no session. A bolt leaves from the eye along the aim; a spell without
 * Projectile runes lands where the caster stands.
 */
public final class NetworkRuneLauncher implements RuneSpellLauncher {

    public static final NetworkRuneLauncher INSTANCE = new NetworkRuneLauncher();

    private NetworkRuneLauncher() {
    }

    @Override
    public boolean launch(Player caster, RuneEffect e) {
        float element = e.element().ordinal();
        if (e.isBolt()) {
            Vector3f dir = caster.getRaycastEngine().aimDirection();
            Vector3d from = new Vector3d(caster.getRaycastEngine().eyeOrigin())
                    .add(dir.x * 0.5, dir.y * 0.5, dir.z * 0.5);
            if (MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_RUNE_BOLT, from, dir,
                    element, e.damage(), e.range(), e.radius(), e.zoneDuration(), e.pulseDamage())) {
                return true;
            }
            EntityManager em = Game.getEntityManager();
            if (em == null) return false;
            em.spawnRuneBolt(from, dir, e.element(), e.damage(), e.range(), e.radius(),
                    e.zoneDuration(), e.pulseDamage());
            return true;
        }
        Vector3d at = new Vector3d(caster.getPosition()).add(0, 0.05, 0);
        if (MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_RUNE_ZONE, at, new Vector3f(),
                element, e.damage(), e.radius(), e.zoneDuration(), e.pulseDamage())) {
            return true;
        }
        EntityManager em = Game.getEntityManager();
        if (em == null) return false;
        em.spawnRuneZone(at, e.element(), e.radius(), e.damage(), e.pulseDamage(), e.zoneDuration());
        return true;
    }
}
