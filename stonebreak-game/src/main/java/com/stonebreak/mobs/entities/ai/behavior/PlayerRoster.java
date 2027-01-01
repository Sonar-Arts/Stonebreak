package com.stonebreak.mobs.entities.ai.behavior;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.LivingAbi.sbg_blow;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_roster_host;
import com.stonebreak.abi.MindsAbi.sbg_seen;
import com.stonebreak.abi.Scratch;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.Place;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator.SensedPlayer;
import com.stonebreak.vehicles.Rideable;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The players of a world as libstonebreak's creatures know them ({@code sbg_roster}, {@code stonebreak/minds.h}). A server's is a list of rows that it
 * fills in whenever one of them would be different ({@link #PlayerRoster(MemorySegment)}); any other {@link PlayerLocator} is asked each time
 * ({@link #of}).
 */
public abstract class PlayerRoster {

    private static final Map<Long, WeakReference<PlayerRoster>> OPEN = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final MemorySegment ROWS = functions(false), ASKED = functions(true);

    private final MemorySegment handle;

    /** With rows. {@code changes}: a number that moves on when {@link #fill} would write others now. */
    protected PlayerRoster(MemorySegment changes) {
        this(ROWS, changes);
    }

    private PlayerRoster(MemorySegment functions, MemorySegment changes) {
        long number = NEXT.getAndIncrement();
        OPEN.put(number, new WeakReference<>(this));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment host = sbg_roster_host.allocate(arena).copyFrom(functions);
            sbg_roster_host.set_user(host, MemorySegment.ofAddress(number));
            sbg_roster_host.set_changes(host, changes);
            MemorySegment made = MindsAbi.sbg_roster_create(host);
            if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
            handle = made.reinterpret(Arena.ofAuto(), roster -> {
                OPEN.remove(number);
                MindsAbi.sbg_roster_destroy(roster);
            });
        }
    }

    /**
     * That of {@code players}: its own if it has one, else one that asks it. Null for the players of a creature's own world
     * ({@link PlayerLocator#ofWorld}), which libstonebreak knows by itself.
     */
    public static PlayerRoster of(PlayerLocator players) {
        if (players.roster() != null) return players.roster();
        return players instanceof WorldPlayers w && w.known() ? null : new Asking(players);
    }

    /** {@code sbg_roster*}. */
    public final MemorySegment handle() {
        return handle;
    }

    // ---- What a server does -----------------------------------------------------------------------------------------------------------------

    /** Gives all who stand in the world alive to {@link #rows}. */
    protected void fill(MemorySegment roster) {
    }

    /** {@code all} are {@code count} of {@code sbg_seen}. */
    protected static void rows(MemorySegment roster, MemorySegment all, int count) {
        EntityHost.check(MindsAbi.sbg_roster_set(roster, all, count));
    }

    protected boolean hurt(int id, Vector3dc from, float amount, float knockback) { return false; }
    /** By a projectile that is in him. Only for one who can be aimed at. */
    protected boolean hit(int id, DamageRoll roll, int owner) { return false; }
    protected boolean ignite(int id, float seconds, float damagePerSecond) { return false; }
    protected boolean inWater(int id) { return false; }
    protected boolean canSeize(int id) { return false; }
    protected boolean seize(int id, Rideable captor) { return false; }
    protected boolean holds(int id, Rideable captor) { return false; }
    protected void release(int id, Rideable captor) { }
    protected boolean saves(int id, int dc) { return true; }

    // ---- What can be asked of the rows -------------------------------------------------------------------------------------------------------

    /** What is wanted of a {@code sbg_seen}. */
    @FunctionalInterface
    public interface Seen<T> {
        T of(MemorySegment row);
    }

    /** Of the nearest one creatures go for; {@code nobody} without one. */
    public final <T> T nearest(Vector3dc from, T nobody, Seen<T> what) {
        try (Scratch s = Scratch.open()) {
            MemorySegment row = s.bytes(sbg_seen.BYTES);
            return EntityHost.check(MindsAbi.sbg_roster_nearest(handle, s.point(from), row)) != 0 ? what.of(row) : nobody;
        }
    }

    /** Of player {@code id}, or the nearest for {@link PlayerLocator#NEAREST}. */
    public final <T> T find(int id, Vector3dc from, T nobody, Seen<T> what) {
        try (Scratch s = Scratch.open()) {
            MemorySegment row = s.bytes(sbg_seen.BYTES);
            return EntityHost.check(MindsAbi.sbg_roster_find(handle, id, s.point(from), row)) != 0 ? what.of(row) : nobody;
        }
    }

    public final List<SensedPlayer> within(Vector3dc from, float radius) {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.point(from);
            int room = 16;
            MemorySegment rows = s.bytes(sbg_seen.BYTES * room);
            int n = EntityHost.check(MindsAbi.sbg_roster_within(handle, at, radius, rows, room));
            if (n > room) {
                rows = s.bytes(sbg_seen.BYTES * n);
                n = Math.min(n, EntityHost.check(MindsAbi.sbg_roster_within(handle, at, radius, rows, n)));
            }
            List<SensedPlayer> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                MemorySegment row = rows.asSlice(sbg_seen.BYTES * i, sbg_seen.BYTES);
                out.add(new SensedPlayer(sbg_seen.get_id(row), position(row, new Vector3d()), sbg_seen.get_loudness(row),
                    (sbg_seen.get_flags(row) & MindsAbi.SBG_SEEN_STEALTHED) != 0, sbg_seen.get_stealth(row)));
            }
            return out;
        }
    }

    /** {@code world} null: nothing is in the way. */
    public final boolean sees(World world, int id, Vector3dc from, Vector3dc eye, boolean throughLeaves) {
        try (Scratch s = Scratch.open()) {
            return EntityHost.check(MindsAbi.sbg_roster_sees(handle, world == null ? MemorySegment.NULL : Place.of(world).handle(), id, s.point(from),
                s.point(eye), throughLeaves ? 1 : 0)) != 0;
        }
    }

    public final boolean hurtFrom(int id, Vector3dc from, float amount, float knockback) {
        try (Scratch s = Scratch.open()) {
            return EntityHost.check(MindsAbi.sbg_roster_hurt(handle, id, s.point(from), amount, knockback)) != 0;
        }
    }

    public final boolean hitAt(Vector3dc point, float margin, DamageRoll roll, int owner) {
        try (Scratch s = Scratch.open()) {
            MemorySegment blow = s.bytes(sbg_blow.BYTES).fill((byte) 0);
            sbg_blow.set_amount(blow, roll.amount());
            sbg_blow.set_crit(blow, roll.crit() ? 1 : 0);
            sbg_blow.set_saved(blow, roll.saved() ? 1 : 0);
            return EntityHost.check(MindsAbi.sbg_roster_hit_at(handle, s.point(point), margin, blow, owner)) != 0;
        }
    }

    public final boolean igniteAt(Vector3dc point, float margin, float seconds, float damagePerSecond) {
        try (Scratch s = Scratch.open()) {
            return EntityHost.check(MindsAbi.sbg_roster_ignite_at(handle, s.point(point), margin, seconds, damagePerSecond)) != 0;
        }
    }

    public static Vector3d position(MemorySegment row, Vector3d out) {
        return out.set(sbg_seen.get_x(row), sbg_seen.get_y(row), sbg_seen.get_z(row));
    }

    public static Vector3f look(MemorySegment row, Vector3f out) {
        try (Scratch s = Scratch.open()) {
            MemorySegment look = s.bytes(12);
            MindsAbi.sbg_seen_look(row, look);
            return out.set(look.get(ValueLayout.JAVA_FLOAT, 0), look.get(ValueLayout.JAVA_FLOAT, 4), look.get(ValueLayout.JAVA_FLOAT, 8));
        }
    }

    // ---- One that is asked ------------------------------------------------------------------------------------------------------------------

    private static final class Asking extends PlayerRoster {
        private final PlayerLocator players;

        Asking(PlayerLocator players) {
            super(ASKED, MemorySegment.NULL);
            this.players = players;
        }

        boolean nearest(Vector3dc from, MemorySegment row) {
            Vector3d at = players.nearestPlayer(from, new Vector3d());
            if (at == null) return false;
            write(row, PlayerLocator.NEAREST, at, players.nearestPlayerLoudness(from), players.nearestPlayerStealthed(from), 0f);
            if (players.nearestPlayerSprinting(from)) sbg_seen.set_flags(row, sbg_seen.get_flags(row) | MindsAbi.SBG_SEEN_SPRINTING);
            return true;
        }

        int within(Vector3dc from, float radius, MemorySegment out, int cap) {
            List<SensedPlayer> all = new ArrayList<>();
            players.forEachPlayer(from, radius, all::add);
            MemorySegment rows = out.reinterpret(sbg_seen.BYTES * cap);
            for (int i = 0; i < Math.min(cap, all.size()); i++) {
                SensedPlayer p = all.get(i);
                write(rows.asSlice(sbg_seen.BYTES * i, sbg_seen.BYTES), p.id(), p.position(), p.loudness(), p.stealthed(), p.stealthSkill());
            }
            return all.size();
        }

        private static void write(MemorySegment row, int id, Vector3dc at, float loudness, boolean stealthed, float skill) {
            row.fill((byte) 0);
            sbg_seen.set_id(row, id);
            sbg_seen.set_x(row, at.x());
            sbg_seen.set_y(row, at.y());
            sbg_seen.set_z(row, at.z());
            sbg_seen.set_loudness(row, loudness);
            sbg_seen.set_stealth(row, skill);
            sbg_seen.set_flags(row, MindsAbi.SBG_SEEN_TARGET | (stealthed ? MindsAbi.SBG_SEEN_STEALTHED : 0));
        }

        @Override
        protected boolean hurt(int id, Vector3dc from, float amount, float knockback) { return players.hurtPlayer(id, from, amount, knockback); }
        @Override
        protected boolean inWater(int id) { return players.isInWater(id); }
        @Override
        protected boolean canSeize(int id) { return players.canSeizePlayer(id); }
        @Override
        protected boolean seize(int id, Rideable captor) { return players.seizePlayer(id, captor); }
        @Override
        protected boolean holds(int id, Rideable captor) { return players.holdsPlayer(id, captor); }
        @Override
        protected void release(int id, Rideable captor) { players.releasePlayer(id, captor); }
        @Override
        protected boolean saves(int id, int dc) { return players.playerSaves(id, dc); }
    }

    // ---- What libstonebreak asks -------------------------------------------------------------------------------------------------------------

    private interface Ask<R> {
        boolean of(R roster);
    }

    private interface Count {
        int of(Asking roster);
    }

    @SuppressWarnings("unchecked")
    private static <R extends PlayerRoster> R open(MemorySegment user) {
        WeakReference<PlayerRoster> open = OPEN.get(user.address());
        PlayerRoster roster = open == null ? null : open.get();
        if (roster == null) throw new IllegalStateException("the players " + user.address() + " are gone");
        return (R) roster;
    }

    private static int ask(MemorySegment user, Ask<PlayerRoster> what) {
        return EntityHost.answer(() -> what.of(open(user)) ? 1 : 0);
    }

    private static int count(MemorySegment user, Count what) {
        return EntityHost.answer(() -> what.of(open(user)));
    }

    private static Vector3d point(MemorySegment at) {
        MemorySegment p = at.reinterpret(24);
        return new Vector3d(p.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), p.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), p.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
    }

    private static DamageRoll roll(MemorySegment blow) {
        MemorySegment b = blow.reinterpret(sbg_blow.BYTES);
        return new DamageRoll(sbg_blow.get_amount(b), sbg_blow.get_crit(b) != 0, sbg_blow.get_saved(b) != 0);
    }

    private static Rideable captor(long who) {
        Entity captor = EntityHost.of(who);
        return captor instanceof Rideable r ? r : null;
    }

    private static MemorySegment functions(boolean asked) {
        Arena forever = Arena.global();
        MemorySegment host = sbg_roster_host.allocate(forever);
        sbg_roster_host.set_hurt(host, MindsAbi.sbg_roster_host_hurt.pointer((user, id, from, amount, knockback) ->
            ask(user, r -> r.hurt(id, point(from), amount, knockback)), forever));
        sbg_roster_host.set_in_water(host, MindsAbi.sbg_roster_host_in_water.pointer((user, id) -> ask(user, r -> r.inWater(id)), forever));
        sbg_roster_host.set_can_seize(host, MindsAbi.sbg_roster_host_can_seize.pointer((user, id) -> ask(user, r -> r.canSeize(id)), forever));
        sbg_roster_host.set_seize(host, MindsAbi.sbg_roster_host_seize.pointer((user, id, by) -> ask(user, r -> r.seize(id, captor(by))), forever));
        sbg_roster_host.set_holds(host, MindsAbi.sbg_roster_host_holds.pointer((user, id, by) -> ask(user, r -> r.holds(id, captor(by))), forever));
        sbg_roster_host.set_release(host, MindsAbi.sbg_roster_host_release.pointer((user, id, by) -> ask(user, r -> {
            r.release(id, captor(by));
            return true;
        }), forever));
        sbg_roster_host.set_saves(host, MindsAbi.sbg_roster_host_saves.pointer((user, id, dc) -> ask(user, r -> r.saves(id, dc)), forever));
        if (!asked) {
            sbg_roster_host.set_fill(host, MindsAbi.sbg_roster_host_fill.pointer((user, roster) -> ask(user, r -> {
                r.fill(roster);
                return true;
            }), forever));
            sbg_roster_host.set_hit(host, MindsAbi.sbg_roster_host_hit.pointer((user, id, blow, owner) -> ask(user, r -> r.hit(id, roll(blow), owner)), forever));
            sbg_roster_host.set_ignite(host, MindsAbi.sbg_roster_host_ignite.pointer((user, id, seconds, perSecond) ->
                ask(user, r -> r.ignite(id, seconds, perSecond)), forever));
            return host;
        }
        sbg_roster_host.set_nearest(host, MindsAbi.sbg_roster_host_nearest.pointer((user, from, out) ->
            count(user, r -> r.nearest(point(from), out.reinterpret(sbg_seen.BYTES)) ? 1 : 0), forever));
        sbg_roster_host.set_within(host, MindsAbi.sbg_roster_host_within.pointer((user, from, radius, out, cap) ->
            count(user, r -> r.within(point(from), radius, out, cap)), forever));
        sbg_roster_host.set_find(host, MindsAbi.sbg_roster_host_find.pointer((user, id, from, out) -> count(user, r -> {
            Vector3d at = r.players.playerPosition(id, point(from), new Vector3d());
            if (at == null) return 0;
            MemorySegment to = out.reinterpret(24);
            to.setAtIndex(ValueLayout.JAVA_DOUBLE, 0, at.x);
            to.setAtIndex(ValueLayout.JAVA_DOUBLE, 1, at.y);
            to.setAtIndex(ValueLayout.JAVA_DOUBLE, 2, at.z);
            return 1;
        }), forever));
        sbg_roster_host.set_sees(host, MindsAbi.sbg_roster_host_sees.pointer((user, id, from, eye, leaves) -> count(user, r -> (leaves != 0
            ? r.players.canSeePlayerThroughLeaves(id, point(from), point(eye)) : r.players.canSeePlayer(id, point(from), point(eye))) ? 1 : 0), forever));
        sbg_roster_host.set_hit_at(host, MindsAbi.sbg_roster_host_hit_at.pointer((user, at, margin, blow, owner) ->
            count(user, r -> r.players.hitPlayerAt(point(at), margin, roll(blow), owner) ? 1 : 0), forever));
        sbg_roster_host.set_ignite_at(host, MindsAbi.sbg_roster_host_ignite_at.pointer((user, at, margin, seconds, perSecond) ->
            count(user, r -> r.players.ignitePlayerAt(point(at), margin, seconds, perSecond) ? 1 : 0), forever));
        return host;
    }
}
