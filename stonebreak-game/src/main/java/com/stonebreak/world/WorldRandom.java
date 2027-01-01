package com.stonebreak.world;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The chance of one world: every roll that affects play comes from here, so that a run can be repeated. A world
 * draws a new seed each time it is opened; {@code -Dstonebreak.random.seed=<n>} fixes it (the recorder does).
 *
 * <p>Each system has a stream of its own ({@link #stream}), and so has each entity ({@code Entity.random}): what one
 * of them rolls does not shift what the others get. A stream is a {@link Random}, whose sequence the native port can
 * reproduce ({@code java_compat.hpp}).
 */
public final class WorldRandom {

    public static final String SEED_PROPERTY = "stonebreak.random.seed";

    private static final long STEP = 0x9E3779B97F4A7C15L;
    private static final long FNV_OFFSET = 0xCBF29CE484222325L;
    private static final long FNV_PRIME = 0x100000001B3L;
    /** For what has no world: entities made in tests, stubbed worlds. */
    private static final WorldRandom NO_WORLD = new WorldRandom(new Random().nextLong());

    private final long seed;
    private final Map<String, Random> streams = new ConcurrentHashMap<>();
    private final AtomicLong entities = new AtomicLong();
    private volatile Runnable alsoRestart = () -> { };

    public WorldRandom(long seed) {
        this.seed = seed;
    }

    /** For a world being opened: the seed asked for, else a new one. */
    static WorldRandom fresh() {
        Long asked = Long.getLong(SEED_PROPERTY);
        return new WorldRandom(asked != null ? asked : new Random().nextLong());
    }

    /** {@code world}'s chance; one shared by everything without a world when it is null or a stub. */
    public static WorldRandom of(World world) {
        WorldRandom own = world == null ? null : world.random();
        return own == null ? NO_WORLD : own;
    }

    public long seed() {
        return seed;
    }

    /** Every stream, and the counting of entities, from its beginning again. What holds a stream keeps it. */
    public void restart() {
        streams.forEach((name, stream) -> stream.setSeed(streamSeed(name)));
        entities.set(0);
        alsoRestart.run();
    }

    /** What begins again with this: the streams of the native world. */
    void alsoRestart(Runnable other) {
        alsoRestart = other;
    }

    /** The stream called {@code name}: the same one at every call. */
    public Random stream(String name) {
        Random known = streams.get(name);
        return known != null ? known : streams.computeIfAbsent(name, n -> new Random(streamSeed(n)));
    }

    /** The seed of the next entity's own stream, in the order they are made. */
    public long nextEntitySeed() {
        return mix(seed + STEP * entities.incrementAndGet());
    }

    private long streamSeed(String name) {
        return mix(seed ^ hash(name));
    }

    /** SplitMix64's finalizer: neighbouring numbers become unrelated seeds. */
    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** FNV-1a, 64 bits. */
    private static long hash(String name) {
        long h = FNV_OFFSET;
        for (byte b : name.getBytes(StandardCharsets.UTF_8)) {
            h = (h ^ (b & 0xFF)) * FNV_PRIME;
        }
        return h;
    }
}
