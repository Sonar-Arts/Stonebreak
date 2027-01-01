package com.stonebreak.frozen;

import com.stonebreak.network.server.*;

import com.stonebreak.util.SimClock;
import com.stonebreak.blocks.waterSystem.WaterSubmersion;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.EntityAttributes;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.network.packet.player.PlayerHealthS2C;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.server.handlers.ServerHealthHandler;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.vehicles.Rideable;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.Collection;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * The connected roster as mob AI sees it: every player standing in the authoritative world, the
 * host included and no different from anyone else.
 *
 * <p>Installed on the headless world by {@link IntegratedServer#start}, which keeps the
 * {@code mobs} package free of network imports — the dependency flows network → mobs, as it does
 * for the spawner's anchor source. Read on the server tick thread, the same thread that writes
 * {@link ServerPlayer}'s reported transform, so no snapshot is needed.
 *
 * <p>Only players {@linkplain ServerPlayer#isLiveInWorld() live in the world} count: one still
 * handshaking sits at the {@code (0,0,0)} default, and a corpse behind the death menu should not
 * keep a herd running.
 *
 * <p>Mobs hurt players through it too (issue #343): a melee blow lands on the player it targets and
 * a mob's arrow on the player it is inside, both through the server-owned health
 * ({@link ServerHealthHandler}). Built without one (tests), hits land on nobody.
 */
public final class FrozenServerPlayerLocator implements PlayerLocator {

    /** A blow never reaches a player further than this, whatever the behaviour asked for. */
    static final float MAX_MELEE_DISTANCE = 6f;

    /** {@link ServerPlayer#gameMode()} of a creative player. */
    private static final int CREATIVE = 1;

    private final Collection<ServerPlayer> roster;
    /** Whose world sight is marched through; null (tests) sees through everything. */
    private final ServerWorldContext ctx;
    private final ServerHealthHandler health;
    /** Whether player {@code id} is asleep in a bed. */
    private final IntPredicate asleep;

    private final FrozenSightLine sight = new FrozenSightLine();

    /** @param roster a live view of the connected players ({@link ServerWorldContext#players()}) */
    public FrozenServerPlayerLocator(Collection<ServerPlayer> roster) {
        this(roster, null, null);
    }

    /** A locator whose hits land on the server-owned health in {@code health}. */
    public FrozenServerPlayerLocator(Collection<ServerPlayer> roster, ServerWorldContext ctx,
                               ServerHealthHandler health) {
        this(roster, ctx, health, id -> false);
    }

    /** A locator that also knows who sleeps: nobody is carried off out of their bed. */
    public FrozenServerPlayerLocator(Collection<ServerPlayer> roster, ServerWorldContext ctx,
                               ServerHealthHandler health, IntPredicate asleep) {
        this.roster = roster;
        this.ctx = ctx;
        this.health = health;
        this.asleep = asleep;
    }

    @Override
    public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
        ServerPlayer nearest = nearest(from);
        return nearest == null ? null : out.set(nearest.x(), nearest.y(), nearest.z());
    }

    @Override
    public boolean nearestPlayerSprinting(Vector3dc from) {
        ServerPlayer nearest = nearest(from);
        return nearest != null && nearest.isSprinting();
    }

    @Override
    public float nearestPlayerLoudness(Vector3dc from) {
        ServerPlayer nearest = nearest(from);
        return nearest != null ? nearest.movementLoudness() : 0f;
    }

    @Override
    public boolean nearestPlayerStealthed(Vector3dc from) {
        ServerPlayer nearest = nearest(from);
        return nearest != null && nearest.isStealthed();
    }

    /** Nothing solid between {@code eye} and the nearest player's chest. */
    @Override
    public boolean canSeeNearestPlayer(Vector3dc from, Vector3dc eye) {
        return canSee(nearest(from), eye, false);
    }

    @Override
    public void forEachPlayer(Vector3dc from, float radius, Consumer<SensedPlayer> sink) {
        float radiusSq = radius * radius;
        for (ServerPlayer player : roster) {
            if (!player.isLiveInWorld()) {
                continue;
            }
            Vector3d position = new Vector3d(player.x(), player.y(), player.z());
            if (position.distanceSquared(from) <= radiusSq) {
                sink.accept(new SensedPlayer(player.playerId(), position, player.movementLoudness(),
                        player.isStealthed(), player.stealthSkill()));
            }
        }
    }

    @Override
    public Vector3d playerPosition(int id, Vector3dc from, Vector3d out) {
        ServerPlayer player = byId(id, from);
        return player == null ? null : out.set(player.x(), player.y(), player.z());
    }

    @Override
    public boolean canSeePlayer(int id, Vector3dc from, Vector3dc eye) {
        return canSee(byId(id, from), eye, false);
    }

    @Override
    public boolean canSeePlayerThroughLeaves(int id, Vector3dc from, Vector3dc eye) {
        return canSee(byId(id, from), eye, true);
    }

    private boolean canSee(ServerPlayer player, Vector3dc eye, boolean throughLeaves) {
        if (player == null) {
            return false;
        }
        World world = ctx != null ? ctx.world() : null;
        if (world == null) {
            return true;
        }
        return sight.clear(world, eye, new Vector3d(player.x(), player.y() + CHEST_HEIGHT, player.z()), throughLeaves);
    }

    /** The nearest player takes the blow, shoved horizontally away from {@code from}. */
    @Override
    public boolean hurtNearestPlayer(Vector3dc from, float amount, float knockback) {
        return hurt(nearest(from), from, amount, knockback);
    }

    @Override
    public boolean hurtPlayer(int id, Vector3dc from, float amount, float knockback) {
        return hurt(byId(id, from), from, amount, knockback);
    }

    private boolean hurt(ServerPlayer target, Vector3dc from, float amount, float knockback) {
        if (health == null || target == null
                || distanceSq(target, from) > MAX_MELEE_DISTANCE * MAX_MELEE_DISTANCE) {
            return false;
        }
        if (health.hurt(target, amount, PlayerHealthS2C.CAUSE_MOB, SimClock.nanoTime(), ctx) > 0f) {
            health.knockback(target, from, knockback);
        }
        return true;
    }

    @Override
    public boolean hitPlayerAt(Vector3dc point, float margin, DamageRoll roll, int ownerPlayerId) {
        if (health == null) {
            return false;
        }
        for (ServerPlayer player : roster) {
            if (!player.isMobTargetable() || player.playerId() == ownerPlayerId
                    || !ServerHealthHandler.insideBody(player, point, margin)) {
                continue;
            }
            if (ownerPlayerId >= 0) {
                return health.hitByPlayerProjectile(ctx.player(ownerPlayerId), player, roll, ctx);
            }
            health.hurt(player, roll.amount(), PlayerHealthS2C.CAUSE_MOB, SimClock.nanoTime(), ctx);
            return true;
        }
        return false;
    }

    /** The camera convention: yaw about +Y from +X, pitch up from the horizon, in degrees. */
    @Override
    public Vector3f playerLook(int id, Vector3dc from, Vector3f out) {
        ServerPlayer player = byId(id, from);
        if (player == null) {
            return null;
        }
        double yaw = Math.toRadians(player.yaw());
        double pitch = Math.toRadians(player.pitch());
        return out.set((float) (Math.cos(yaw) * Math.cos(pitch)), (float) Math.sin(pitch),
                (float) (Math.sin(yaw) * Math.cos(pitch))).normalize();
    }

    @Override
    public boolean ignitePlayerAt(Vector3dc point, float margin, float seconds, float damagePerSecond) {
        for (ServerPlayer player : roster) {
            if (player.isLiveInWorld() && ServerHealthHandler.insideBody(player, point, margin)) {
                player.vitals().ignite(seconds, damagePerSecond);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isInWater(int id) {
        ServerPlayer player = live(id);
        return player != null && ctx != null && player.isMobTargetable() && !player.spectator()
                && player.seatedVehicle() == null
                && WaterSubmersion.fractionAt(ctx.world(), player.x(), player.y(), player.z(),
                        PlayerConstants.PLAYER_HEIGHT) > 0f;
    }

    // ─── Carrying players off ───────────────────────────────────────────────────

    /** Out of reach: observers, whoever flies, spectates or plays creative, sits in a boat, sleeps,
     *  is held already, dodges, or is still under spawn protection. */
    @Override
    public boolean canSeizePlayer(int id) {
        ServerPlayer player = live(id);
        long now = SimClock.nanoTime();
        return player != null && player.isMobTargetable()
                && !PlayerStateFlags.has(player.movementFlags(), PlayerStateFlags.FLYING)
                && !player.spectator() && player.gameMode() != CREATIVE
                && player.seatedVehicle() == null && player.captor() == null && !asleep.test(id)
                && !player.vitals().isProtected(now) && !player.vitals().isDodging(now);
    }

    @Override
    public boolean playerSaves(int id, int dc) {
        ServerPlayer player = live(id);
        return player == null || CombatRolls.save(com.stonebreak.world.WorldRandom.of(ctx.world()).stream("players"), dc,
                EntityAttributes.getModifier(player.serverStats().getDexterity()));
    }

    /** What they were in the middle of ends here: a held spell is let go, mining stops. */
    @Override
    public boolean seizePlayer(int id, Rideable captor) {
        if (captor == null || !captor.isAlive() || !canSeizePlayer(id)) {
            return false;
        }
        ServerPlayer player = live(id);
        player.setCaptor(captor);
        long now = SimClock.nanoTime();
        RuneCast held = player.runeHold().cast();
        if (held != null) {
            player.runeHold().report(held.id(), false, now); // its further steps are lost with it
        }
        player.finishBreak(now);
        return true;
    }

    @Override
    public boolean holdsPlayer(int id, Rideable captor) {
        ServerPlayer player = live(id);
        return player != null && captor != null && player.captor() == captor;
    }

    @Override
    public void releasePlayer(int id, Rideable captor) {
        ServerPlayer player = live(id);
        if (player != null && player.captor() == captor) {
            player.setCaptor(null);
        }
    }

    private static double distanceSq(ServerPlayer player, Vector3dc from) {
        double dx = player.x() - from.x();
        double dy = player.y() - from.y();
        double dz = player.z() - from.z();
        return dx * dx + dy * dy + dz * dz;
    }

    /** Live player {@code id}; {@link #NEAREST} means the one nearest {@code from}. */
    private ServerPlayer byId(int id, Vector3dc from) {
        return id == NEAREST ? nearest(from) : live(id);
    }

    private ServerPlayer live(int id) {
        for (ServerPlayer player : roster) {
            if (player.playerId() == id && player.isLiveInWorld()) {
                return player;
            }
        }
        return null;
    }

    private ServerPlayer nearest(Vector3dc from) {
        ServerPlayer best = null;
        double bestDistanceSq = Double.MAX_VALUE;
        for (ServerPlayer player : roster) {
            if (!player.isMobTargetable()) {
                continue;
            }
            double dx = player.x() - from.x();
            double dy = player.y() - from.y();
            double dz = player.z() - from.z();
            double distanceSq = dx * dx + dy * dy + dz * dz;
            if (distanceSq < bestDistanceSq) {
                bestDistanceSq = distanceSq;
                best = player;
            }
        }
        return best;
    }
}
