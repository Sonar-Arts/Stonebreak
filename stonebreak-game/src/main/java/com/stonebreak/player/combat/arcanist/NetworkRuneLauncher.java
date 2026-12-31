package com.stonebreak.player.combat.arcanist;

import com.stonebreak.util.SimClock;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityAttributes;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.RuneConeSweep;
import com.stonebreak.mobs.entities.RuneSpellRunner;
import com.stonebreak.mobs.entities.RuneZone;
import com.stonebreak.mobs.entities.runes.RuneHold;
import com.stonebreak.mobs.entities.runes.ZoneCrawl;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.entity.RuneCastC2S;
import com.stonebreak.network.packet.entity.RuneHoldC2S;
import com.stonebreak.player.Player;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.SpellStep;
import com.stonebreak.rendering.models.entities.BodySockets;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Launches runic spells as server-authoritative spawns (replicated to everyone), with a local
 * spawn only when there is no session. A spell slot sends its whole spelling ({@link #cast}); a cantrip's bolt leaves
 * from the eye along the aim, or from the hand ({@link #launchFromHand}).
 */
public final class NetworkRuneLauncher implements RuneSpellLauncher {

    public static final NetworkRuneLauncher INSTANCE = new NetworkRuneLauncher();

    private NetworkRuneLauncher() {
    }

    /** The cast key of the local player's spells when there is no session to hold it. */
    private final RuneHold localHold = new RuneHold();

    @Override
    public boolean launch(Player caster, RuneEffect e) {
        Vector3f dir = caster.getRaycastEngine().aimDirection();
        return launchBolt(aheadOfEye(caster, dir), dir, e);
    }

    /**
     * A bolt leaves the eye along the aim, a stream the left palm, a ring the chest; an area lies where the caster
     * stands. The server plays the spell out from there (the local world, without a session).
     */
    @Override
    public boolean cast(Player caster, RuneCast cast) {
        Vector3f dir = new Vector3f(caster.getRaycastEngine().aimDirection());
        Vector3d from = switch (cast.plan().first().form()) {
            case BOLT -> new Vector3d(caster.getRaycastEngine().eyeOrigin());
            case RING -> new Vector3d(caster.getPosition()).add(0, RING_HEIGHT, 0);
            case BURST, BLAST -> new Vector3d(caster.getPosition()).add(0, ZoneCrawl.HOVER, 0);
            case STREAM -> {
                Vector3d palm = new Vector3d();
                coneRay(caster, RuneCone.of(cast.plan().first().element()).range(), palm, dir);
                yield palm;
            }
        };
        if (MultiplayerSession.sendRuneSpell(new RuneCastC2S(cast.id(), from.x, from.y, from.z, dir.x, dir.y, dir.z,
                cast.mods().damageMult(), cast.mods().overloaded(), cast.pattern().runes()))) {
            return true;
        }
        EntityManager em = Game.getEntityManager();
        if (em == null) return false;
        if (cast.plan().held() && !localHold.holding(cast.id(), SimClock.nanoTime())) {
            localHold.begin(cast, SimClock.nanoTime());
        }
        RuneSpellRunner.cast(Game.getWorld(), em, cast, localCaster(caster), from, dir);
        return true;
    }

    @Override
    public void hold(Player caster, int castId, boolean holding) {
        if (MultiplayerSession.sendRuneSpell(new RuneHoldC2S(castId, holding))) return;
        RuneCast letGo = localHold.report(castId, holding, SimClock.nanoTime());
        EntityManager em = Game.getEntityManager();
        if (letGo != null && em != null && letGo.plan().first().form() == SpellStep.Form.STREAM) {
            RuneSpellRunner.afterStream(Game.getWorld(), em, letGo, localCaster(caster));
        }
    }

    @Override
    public boolean heldAreaOut(Player caster, int castId) {
        EntityManager em = Game.getEntityManager();
        if (em == null) return false;
        int playerId = MultiplayerSession.localPlayerId();
        for (Entity e : em.getAllEntities()) {
            if (e instanceof RuneZone zone && zone.isAlive() && zone.isHeld() && zone.getOwnerPlayerId() == playerId
                    && zone.getCastId() == castId) {
                return true;
            }
        }
        return false;
    }

    private RuneSpellRunner.Caster localCaster(Player caster) {
        return new RuneSpellRunner.Caster(-1, (eye, look) -> {
            if (caster.isDead()) return false;
            eye.set(caster.getRaycastEngine().eyeOrigin());
            look.set(caster.getCamera().getFront());
            return true;
        }, localHold);
    }

    private static Vector3d aheadOfEye(Player caster, Vector3f dir) {
        return new Vector3d(caster.getRaycastEngine().eyeOrigin()).add(dir.x * 0.5, dir.y * 0.5, dir.z * 0.5);
    }

    /**
     * A bolt leaves the left hand as the caster sees it (first-person hand, else the body's): the palm, or the index
     * fingertip of a finger gun; aimed to cross the crosshair line at the bolt's reach so it lands where the eye aims;
     * without a posed hand, from the eye.
     */
    @Override
    public boolean launchFromHand(Player caster, RuneEffect e, PlayerGesture.Hand hand) {
        Vector3d palm = hand == PlayerGesture.Hand.INDEX_TIP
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
        RuneConeSweep.sweep(Game.getWorld(), em, -1, cone, from, dir, damage,
                EntityAttributes.getModifier(caster.getCharacterStats().getIntelligence()));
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
        from.set(aheadOfEye(caster, aim));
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

    /** How far above the caster's feet a ring of bolts leaves, blocks. */
    private static final double RING_HEIGHT = 1.0;

    /** Where a hand-launched bolt's aim crosses the crosshair line at the least, blocks (short-reach spells). */
    private static final float HAND_AIM_MIN_REACH = 8f;

    private static boolean launchBolt(Vector3d from, Vector3f dir, RuneEffect e) {
        if (MultiplayerSession.sendProjectileSpawn(ProjectileSpawnC2S.KIND_RUNE_BOLT, from, dir,
                e.element().ordinal(), e.damage(), e.range())) {
            return true;
        }
        EntityManager em = Game.getEntityManager();
        if (em == null) return false;
        em.spawnRuneBolt(from, dir, e);
        return true;
    }
}
