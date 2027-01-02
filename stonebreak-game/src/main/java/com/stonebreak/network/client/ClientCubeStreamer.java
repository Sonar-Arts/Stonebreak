package com.stonebreak.network.client;

import com.openmason.engine.net.Packet;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStream;
import com.openmason.engine.voxel.world.StreamCenter;
import com.stonebreak.abi.ClientAbi;
import com.stonebreak.abi.ClientAbi.sbg_client_land_host;
import com.stonebreak.abi.ClientAbi.sbg_client_land_packet;
import com.stonebreak.abi.ClientAbi.sbg_client_land_values;
import com.stonebreak.abi.ClientAbi.sbg_viewer;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockMetaS2C;
import com.stonebreak.network.packet.world.BlockStateNamesS2C;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.network.packet.world.CubeAckC2S;
import com.stonebreak.network.packet.world.CubeDataS2C;
import com.stonebreak.network.packet.world.CubeHashesC2S;
import com.stonebreak.network.packet.world.CubeRequestC2S;
import com.stonebreak.network.packet.world.CubeUnloadC2S;
import com.stonebreak.network.packet.world.MultiBlockChangeS2C;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldHost;
import com.stonebreak.world.voxel.CubeEvents;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * The client half of cube streaming: libstonebreak's {@code sbg_client_land} ({@code stonebreak/client.h}) over a client world. This side turns
 * packets into calls and what it says into packets, and tells it which cubes came and went. OWNER thread (the client world's main thread) only.
 */
public final class ClientCubeStreamer {

    /** Sends a reliable packet to the server; false when not connected. */
    public interface Sink {
        boolean send(Packet packet);
    }

    /** Hears each block state from the server once the world has it. */
    public interface StateListener {
        void onState(long x, long y, long z, String state, int ack);
    }

    private static final MemorySegment HOST = functions(false);
    private static final MemorySegment HOST_WITH_CLOCK = functions(true);
    /** Whose native call is running on this thread. */
    private static final ThreadLocal<ClientCubeStreamer> CALLING = new ThreadLocal<>();

    /** Test seam: without the search for unknown columns a record race is decided (the cubes win it). */
    private static volatile boolean recordScan = true;

    private final MemorySegment land;
    private final LongSupplier clock;
    private StateListener states = (x, y, z, state, ack) -> { };
    private Sink sink;
    private Throwable failed;

    private World boundWorld;
    private final CubeEvents.InstallListener installListener = (w, cube) -> call(() -> heard(WorldAbi.SBG_CUBE_INSTALLED, cube.pos()));
    private final CubeEvents.UnloadListener unloadListener = (w, cube) -> call(() -> heard(WorldAbi.SBG_CUBE_GONE, cube.pos()));

    public ClientCubeStreamer() {
        this(null);
    }

    /** {@code clock}: nanoseconds, in place of the system's; for tests. */
    ClientCubeStreamer(LongSupplier clock) {
        this.clock = clock;
        MemorySegment made = ClientAbi.sbg_client_land_create(clock == null ? HOST : HOST_WITH_CLOCK);
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        land = made.reinterpret(Arena.ofAuto(), ClientAbi::sbg_client_land_destroy);
    }

    public void setStateListener(StateListener listener) {
        states = listener;
    }

    // ---- from the server ---------------------------------------------------------------------------------------------

    /** A cube batch arrived: queued for {@link #pump}. */
    public void accept(CubeDataS2C batch) {
        for (CubeDataS2C.Column c : batch.columns()) {
            try (Scratch s = Scratch.open()) {
                GameLibrary.check(ClientAbi.sbg_client_land_column(land, c.cx(), c.cz(), bytes(s, c.bytes()), c.bytes().length));
            }
        }
        for (CubeDataS2C.CubeRecord r : batch.cubes()) {
            try (Scratch s = Scratch.open()) {
                GameLibrary.check(ClientAbi.sbg_client_land_cube(land, r.cx(), r.cy(), r.cz(), bytes(s, r.bytes()), r.bytes().length,
                    ints(s, r.stateCells()), s.of(String.join("\0", r.stateValues())), r.stateCells().length));
            }
        }
    }

    /** Server block-state names for ids firstId..; the world gets them before any cube. */
    public void acceptNames(BlockStateNamesS2C names) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(ClientAbi.sbg_client_land_names(land, names.firstId(), s.of(String.join("\0", names.names())), names.names().size()));
        }
    }

    // Changes of blocks wait for their cube when it is on its way, and are lost when the client does not have it. `world` may be null: none yet.

    public void applyBlockChange(World world, BlockChangeS2C b) {
        call(() -> ClientAbi.sbg_client_land_block(land, handle(world), b.x(), b.y(), b.z(), b.blockTypeId() & 0xFFFF));
    }

    public void applyBlockState(World world, BlockStateS2C b) {
        try (Scratch s = Scratch.open()) {
            MemorySegment state = s.of(b.state());
            call(() -> ClientAbi.sbg_client_land_state(land, handle(world), b.x(), b.y(), b.z(), state, b.ack()));
        }
    }

    public void applyMultiBlock(World world, MultiBlockChangeS2C m) {
        section(world, ClientAbi.SBG_CLIENT_LAND_BLOCKS, m.sectionX(), m.sectionY(), m.sectionZ(), m.packed());
    }

    public void applyBlockMeta(World world, BlockMetaS2C m) {
        switch (m.metaKind()) {
            case BlockMetaS2C.KIND_SNOW_LAYERS -> section(world, ClientAbi.SBG_CLIENT_LAND_SNOW, m.sectionX(), m.sectionY(), m.sectionZ(), m.packed());
            case BlockMetaS2C.KIND_WATER_LEVEL -> section(world, ClientAbi.SBG_CLIENT_LAND_WATER, m.sectionX(), m.sectionY(), m.sectionZ(), m.packed());
            default -> { }
        }
    }

    private void section(World world, int what, long sx, long sy, long sz, int[] packed) {
        try (Scratch s = Scratch.open()) {
            MemorySegment numbers = ints(s, packed);
            call(() -> ClientAbi.sbg_client_land_section(land, handle(world), what, sx, sy, sz, numbers, packed.length));
        }
    }

    // ---- by itself ---------------------------------------------------------------------------------------------------

    /** Every frame: installs queued records into {@code world} for at most {@code budgetNs}. */
    public void pump(World world, long budgetNs) {
        if (world == null) return;
        bind(world);
        call(() -> ClientAbi.sbg_client_land_pump(land, budgetNs));
    }

    /** Requests, unload notices, the flow-control ack and the hash audit, 20 times a second. */
    public void clientTick(World world, Sink sink) {
        if (world == null) return;
        bind(world);
        CubeStream stream = world.stream();
        List<StreamCenter> centers = recordScan ? world.streamCenters() : List.of();
        try (Scratch s = Scratch.open()) {
            MemorySegment viewers = s.bytes(centers.size() * sbg_viewer.BYTES);
            for (int i = 0; i < centers.size(); i++) {
                sbg_viewer.set_x(viewers, i, centers.get(i).x());
                sbg_viewer.set_z(viewers, i, centers.get(i).z());
                sbg_viewer.set_radius(viewers, i, centers.get(i).radiusH());
            }
            sending(sink, () -> ClientAbi.sbg_client_land_tick(land, stream == null ? MemorySegment.NULL : stream.pointer(), viewers, centers.size()));
        }
    }

    /**
     * Sends checksums of up to {@code max} installed cubes (round robin; every cube when {@code max} is negative) for the server to compare.
     * Returns how many.
     */
    public int sendAudit(World world, Sink sink, int max) {
        return sending(sink, () -> ClientAbi.sbg_client_land_audit(land, world.handle(), max));
    }

    private void bind(World world) {
        if (boundWorld == world) return;
        unbind();
        boundWorld = world;
        world.addInstallListener(installListener);
        world.addUnloadListener(unloadListener);
        world.setLocalCubeListener(pos -> GameLibrary.check(heard(WorldAbi.SBG_CUBE_PREDICTED, pos)));
        GameLibrary.check(ClientAbi.sbg_client_land_bind(land, world.handle()));
    }

    private void unbind() {
        if (boundWorld == null) return;
        boundWorld.removeInstallListener(installListener);
        boundWorld.removeUnloadListener(unloadListener);
        boundWorld.setLocalCubeListener(null);
        boundWorld = null;
    }

    private int heard(int what, CubePos pos) {
        return ClientAbi.sbg_client_land_heard(land, what, pos.x(), pos.y(), pos.z());
    }

    /** Forgets everything (session end). */
    public void reset() {
        unbind();
        GameLibrary.check(ClientAbi.sbg_client_land_reset(land));
    }

    // ---- state -------------------------------------------------------------------------------------------------------

    /** TESTS ONLY: turns the search for columns without a record off (true restores it). JVM-wide. */
    public static void setRecordScanForTests(boolean on) {
        recordScan = on;
    }

    /** True while a cube record for (cx, cy, cz) waits in the install queue or for its INSTALLED event. */
    public boolean isPending(long cx, long cy, long cz) {
        return ClientAbi.sbg_client_land_pending(land, cx, cy, cz) != 0;
    }

    /** Cubes per server tick this client can install at its measured cost. */
    public float desiredCubesPerTick() {
        return value(sbg_client_land_values::get_per_tick);
    }

    /** Records waiting in the install queue. */
    public int queuedRecords() {
        return value(sbg_client_land_values::get_queued);
    }

    /** Columns whose cubes arrived without their record and whose record is still awaited. */
    public int columnRecordsWanted() {
        return value(sbg_client_land_values::get_records_wanted);
    }

    /** Column records recovered after their cubes arrived without them. */
    public long columnRecordsRecovered() {
        return value(sbg_client_land_values::get_records_recovered);
    }

    /** Cubes installed since the session started. */
    public long cubesInstalled() {
        return value(sbg_client_land_values::get_installed);
    }

    private <T> T value(java.util.function.Function<MemorySegment, T> which) {
        try (Scratch s = Scratch.open()) {
            MemorySegment values = s.bytes(sbg_client_land_values.BYTES);
            GameLibrary.check(ClientAbi.sbg_client_land_get(land, values));
            return which.apply(values);
        }
    }

    // ---- calls ------------------------------------------------------------------------------------------------------

    private int sending(Sink to, IntSupplier what) {
        Sink before = sink;
        sink = to;
        try {
            return call(what);
        } finally {
            sink = before;
        }
    }

    /** A call that may call back: what failed on this side during it is thrown here. */
    private int call(IntSupplier what) {
        ClientCubeStreamer outer = CALLING.get();
        CALLING.set(this);
        int result;
        try {
            result = what.getAsInt();
        } finally {
            CALLING.set(outer);
        }
        Throwable why = failed;
        failed = null;
        if (why instanceof Error e) throw e;
        if (why != null) throw (RuntimeException) why;
        WorldHost.rethrow();
        return GameLibrary.check(result);
    }

    private interface Answer {
        int of(ClientCubeStreamer who);
    }

    private static int answer(Answer what) {
        ClientCubeStreamer who = CALLING.get();
        try {
            return what.of(who);
        } catch (RuntimeException | Error e) {
            who.failed = e;
            return GameAbi.SBG_ERROR;
        }
    }

    private static MemorySegment functions(boolean withClock) {
        Arena forever = Arena.global();
        MemorySegment host = sbg_client_land_host.allocate(forever);
        if (withClock) {
            sbg_client_land_host.set_nanos(host, ClientAbi.sbg_client_land_host_nanos.pointer(user -> CALLING.get().clock.getAsLong(), forever));
        }
        sbg_client_land_host.set_send(host, ClientAbi.sbg_client_land_host_send.pointer(
            (user, packet) -> answer(who -> who.sink.send(packetOf(packet)) ? 1 : 0), forever));
        sbg_client_land_host.set_state(host, ClientAbi.sbg_client_land_host_state.pointer((user, x, y, z, state, ack) -> answer(who -> {
            who.states.onState(x, y, z, NativeApi.text(state), ack);
            return GameAbi.SBG_OK;
        }), forever));
        return host;
    }

    private static Packet packetOf(MemorySegment at) {
        MemorySegment p = at.reinterpret(sbg_client_land_packet.BYTES);
        int count = sbg_client_land_packet.get_count(p);
        int kind = sbg_client_land_packet.get_kind(p);
        if (kind == ClientAbi.SBG_CLIENT_LAND_ACK) {
            return new CubeAckC2S(sbg_client_land_packet.get_processed(p), sbg_client_land_packet.get_processed_kib(p),
                sbg_client_land_packet.get_per_tick(p));
        }
        long[] cubes = sbg_client_land_packet.get_cubes(p).reinterpret(count * 24L).toArray(ValueLayout.JAVA_LONG);
        return switch (kind) {
            case ClientAbi.SBG_CLIENT_LAND_REQUEST -> new CubeRequestC2S(cubes);
            case ClientAbi.SBG_CLIENT_LAND_UNLOADED -> new CubeUnloadC2S(cubes);
            case ClientAbi.SBG_CLIENT_LAND_HASHES -> new CubeHashesC2S(cubes,
                sbg_client_land_packet.get_hashes(p).reinterpret(count * 4L).toArray(ValueLayout.JAVA_INT));
            default -> throw new IllegalStateException("no packet of kind " + kind);
        };
    }

    private static MemorySegment handle(World world) {
        return world == null ? MemorySegment.NULL : world.handle();
    }

    private static MemorySegment bytes(Scratch s, byte[] from) {
        MemorySegment to = s.bytes(from.length);
        MemorySegment.copy(from, 0, to, ValueLayout.JAVA_BYTE, 0, from.length);
        return to;
    }

    private static MemorySegment ints(Scratch s, int[] from) {
        MemorySegment to = s.bytes(from.length * 4L);
        MemorySegment.copy(from, 0, to, ValueLayout.JAVA_INT, 0, from.length);
        return to;
    }
}
