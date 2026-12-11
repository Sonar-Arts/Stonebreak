package com.stonebreak.player.combat.arcanist;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.rendering.models.entities.BodySockets;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Launches runic spells as server-authoritative spawns (replicated to everyone), with a local
 * spawn only when there is no session. A bolt leaves from the eye along the aim (a wind-up cast's from
 * the hand, {@link #launchFromHand}); a spell without Projectile runes lands where the caster stands.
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
            return launchBolt(from, dir, e);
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

    /**
     * A bolt leaves the left hand as the caster sees it (first-person hand, else the body's): the palm, or the index
     * fingertip of a finger gun; aimed to cross the crosshair line at the bolt's reach so it lands where the eye aims;
     * without a posed hand, from the eye.
     */
    @Override
    public boolean launchFromHand(Player caster, RuneEffect e, PlayerGesture.Hand hand) {
        Vector3d palm = !e.isBolt() ? null
                : hand == PlayerGesture.Hand.INDEX_TIP
                ? BodySockets.leftIndexTip(caster, FINGERTIP_MUZZLE, new Vector3d())
                : BodySockets.viewedPoint(caster, BodySockets.PALM_LEFT, new Vector3d());
        Vector3f dir = palm == null ? null : aimFrom(caster, palm, Math.max(e.range(), HAND_AIM_MIN_REACH));
        if (dir == null) return launch(caster, e);
        return launchBolt(palm, dir, e);
    }

    /**
     * One sweep of a channelled cone (flame or spray) from the left palm as the caster sees it, aimed to cross the
     * crosshair line at the cone's reach; from just ahead of the eye when no hand is posed. The server strikes what it
     * reaches (a local sweep when there is no session).
     */
    @Override
    public boolean cone(Player caster, RuneCone cone, float damage) {
        Vector3d from = new Vector3d();
        Vector3f dir = coneRay(caster, cone.range(), from, new Vector3f());
        if (MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_RUNE_CONE, from, dir, damage,
                cone.element().ordinal())) {
            return true;
        }
        EntityManager em = Game.getEntityManager();
        if (em == null) return false;
        com.stonebreak.mobs.entities.RuneConeSweep.sweep(Game.getWorld(), em, -1, cone, from, dir, damage);
        return true;
    }

    /**
     * Where the caster's channelled cone leaves ({@code from}: the left palm as seen, else just ahead of the eye) and
     * its unit direction ({@code dir}, returned): toward the crosshair line at the cone's {@code reach}. Shared by the
     * sweep and the cone's look, so the flame or spray drawn is the one that strikes.
     */
    public static Vector3f coneRay(Player caster, float reach, Vector3d from, Vector3f dir) {
        Vector3d palm = BodySockets.viewedPoint(caster, BodySockets.PALM_LEFT, new Vector3d());
        Vector3f aimed = palm == null ? null : aimFrom(caster, palm, reach);
        if (aimed != null) {
            from.set(palm);
            return dir.set(aimed);
        }
        Vector3f aim = caster.getRaycastEngine().aimDirection();
        from.set(caster.getRaycastEngine().eyeOrigin()).add(aim.x * 0.5, aim.y * 0.5, aim.z * 0.5);
        return dir.set(aim).normalize();
    }

    /** Unit direction from {@code hand} to the point {@code reach} out along the crosshair line; null at zero length. */
    private static Vector3f aimFrom(Player caster, Vector3d hand, float reach) {
        Vector3f aim = caster.getRaycastEngine().aimDirection();
        Vector3d target = new Vector3d(caster.getRaycastEngine().eyeOrigin()).add(aim.x * reach, aim.y * reach,
                aim.z * reach);
        Vector3f dir = new Vector3f((float) (target.x - hand.x), (float) (target.y - hand.y),
                (float) (target.z - hand.z));
        return dir.lengthSquared() < 1e-6f ? null : dir.normalize();
    }

    /** How far past the index fingertip a finger gun's bolt starts, blocks (clear of the drawn finger). */
    private static final double FINGERTIP_MUZZLE = 0.03;

    /** Where a hand-launched bolt's aim crosses the crosshair line at the least, blocks (short-reach spells). */
    private static final float HAND_AIM_MIN_REACH = 8f;

    private static boolean launchBolt(Vector3d from, Vector3f dir, RuneEffect e) {
        if (MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_RUNE_BOLT, from, dir,
                e.element().ordinal(), e.damage(), e.range(), e.radius(), e.zoneDuration(), e.pulseDamage())) {
            return true;
        }
        EntityManager em = Game.getEntityManager();
        if (em == null) return false;
        em.spawnRuneBolt(from, dir, e.element(), e.damage(), e.range(), e.radius(), e.zoneDuration(),
                e.pulseDamage());
        return true;
    }
}
