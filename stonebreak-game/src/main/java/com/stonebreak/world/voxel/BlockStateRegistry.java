package com.stonebreak.world.voxel;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WorldAbi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The names of a world's block states and the numbers its cells have for them ({@link VoxelLayers#STATE}): libstonebreak's {@code sbg_states}.
 * A name is how a block looks ({@code BlockRenderState.meshVariantKey}); what changes all the time, as a furnace's contents do, is kept with the
 * cube instead.
 *
 * <p>Number 0 is no state, 1 to {@link #FIXED_IDS} are the stalagmites' in every world, because the generator writes them; the others get the next
 * free one when they are first used. The table is saved next to the world's cubes, and a client's has to be its server's: the network sends
 * {@link #names()} on join and each new name ({@link #addListener}).
 *
 * <p>Thread-safe.
 */
public final class BlockStateRegistry {

    private static final Logger LOGGER = LoggerFactory.getLogger(BlockStateRegistry.class);

    public static final int NONE = 0;
    /** Number of fixed (stalagmite) ids after {@link #NONE}. */
    public static final int FIXED_IDS = WorldAbi.SBG_STATES_FIXED;

    /** Whom a native table belongs to, by the number it is given as its host. */
    private static final Map<Long, WeakReference<BlockStateRegistry>> OPEN = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final MemorySegment NAMED = WorldAbi.sbg_state_named_fn.pointer(BlockStateRegistry::named, Arena.global());

    private final MemorySegment states;
    /** The names as Java texts, by number: looked up for every state that is read. Written under the lock of this. */
    private volatile String[] names = new String[64];
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    /** Told about every id assigned after construction (on the registering thread). */
    @FunctionalInterface
    public interface Listener {
        void onRegistered(int id, String name);
    }

    public BlockStateRegistry() {
        long number = NEXT.getAndIncrement();
        OPEN.put(number, new WeakReference<>(this));
        MemorySegment made = WorldAbi.sbg_states_create(NAMED, MemorySegment.ofAddress(number));
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        states = made.reinterpret(Arena.ofAuto(), s -> {
            OPEN.remove(number);
            WorldAbi.sbg_states_destroy(s);
        });
    }

    private static void named(MemorySegment user, int id, MemorySegment name) {
        try {
            WeakReference<BlockStateRegistry> open = OPEN.get(user.address());
            BlockStateRegistry registry = open == null ? null : open.get();
            if (registry == null) return;
            String text = NativeApi.text(name);
            registry.remember(id, text);
            for (Listener l : registry.listeners) l.onRegistered(id, text);
        } catch (Throwable t) {
            LOGGER.error("A listener of block state {} failed", id, t);
        }
    }

    private synchronized void remember(int id, String name) {
        String[] n = names;
        if (id >= n.length) n = Arrays.copyOf(n, Math.max(id + 1, n.length * 2));
        n[id] = name;
        names = n;
    }

    /** The {@code sbg_states*}; it lives as long as this. */
    public MemorySegment handle() {
        return states;
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** The id of {@code name}, registering it when new; {@link #NONE} for null/blank. */
    public int idOf(String name) {
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(WorldAbi.sbg_states_number(states, s.of(name)));
        }
    }

    /** The id of {@code name} without registering; {@link #NONE} when unknown. */
    public int find(String name) {
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(WorldAbi.sbg_states_find(states, s.of(name)));
        }
    }

    /** The name of {@code id}, null for {@link #NONE} or an unknown id. */
    public String nameOf(int id) {
        if (id <= 0) return null;
        String[] n = names;
        if (id < n.length && n[id] != null) return n[id];
        String name = NativeApi.text(WorldAbi.sbg_states_name(states, id));
        if (name != null) remember(id, name);
        return name;
    }

    /** Number of registered names (ids 1..size). */
    public int size() {
        return GameLibrary.check(WorldAbi.sbg_states_count(states));
    }

    /** Every name in id order (index i = id i + 1). */
    public List<String> names() {
        int n = size();
        List<String> out = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) out.add(nameOf(i));
        return out;
    }

    /**
     * Replaces the table with {@code orderedNames} (index i = id i + 1), e.g. a saved world or the server's table. The fixed names must come first
     * and unchanged (a table that disagrees is rejected).
     */
    public void replaceAll(List<String> orderedNames) {
        forget();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment all = arena.allocateFrom(String.join("\0", orderedNames), StandardCharsets.UTF_8);
            accepted(WorldAbi.sbg_states_replace(states, all, orderedNames.size()));
        }
    }

    /** Loads a saved table, one name in a line; false when the file does not exist. */
    public boolean load(Path file) {
        forget();
        try (Arena arena = Arena.ofConfined()) {
            return accepted(WorldAbi.sbg_states_load(states, arena.allocateFrom(file.toString(), StandardCharsets.UTF_8))) != 0;
        }
    }

    /** Saves the table, one name in a line and safe from a power cut; nothing when it has not grown since the last time. */
    public void save(Path file) {
        try (Arena arena = Arena.ofConfined()) {
            GameLibrary.check(WorldAbi.sbg_states_save(states, arena.allocateFrom(file.toString(), StandardCharsets.UTF_8)));
        }
    }

    /** The texts here; those of the native table come back as they are asked for. */
    private synchronized void forget() {
        names = new String[64];
    }

    private static int accepted(int result) {
        if (result == GameAbi.SBG_ERROR) throw new IllegalArgumentException(GameLibrary.error());
        return result;
    }
}
