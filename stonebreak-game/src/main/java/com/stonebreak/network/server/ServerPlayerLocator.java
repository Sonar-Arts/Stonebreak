package com.stonebreak.network.server;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_seen;
import com.stonebreak.abi.Scratch;
import com.stonebreak.util.SimClock;
import com.stonebreak.blocks.waterSystem.WaterSubmersion;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.EntityAttributes;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.behavior.PlayerRoster;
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

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * The connected roster as mob AI sees it: every player standing in the authoritative world, the
 * host included and no different from anyone else. Who of them is where, who sees them and who is hit is libstonebreak's
 * ({@code sbg_roster}); this writes the rows and does to a player what was decided.
 *
 * <p>Installed on the headless world by {@link IntegratedServer#start}, which keeps the
 * {@code mobs} package free of network imports — the dependency flows network → mobs, as it does
 * for the spawner's anchor source. Read on the server tick thread, the same thread that writes
 * {@link ServerPlayer}'s reported transform: the rows are written again when one of those has changed.
 *
 * <p>Only players {@linkplain ServerPlayer#isLiveInWorld() live in the world} count: one still
 * handshaking sits at the {@code (0,0,0)} default, and a corpse behind the death menu should not
 * keep a herd running.
 *
 * <p>Mobs hurt players through it too (issue #343): a melee blow lands on the player it targets and
 * a mob's arrow on the player it is inside, both through the server-owned health
 * ({@link ServerHealthHandler}). Built without one (tests), hits land on nobody.
 */
public final class ServerPlayerLocator implements PlayerLocator {

    /** A blow never reaches a player further than this, whatever the behaviour asked for. */
    static final float MAX_MELEE_DISTANCE = MindsAbi.SBG_HURT_REACH;

    /** {@link ServerPlayer#gameMode()} of a creative player. */
    private static final int CREATIVE = 1;

    private final Collection<ServerPlayer> roster;
    /** Whose world sight is marched through; null (tests) sees through everything. */
    private final ServerWorldContext ctx;
    private final ServerHealthHandler health;
    /** Whether player {@code id} is asleep in a bed. */
    private final IntPredicate asleep;

    private final Players players = new Players();

    /** @param roster a live view of the connected players ({@link ServerWorldContext#players()}) */
    public ServerPlayerLocator(Collection<ServerPlayer> roster) {
        this(roster, null, null);
    }

    /** A locator whose hits land on the server-owned health in {@code health}. */
    public ServerPlayerLocator(Collection<ServerPlayer> roster, ServerWorldContext ctx,
                               ServerHealthHandler health) {
        this(roster, ctx, health, id -> false);
    }

    /** A locator that also knows who sleeps: nobody is carried off out of their bed. */
    public ServerPlayerLocator(Collection<ServerPlayer> roster, ServerWorldContext ctx,
                               ServerHealthHandler health, IntPredicate asleep) {
        this.roster = roster;
        this.ctx = ctx;
        this.health = health;
        this.asleep = asleep;
    }

    @Override
    public PlayerRoster roster() {
        return players;
    }

    @Override
    public Vector3d nearestPlayer(Vector3dc from, Vector3d out) {
        return players.nearest(from, null, row -> PlayerRoster.position(row, out));
    }

    @Override
    public boolean nearestPlayerSprinting(Vector3dc from) {
        return players.nearest(from, false, row -> has(row, MindsAbi.SBG_SEEN_SPRINTING));
    }

    @Override
    public float nearestPlayerLoudness(Vector3dc from) {
        return players.nearest(from, 0f, sbg_seen::get_loudness);
    }

    @Override
    public boolean nearestPlayerStealthed(Vector3dc from) {
        return players.nearest(from, false, row -> has(row, MindsAbi.SBG_SEEN_STEALTHED));
    }

    /** Nothing solid between {@code eye} and the nearest player's chest. */
    @Override
    public boolean canSeeNearestPlayer(Vector3dc from, Vector3dc eye) {
        return canSeePlayer(NEAREST, from, eye);
    }

    @Override
    public void forEachPlayer(Vector3dc from, float radius, Consumer<SensedPlayer> sink) {
        players.within(from, radius).forEach(sink);
    }

    @Override
    public Vector3d playerPosition(int id, Vector3dc from, Vector3d out) {
        return players.find(id, from, null, row -> PlayerRoster.position(row, out));
    }

    @Override
    public boolean canSeePlayer(int id, Vector3dc from, Vector3dc eye) {
        return players.sees(ctx != null ? ctx.world() : null, id, from, eye, false);
    }

    @Override
    public boolean canSeePlayerThroughLeaves(int id, Vector3dc from, Vector3dc eye) {
        return players.sees(ctx != null ? ctx.world() : null, id, from, eye, true);
    }

    /** The nearest player takes the blow, shoved horizontally away from {@code from}. */
    @Override
    public boolean hurtNearestPlayer(Vector3dc from, float amount, float knockback) {
        return hurtPlayer(NEAREST, from, amount, knockback);
    }

    @Override
    public boolean hurtPlayer(int id, Vector3dc from, float amount, float knockback) {
        return players.hurtFrom(id, from, amount, knockback);
    }

    @Override
    public boolean hitPlayerAt(Vector3dc point, float margin, DamageRoll roll, int ownerPlayerId) {
        return players.hitAt(point, margin, roll, ownerPlayerId);
    }

    /** The camera convention: yaw about +Y from +X, pitch up from the horizon, in degrees. */
    @Override
    public Vector3f playerLook(int id, Vector3dc from, Vector3f out) {
        return players.find(id, from, null, row -> PlayerRoster.look(row, out));
    }

    @Override
    public boolean ignitePlayerAt(Vector3dc point, float margin, float seconds, float damagePerSecond) {
        return players.igniteAt(point, margin, seconds, damagePerSecond);
    }

    private static boolean has(MemorySegment row, int flag) {
        return (sbg_seen.get_flags(row) & flag) != 0;
    }

    /** The rows that libstonebreak's creatures read, and what they do to one of them. */
    private final class Players extends PlayerRoster {
        Players() {
            super(ServerPlayer.SEEN_CHANGES);
        }

        /** In the roster's order: of two as near the first counts. */
        @Override
        protected void fill(MemorySegment to) {
            try (Scratch s = Scratch.open()) {
                List<ServerPlayer> here = new ArrayList<>();
                for (ServerPlayer player : roster) if (player.isLiveInWorld()) here.add(player);
                MemorySegment all = s.bytes(sbg_seen.BYTES * here.size());
                for (int i = 0; i < here.size(); i++) {
                    ServerPlayer p = here.get(i);
                    MemorySegment row = all.asSlice(sbg_seen.BYTES * i, sbg_seen.BYTES);
                    sbg_seen.set_x(row, p.x());
                    sbg_seen.set_y(row, p.y());
                    sbg_seen.set_z(row, p.z());
                    sbg_seen.set_yaw(row, p.yaw());
                    sbg_seen.set_pitch(row, p.pitch());
                    sbg_seen.set_loudness(row, p.movementLoudness());
                    sbg_seen.set_stealth(row, p.stealthSkill());
                    sbg_seen.set_id(row, p.playerId());
                    sbg_seen.set_flags(row, (p.isMobTargetable() ? MindsAbi.SBG_SEEN_TARGET : 0) | (p.isStealthed() ? MindsAbi.SBG_SEEN_STEALTHED : 0)
                        | (p.isSprinting() ? MindsAbi.SBG_SEEN_SPRINTING : 0));
                }
                rows(to, all, here.size());
            }
        }

        @Override
        protected boolean hurt(int id, Vector3dc from, float amount, float knockback) {
            ServerPlayer target = live(id);
            if (health == null || target == null) return false;
            if (health.hurt(target, amount, PlayerHealthS2C.CAUSE_MOB, SimClock.nanoTime(), ctx) > 0f) {
                health.knockback(target, from, knockback);
            }
            return true;
        }

        @Override
        protected boolean hit(int id, DamageRoll roll, int owner) {
            ServerPlayer target = live(id);
            if (health == null || target == null) return false;
            if (owner >= 0) return health.hitByPlayerProjectile(ctx.player(owner), target, roll, ctx);
            health.hurt(target, roll.amount(), PlayerHealthS2C.CAUSE_MOB, SimClock.nanoTime(), ctx);
            return true;
        }

        @Override
        protected boolean ignite(int id, float seconds, float damagePerSecond) {
            ServerPlayer target = live(id);
            if (target == null) return false;
            target.vitals().ignite(seconds, damagePerSecond);
            return true;
        }

        @Override
        protected boolean inWater(int id) { return ServerPlayerLocator.this.isInWater(id); }
        @Override
        protected boolean canSeize(int id) { return canSeizePlayer(id); }
        @Override
        protected boolean seize(int id, Rideable captor) { return seizePlayer(id, captor); }
        @Override
        protected boolean holds(int id, Rideable captor) { return holdsPlayer(id, captor); }
        @Override
        protected void release(int id, Rideable captor) { releasePlayer(id, captor); }
        @Override
        protected boolean saves(int id, int dc) { return playerSaves(id, dc); }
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

    private ServerPlayer live(int id) {
        for (ServerPlayer player : roster) {
            if (player.playerId() == id && player.isLiveInWorld()) {
                return player;
            }
        }
        return null;
    }
}
