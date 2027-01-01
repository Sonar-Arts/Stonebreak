package com.stonebreak.mobs.entities;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_blow;
import com.stonebreak.abi.LivingAbi.sbg_entity_host;
import com.stonebreak.abi.LivingAbi.sbg_seat;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.network.client.NetworkInterpolator;
import com.stonebreak.vehicles.Rideable;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What libstonebreak's entities ({@code stonebreak/living.h}) ask of this side and tell it. Each of them has a number here. What a call from there
 * throws ends the native call that led to it, and is thrown again by {@link #check} when that is back.
 */
public final class EntityHost {

    private static final Map<Long, WeakReference<Entity>> ALL = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final ThreadLocal<Throwable> FAILED = new ThreadLocal<>();
    static final MemorySegment FUNCTIONS = functions();

    private static final DamageSource[] SOURCES = DamageSource.values();
    private static final StatusEffectType[] EFFECTS = StatusEffectType.values();

    private EntityHost() {
    }

    static long number(Entity entity) {
        long who = NEXT.getAndIncrement();
        ALL.put(who, new WeakReference<>(entity));
        return who;
    }

    static void forget(long who) {
        ALL.remove(who);
    }

    /** The entity with this number; null when nobody has it any more. */
    public static Entity of(long who) {
        WeakReference<Entity> known = ALL.get(who);
        return known == null ? null : known.get();
    }

    /** For tests: whether the one with this number is still there, here or in C++. */
    static boolean knows(long who) {
        return ALL.containsKey(who);
    }

    /** {@code result}, unless this side or the library failed. */
    public static int check(int result) {
        rethrow();
        return GameLibrary.check(result);
    }

    /** {@code answer}, which cannot say that something failed, unless this side did. */
    public static double check(double answer) {
        rethrow();
        return answer;
    }

    private static void rethrow() {
        Throwable failed = FAILED.get();
        if (failed == null) return;
        FAILED.remove();
        if (failed instanceof Error error) throw error;
        throw (RuntimeException) failed;
    }

    /** For what cannot say in its answer that it failed: the call that led to it goes on, and {@link #check} throws this when that is back. */
    public static void failed(Throwable why) {
        if (FAILED.get() == null) FAILED.set(why);
    }

    /** Something this side does for the library. */
    @FunctionalInterface
    public interface Answer {
        int get();
    }

    /** Nothing may be thrown into the native code: it gets {@code SBG_ERROR} and stops. */
    public static int answer(Answer what) {
        // What failed before belongs to a call that is not back yet.
        Throwable before = FAILED.get();
        if (before != null) FAILED.remove();
        try {
            return what.get();
        } catch (RuntimeException | Error e) {
            if (before == null) before = e;
            return GameAbi.SBG_ERROR;
        } finally {
            if (before != null) FAILED.set(before);
        }
    }

    @FunctionalInterface
    private interface Ask {
        int of(Entity entity);
    }

    @FunctionalInterface
    private interface Tell {
        void of(LivingEntity entity);
    }

    private static int ask(long who, Ask what) {
        return answer(() -> {
            Entity entity = of(who);
            if (entity == null) throw new IllegalStateException("entity " + who + " is gone");
            return what.of(entity);
        });
    }

    private static int tell(long who, Tell what) {
        return ask(who, e -> {
            what.of((LivingEntity) e);
            return GameAbi.SBG_OK;
        });
    }

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment host = sbg_entity_host.allocate(forever);
        sbg_entity_host.set_update(host, LivingAbi.sbg_entity_host_update.pointer((user, who, dt) -> ask(who, e -> {
            e.update(dt);
            e.tellTraits();
            return e.movesItself() ? LivingAbi.SBG_LIVED_MOVED : LivingAbi.SBG_LIVED;
        }), forever));
        sbg_entity_host.set_shown(host, LivingAbi.sbg_entity_host_shown.pointer((user, who, dt) -> ask(who, e -> {
            // What the local player rows is moved by the player (PlayerRiding). Who sits somewhere is followed too: a remote player's look rides along.
            if (e.getInterpolator() != null && !e.isLocallyControlled()) e.getInterpolator().apply(e);
            e.updateClientVisuals(dt);
            return GameAbi.SBG_OK;
        }), forever));
        sbg_entity_host.set_played(host, LivingAbi.sbg_entity_host_played.pointer((user, who, dt) -> ask(who, e -> {
            e.updateSceneVisuals(dt);
            return GameAbi.SBG_OK;
        }), forever));
        sbg_entity_host.set_slow(host, LivingAbi.sbg_entity_host_slow.pointer((user, who, dt) -> tell(who, e -> e.applyPhysics(dt)), forever));
        sbg_entity_host.set_think(host, LivingAbi.sbg_entity_host_think.pointer((user, who, dt) -> tell(who, e -> e.updateAI(dt)), forever));
        sbg_entity_host.set_stepped(host, LivingAbi.sbg_entity_host_stepped.pointer((user, who) -> tell(who, LivingEntity::soundSteps), forever));
        sbg_entity_host.set_died(host, LivingAbi.sbg_entity_host_died.pointer((user, who) -> ask(who, e -> {
            e.onDeath();
            return GameAbi.SBG_OK;
        }), forever));
        sbg_entity_host.set_struck(host, LivingAbi.sbg_entity_host_struck.pointer((user, who, blow) -> tell(who, e -> Blows.struck(e, read(blow))), forever));
        sbg_entity_host.set_hurt(host, LivingAbi.sbg_entity_host_hurt.pointer((user, who, blow) -> tell(who, e -> Blows.hurt(e, read(blow))), forever));
        sbg_entity_host.set_send_hit(host, LivingAbi.sbg_entity_host_send_hit.pointer((user, who, blow) ->
            ask(who, e -> Blows.send((LivingEntity) e, read(blow)) ? 1 : 0), forever));
        sbg_entity_host.set_send_effect(host, LivingAbi.sbg_entity_host_send_effect.pointer((user, who, effect, seconds, strength) -> tell(who, e ->
            com.stonebreak.network.MultiplayerSession.onLocalEntityStatusEffect(e, EFFECTS[effect], seconds, strength)), forever));
        sbg_entity_host.set_send_push(host, LivingAbi.sbg_entity_host_send_push.pointer((user, who, x, y, z, across, up) -> tell(who, e ->
            com.stonebreak.network.MultiplayerSession.onLocalEntityKnockback(e, new Vector3f(x, y, z), across, up)), forever));
        sbg_entity_host.set_credit(host, LivingAbi.sbg_entity_host_credit.pointer((user, who, player, dealt, killed, source) -> tell(who, e ->
            // The caster sees the number of each tick and gets the kill. Nothing without a server: there is nobody to tell.
            com.stonebreak.network.MultiplayerSession.sendKillCredit(player, e, dealt, killed != 0, SOURCES[source],
                com.stonebreak.items.weapon.DamageRoll.plain(dealt))), forever));
        sbg_entity_host.set_keep(host, LivingAbi.sbg_entity_host_keep.pointer((user, who, to) -> ask(who, e -> SavedEntities.keep(e, to) ? GameAbi.SBG_OK : GameAbi.SBG_NONE), forever));
        sbg_entity_host.set_seat(host, LivingAbi.sbg_entity_host_seat.pointer((user, who, seat, out) -> ask(who, e -> {
            Rideable vehicle = (Rideable) e;
            Vector3d at = vehicle.seatPosition(seat, new Vector3d());
            MemorySegment to = out.reinterpret(sbg_seat.BYTES);
            sbg_seat.set_x(to, at.x);
            sbg_seat.set_y(to, at.y);
            sbg_seat.set_z(to, at.z);
            sbg_seat.set_yaw(to, vehicle.seatYaw(seat));
            return GameAbi.SBG_OK;
        }), forever));
        sbg_entity_host.set_sat(host, LivingAbi.sbg_entity_host_sat.pointer((user, who, vehicle, seat) -> ask(who, e -> {
            e.sits((Rideable) of(vehicle));
            if (!e.isNetworkShadow() && e instanceof LivingEntity mob && mob.getAI() != null) mob.getAI().setState(MobBehaviorState.IDLE);
            return GameAbi.SBG_OK;
        }), forever));
        sbg_entity_host.set_follow(host, LivingAbi.sbg_entity_host_follow.pointer((user, who, how) -> ask(who, e -> {
            NetworkInterpolator way = e.getInterpolator();
            if (way == null) return GameAbi.SBG_OK;
            if (how == LivingAbi.SBG_FOLLOW_AGAIN) way.seed(e.getX(), e.getY(), e.getZ(), e.getYaw(), 0f);
            else way.apply(e);
            return GameAbi.SBG_OK;
        }), forever));
        return host;
    }

    private static MemorySegment read(MemorySegment blow) {
        return blow.reinterpret(sbg_blow.BYTES);
    }
}
