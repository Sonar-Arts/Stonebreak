package com.stonebreak.mobs.entities.ai;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_mind_host;
import com.stonebreak.abi.MindsAbi.sbg_mind_state;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.behavior.PlayerRoster;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One creature's mind in libstonebreak ({@code sbg_mind}, {@code stonebreak/minds.h}): what it chooses, how it turns, walks and flies. The classes that
 * behaviours use ({@link com.stonebreak.mobs.entities.ai.nav.Steering}, {@link com.stonebreak.mobs.entities.ai.nav.PathAgent},
 * {@link com.stonebreak.mobs.entities.ai.behavior.AiContext}, {@link com.stonebreak.mobs.entities.ai.behavior.BehaviorController}) are parts of one:
 * whoever is made first makes it, and the others join.
 */
public final class Mind {

    /** What a mind asks of its behaviours; they are named by their place in the list. */
    public interface Script {
        boolean canBegin(int which);
        boolean goesOn(int which);
        void begin(int which);
        void tick(int which, float seconds);
        void end(int which);
        /** The state of animation it looks like, by its ordinal. */
        int shows(int which);
        void hurt(int which, float damage);
        float chance();
    }

    private static final Map<Long, WeakReference<Mind>> OPEN = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final MemorySegment HOST = functions();

    private final MemorySegment handle;
    private final MemorySegment state;
    private final MemorySegment number;
    /** The native one stands on it. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final LivingEntity entity;
    /** Whom it asks for players, as long as it does. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private PlayerRoster roster;
    private Script script;

    /** {@code entity} null: it can only choose. */
    public Mind(LivingEntity entity) {
        this.entity = entity;
        long n = NEXT.getAndIncrement();
        number = MemorySegment.ofAddress(n);
        MemorySegment made = MindsAbi.sbg_mind_create(entity == null ? MemorySegment.NULL : entity.handle(), MemorySegment.NULL);
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        Arena with = Arena.ofAuto();
        handle = made.reinterpret(with, mind -> {
            OPEN.remove(n);
            MindsAbi.sbg_mind_destroy(mind);
        });
        state = MindsAbi.sbg_mind_values(handle).reinterpret(sbg_mind_state.BYTES, with, null);
        OPEN.put(n, new WeakReference<>(this));
    }

    /** {@code sbg_mind*}. */
    public MemorySegment handle() {
        return handle;
    }

    /** {@code sbg_mind_state}, in it. */
    public MemorySegment state() {
        return state;
    }

    /** The players it knows of. */
    public void watch(PlayerLocator players) {
        roster = PlayerRoster.of(players);
        EntityHost.check(MindsAbi.sbg_mind_watch(handle, roster == null ? MemorySegment.NULL : roster.handle()));
    }

    /** What it does; {@code behaviours} is an array of {@code sbg_behaviour}. {@code ownChance}: it rolls with its creature's own random numbers. */
    public void behave(Script script, MemorySegment behaviours, int count, boolean ownChance) {
        this.script = script;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment host = sbg_mind_host.allocate(arena).copyFrom(HOST);
            sbg_mind_host.set_user(host, number);
            if (ownChance) sbg_mind_host.set_chance(host, MemorySegment.NULL);
            EntityHost.check(MindsAbi.sbg_mind_behave(handle, host, behaviours, count));
        }
    }

    // ---- What it asks ------------------------------------------------------------------------------------------------------------------------

    private interface Ask {
        int of(Script script);
    }

    private interface Tell {
        void of(Script script);
    }

    private static int ask(MemorySegment user, Ask what) {
        return EntityHost.answer(() -> {
            WeakReference<Mind> open = OPEN.get(user.address());
            Mind mind = open == null ? null : open.get();
            if (mind == null) throw new IllegalStateException("the mind " + user.address() + " is gone");
            return what.of(mind.script);
        });
    }

    private static int tell(MemorySegment user, Tell what) {
        return ask(user, script -> {
            what.of(script);
            return 0;
        });
    }

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment host = sbg_mind_host.allocate(forever);
        sbg_mind_host.set_can_begin(host, MindsAbi.sbg_mind_host_can_begin.pointer((user, which) -> ask(user, s -> s.canBegin(which) ? 1 : 0), forever));
        sbg_mind_host.set_goes_on(host, MindsAbi.sbg_mind_host_goes_on.pointer((user, which) -> ask(user, s -> s.goesOn(which) ? 1 : 0), forever));
        sbg_mind_host.set_begin(host, MindsAbi.sbg_mind_host_begin.pointer((user, which) -> tell(user, s -> s.begin(which)), forever));
        sbg_mind_host.set_tick(host, MindsAbi.sbg_mind_host_tick.pointer((user, which, dt) -> tell(user, s -> s.tick(which, dt)), forever));
        sbg_mind_host.set_end(host, MindsAbi.sbg_mind_host_end.pointer((user, which) -> tell(user, s -> s.end(which)), forever));
        sbg_mind_host.set_shows(host, MindsAbi.sbg_mind_host_shows.pointer((user, which) -> ask(user, s -> s.shows(which)), forever));
        sbg_mind_host.set_hurt(host, MindsAbi.sbg_mind_host_hurt.pointer((user, which, damage) -> tell(user, s -> s.hurt(which, damage)), forever));
        sbg_mind_host.set_chance(host, MindsAbi.sbg_mind_host_chance.pointer((user, out) ->
            tell(user, s -> out.reinterpret(Float.BYTES).set(ValueLayout.JAVA_FLOAT, 0, s.chance())), forever));
        return host;
    }
}
