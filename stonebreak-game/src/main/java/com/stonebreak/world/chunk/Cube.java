package com.stonebreak.world.chunk;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.world.World;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * One loaded 32^3 cube of a {@link World} as the game sees it. Its blocks and layers live in the native {@link CubeWorld}; what the game keeps with
 * it (states that are more than a look, and the named sections others save with the cube) is libstonebreak's {@code sbg_cube}, and this is a handle
 * on it. The world has one of these for each loaded cube. One can also be made alone, to read what was saved.
 *
 * <p>Coordinates are cube coordinates ({@code cx = x >> 5}). Reads are safe from any thread; writes belong to the world's owner thread.
 */
public final class Cube {

    public static final int EDGE = CubeWorld.CUBE_EDGE;

    /** What a walk of this thread found, for the functions below: one for the process, as making one takes longer than most walks. */
    private static final ThreadLocal<List<Seen>> FOUND = new ThreadLocal<>();
    private static final MemorySegment SEE_CELL = WorldAbi.sbg_cell_visit_fn.pointer((user, x, y, z, state) ->
        FOUND.get().add(new Seen(x, y, z, NativeApi.text(state))), Arena.global());
    private static final MemorySegment SEE_TEXT = WorldAbi.sbg_text_visit_fn.pointer((user, cell, raw) ->
        FOUND.get().add(new Seen(cell, 0, 0, NativeApi.text(raw))), Arena.global());

    private final World world;
    private final CubePos pos;
    private final MemorySegment cube;
    private volatile boolean entitiesGenerated;

    /** One by itself, empty. {@code world} is only whom {@link #world()} names; it may be null. */
    public Cube(World world, CubePos pos) {
        this(world, pos, WorldAbi.sbg_cube_create(pos.x(), pos.y(), pos.z()));
    }

    /** @param cube a {@code sbg_cube*}, which becomes this one's */
    public Cube(World world, CubePos pos, MemorySegment cube) {
        if (cube.address() == 0) throw new IllegalStateException(GameLibrary.error());
        this.world = world;
        this.pos = pos;
        this.cube = cube.reinterpret(Arena.ofAuto(), WorldAbi::sbg_cube_drop);
    }

    public World world() {
        return world;
    }

    public CubePos pos() {
        return pos;
    }

    public long cx() {
        return pos.x();
    }

    public long cy() {
        return pos.y();
    }

    public long cz() {
        return pos.z();
    }

    /** Lowest block coordinates of the cube. */
    public long minX() {
        return pos.minBlockX();
    }

    public long minY() {
        return pos.minBlockY();
    }

    public long minZ() {
        return pos.minBlockZ();
    }

    /** True when block (x, y, z) lies in this cube. */
    public boolean contains(long x, long y, long z) {
        return (x >> 5) == pos.x() && (y >> 5) == pos.y() && (z >> 5) == pos.z();
    }

    /** The cube-local cell index of a world block inside this cube. */
    public static int cellOf(long x, long y, long z) {
        return CubeWorld.cellIndex((int) (x & 31), (int) (y & 31), (int) (z & 31));
    }

    public static int localX(int cell) {
        return cell & 31;
    }

    public static int localZ(int cell) {
        return (cell >> 5) & 31;
    }

    public static int localY(int cell) {
        return (cell >> 10) & 31;
    }

    // ---- states --------------------------------------------------------------------------------------------------

    /** Visitor for {@link #forEachState}: world coordinates + the full state string. */
    @FunctionalInterface
    public interface StateVisitor {
        void accept(long x, long y, long z, String state);
    }

    /** Every cell whose block keeps a state, with that state; cells that only have a facing or an animation state are left out. */
    public void forEachState(StateVisitor visitor) {
        visit(false, visitor);
    }

    /** Every cell that has a state, with its whole raw string, block meta included. */
    public void forEachRawState(StateVisitor visitor) {
        visit(true, visitor);
    }

    private record Seen(long x, long y, long z, String state) {
    }

    /** Collected first: a visitor may do anything, and nothing may be thrown into the native code. */
    private void visit(boolean raw, StateVisitor visitor) {
        MemorySegment of = world == null ? null : world.handle();
        if (of == null) return;
        List<Seen> seen = found(() -> WorldAbi.sbg_world_states(of, cube, raw ? 1 : 0, SEE_CELL, MemorySegment.NULL));
        for (Seen s : seen) visitor.accept(s.x, s.y, s.z, s.state);
    }

    private static List<Seen> found(java.util.function.IntSupplier walk) {
        List<Seen> before = FOUND.get(), seen = new ArrayList<>();
        FOUND.set(seen);
        try {
            GameLibrary.check(walk.getAsInt());
        } finally {
            FOUND.set(before);
        }
        return seen;
    }

    /** The raw state of a cell that is kept whole with the cube, or null. */
    public String payloadState(int cell) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> WorldAbi.sbg_cube_text(cube, cell, out, cap));
        }
    }

    /** Sets (non-null) or clears (null) it. */
    public void setPayloadState(int cell, String raw) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(WorldAbi.sbg_cube_text_set(cube, cell, s.of(raw)));
        }
    }

    /** All of them, by cell index; a copy. */
    public Map<Integer, String> payloadStates() {
        Map<Integer, String> out = new TreeMap<>();
        for (Seen s : found(() -> WorldAbi.sbg_cube_texts(cube, SEE_TEXT, MemorySegment.NULL))) out.put((int) s.x, s.state);
        return Collections.unmodifiableMap(out);
    }

    // ---- sections and bytes ----------------------------------------------------------------------------------------

    /** True when states or sections changed since they were last written down ({@link #encodeBlob}). */
    public boolean isPayloadDirty() {
        return WorldAbi.sbg_cube_dirty(cube) != 0;
    }

    public void markPayloadDirty() {
        WorldAbi.sbg_cube_touch(cube);
    }

    /** Sets a named section (null removes it), saved with the cube the next time. The same bytes again change nothing. */
    public void putBlobSection(String name, byte[] bytes) {
        try (Arena arena = Arena.ofConfined()) {
            GameLibrary.check(WorldAbi.sbg_cube_section_set(cube, arena.allocateFrom(name, StandardCharsets.UTF_8),
                bytes == null || bytes.length == 0 ? MemorySegment.NULL : arena.allocateFrom(ValueLayout.JAVA_BYTE, bytes), bytes == null ? -1 : bytes.length));
        }
    }

    /** A named section, or null. */
    public byte[] blobSection(String name) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment key = arena.allocateFrom(name, StandardCharsets.UTF_8);
            return bytes(arena, (out, cap) -> WorldAbi.sbg_cube_section(cube, key, out, cap));
        }
    }

    /** The cube's blob, which is then written down; empty when there is nothing to keep. */
    public byte[] encodeBlob() {
        try (Arena arena = Arena.ofConfined()) {
            return bytes(arena, (out, cap) -> WorldAbi.sbg_cube_bytes(cube, out, cap));
        }
    }

    /** Takes states and sections from a blob; one that is none leaves nothing. */
    public void decodeBlob(byte[] blob) {
        try (Arena arena = Arena.ofConfined()) {
            boolean empty = blob == null || blob.length == 0;
            GameLibrary.check(WorldAbi.sbg_cube_bytes_set(cube, empty ? MemorySegment.NULL : arena.allocateFrom(ValueLayout.JAVA_BYTE, blob), empty ? 0 : blob.length));
        }
    }

    private interface BytesCall {
        long run(MemorySegment out, long cap);
    }

    private static byte[] bytes(Arena arena, BytesCall call) {
        long room = 1024;
        while (true) {
            MemorySegment out = arena.allocate(room);
            long size = call.run(out, room);
            if (size < 0) {
                GameLibrary.check((int) size);
                return null;
            }
            if (size <= room) return out.asSlice(0, size).toArray(ValueLayout.JAVA_BYTE);
            room = size;
        }
    }

    // ---- the host's own ---------------------------------------------------------------------------------------------

    /** True once the initial mob population of this cube ran (kept in a section: {@code CubeEntityStore}). */
    public boolean areEntitiesGenerated() {
        return entitiesGenerated;
    }

    public void setEntitiesGenerated(boolean generated) {
        this.entitiesGenerated = generated;
    }

    @Override
    public String toString() {
        return "Cube" + pos;
    }
}
