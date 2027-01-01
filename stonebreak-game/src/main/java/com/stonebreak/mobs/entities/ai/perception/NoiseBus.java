package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_place_host;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_noise;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.Place;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The one-off sounds made in a world lately — a block broken, a swing, a death — for every
 * listening mob to hear once (#321; {@code sbg_noises}). Continuous movement noise is not posted here; perception
 * reads that from the player itself each tick.
 *
 * <p>Each event is numbered in order and kept for {@link #RETENTION_NANOS}, comfortably longer
 * than one perception period, so every mob's next perception tick sees it. A listener asks for
 * the events after the last number it heard, so it hears each event exactly once whatever its
 * tick phase.
 *
 * <p>Written and read on the authoritative world's tick thread only.
 */
public final class NoiseBus {

    /**
     * Sound number {@code seq}: {@code loudness} (0–10, see {@link Loudness}) at {@code position},
     * made at {@code time} by {@code source} — the mob that made it, which does not hear itself, or
     * null for a player's or the world's sounds.
     */
    public record NoiseEvent(long seq, Vector3d position, float loudness, long time, Entity source) {}

    static final long RETENTION_NANOS = MindsAbi.SBG_NOISE_NANOS;

    private final MemorySegment handle;
    /** What a world's noises belong to. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final Object of;

    private NoiseBus(MemorySegment handle, Object of) {
        if (handle.address() == 0) throw new IllegalStateException(GameLibrary.error());
        this.handle = handle;
        this.of = of;
    }

    public NoiseBus() {
        this(SimClock::nanoTime);
    }

    /** With a controllable clock, for tests. */
    public NoiseBus(LongSupplier clock) {
        this(create(clock), null);
    }

    private static MemorySegment create(LongSupplier clock) {
        Arena with = Arena.ofAuto();
        try (Scratch s = Scratch.open()) {
            MemorySegment host = s.bytes(sbg_place_host.BYTES).fill((byte) 0);
            sbg_place_host.set_nanos(host, LivingAbi.sbg_place_host_nanos.pointer(user -> clock.getAsLong(), with));
            return MindsAbi.sbg_noises_create(host).reinterpret(with, MindsAbi::sbg_noises_destroy);
        }
    }

    /** What the creatures of {@code world} hear. */
    public static NoiseBus of(World world) {
        Place place = Place.of(world);
        return new NoiseBus(MindsAbi.sbg_place_noises(place.handle()), place);
    }

    /** {@code sbg_noises*}. */
    public MemorySegment handle() {
        return handle;
    }

    /** The number of the latest sound posted (0 before any); listeners keep the one they heard up to. */
    public long latest() {
        return MindsAbi.sbg_noises_latest(handle);
    }

    /** Posts a sound to {@code world}'s bus; nothing without a world or a bus (tests, mocks). */
    public static void emitIn(World world, Vector3dc position, float loudness) {
        emitIn(world, position, loudness, null);
    }

    /** Posts a sound made by {@code source} to {@code world}'s bus; see {@link NoiseEvent#source()}. */
    public static void emitIn(World world, Vector3dc position, float loudness, Entity source) {
        NoiseBus bus = world != null ? world.noiseBus() : null;
        if (bus != null) {
            bus.emit(position, loudness, source);
        }
    }

    /** Posts a sound nobody in particular made. Silent sounds (loudness ≤ 0) are dropped. */
    public void emit(Vector3dc position, float loudness) {
        emit(position, loudness, null);
    }

    /** Posts a sound made by {@code source}. Silent sounds (loudness ≤ 0) are dropped. */
    public void emit(Vector3dc position, float loudness, Entity source) {
        EntityHost.check(MindsAbi.sbg_noise_make(handle, position.x(), position.y(), position.z(), loudness, source == null ? 0 : source.who()));
    }

    /** Hands every still-retained event numbered after {@code since} to {@code sink}, oldest first. */
    public void heardSince(long since, Consumer<NoiseEvent> sink) {
        try (Scratch s = Scratch.open()) {
            int room = EntityHost.check(MindsAbi.sbg_noises_since(handle, since, MemorySegment.NULL, 0));
            MemorySegment all = s.bytes(sbg_noise.BYTES * room);
            int n = Math.min(room, EntityHost.check(MindsAbi.sbg_noises_since(handle, since, all, room)));
            for (int i = 0; i < n; i++) {
                long at = i * sbg_noise.BYTES;
                sink.accept(new NoiseEvent(sbg_noise.get_number(all, at), new Vector3d(sbg_noise.get_x(all, at), sbg_noise.get_y(all, at),
                    sbg_noise.get_z(all, at)), sbg_noise.get_loudness(all, at), sbg_noise.get_time(all, at), EntityHost.of(sbg_noise.get_source(all, at))));
            }
        }
    }
}
