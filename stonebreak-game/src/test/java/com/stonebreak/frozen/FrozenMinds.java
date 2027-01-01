package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.world.World;

import java.util.IdentityHashMap;
import java.util.Map;

/** What a world and a creature had of the frozen classes: their fields are gone from the game, so the frozen ones are kept here. Cleared by each test. */
public final class FrozenMinds {

    private static final Map<LivingEntity, FrozenAwarenessController> AWARE = new IdentityHashMap<>();
    private static final Map<World, FrozenPathfindingService> PATHS = new IdentityHashMap<>();
    private static final Map<World, FrozenNoiseBus> NOISES = new IdentityHashMap<>();

    private FrozenMinds() {
    }

    public static void forget() {
        PATHS.values().forEach(FrozenPathfindingService::close);
        AWARE.clear();
        PATHS.clear();
        NOISES.clear();
    }

    /** The field {@code LivingEntity.awareness}. */
    public static void aware(LivingEntity of, FrozenAwarenessController awareness) {
        AWARE.put(of, awareness);
    }

    public static FrozenAwarenessController aware(LivingEntity of) {
        return AWARE.get(of);
    }

    static FrozenAwarenessController awareness(LivingEntity of) {
        return AWARE.get(of);
    }

    /** {@code World.pathfinding()}. */
    public static FrozenPathfindingService paths(World of) {
        return PATHS.computeIfAbsent(of, FrozenPathfindingService::forWorld);
    }

    /** {@code World.noiseBus()}. */
    public static FrozenNoiseBus noises(World of) {
        return NOISES.computeIfAbsent(of, w -> new FrozenNoiseBus());
    }
}
