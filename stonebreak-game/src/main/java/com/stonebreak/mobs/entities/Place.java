package com.stonebreak.mobs.entities;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_place_host;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.World;
import com.stonebreak.world.physics.WorldPhysics;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** A world as its entities meet it in libstonebreak ({@code sbg_place}): its blocks, its physics, its clock. */
public final class Place {

    private static final Map<Long, WeakReference<World>> WORLDS = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final Map<World, Place> OPEN = new WeakHashMap<>();
    private static final Arena FOREVER = Arena.global();
    private static final MemorySegment PHYSICS = LivingAbi.sbg_place_host_physics.pointer(Place::physics, FOREVER);
    private static final MemorySegment NANOS = LivingAbi.sbg_place_host_nanos.pointer(user -> SimClock.nanoTime(), FOREVER);

    private static final MemorySegment GROUND = LivingAbi.sbg_place_host_ground.pointer(user -> in(user, MemorySegment.NULL,
        world -> WorldPhysics.of(world).engine().nativeHandle()), FOREVER);
    private static final MemorySegment DAYLIGHT = LivingAbi.sbg_place_host_daylight.pointer(user -> in(user, 1f, World::getDaylight), FOREVER);

    /** For what stands in no world. */
    private static final Place NOWHERE = new Place(null);

    private final MemorySegment handle;
    /** The {@code sbg_world} has to outlive the place. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final MemorySegment world;

    private Place(World of) {
        long number = NEXT.getAndIncrement();
        world = of == null ? null : of.handle();
        int flags = of == null ? 0 : (of.isRenderOnly() ? LivingAbi.SBG_PLACE_SHOWN : 0) | (of.isScene() ? LivingAbi.SBG_PLACE_SCENE : 0);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment host = sbg_place_host.allocate(arena);
            sbg_place_host.set_user(host, MemorySegment.ofAddress(number));
            sbg_place_host.set_physics(host, of == null ? MemorySegment.NULL : PHYSICS);
            sbg_place_host.set_nanos(host, NANOS);
            sbg_place_host.set_ground(host, of == null ? MemorySegment.NULL : GROUND);
            sbg_place_host.set_daylight(host, of == null ? MemorySegment.NULL : DAYLIGHT);
            MemorySegment made = LivingAbi.sbg_place_create(world == null ? MemorySegment.NULL : world, flags, host);
            if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
            handle = made.reinterpret(Arena.ofAuto(), p -> {
                WORLDS.remove(number);
                LivingAbi.sbg_place_destroy(p);
            });
        }
        if (of != null) WORLDS.put(number, new WeakReference<>(of));
    }

    /** That of {@code world}, which may be null or a stub. */
    public static Place of(World world) {
        if (world == null) return NOWHERE;
        synchronized (OPEN) {
            return OPEN.computeIfAbsent(world, Place::new);
        }
    }

    /** {@code sbg_place*}. */
    public MemorySegment handle() {
        return handle;
    }

    /** The players whom its creatures know; null for nobody. Whoever gives them keeps them. */
    public void watch(com.stonebreak.mobs.entities.ai.behavior.PlayerRoster players) {
        GameLibrary.check(MindsAbi.sbg_place_roster(handle, players == null ? MemorySegment.NULL : players.handle()));
    }

    private static MemorySegment physics(MemorySegment user) {
        return in(user, MemorySegment.NULL, world -> {
            WorldPhysics physics = WorldPhysics.of(world);
            physics.syncModelBoxes(); // doors and torches as they are now
            return physics.engine().nativeHandle();
        });
    }

    /** What is asked about the world with this number; {@code none} when that is gone or fails. */
    private static <T> T in(MemorySegment user, T none, java.util.function.Function<World, T> question) {
        try {
            WeakReference<World> known = WORLDS.get(user.address());
            World world = known == null ? null : known.get();
            return world == null ? none : question.apply(world);
        } catch (RuntimeException | Error e) {
            EntityHost.failed(e);
            return none;
        }
    }
}
