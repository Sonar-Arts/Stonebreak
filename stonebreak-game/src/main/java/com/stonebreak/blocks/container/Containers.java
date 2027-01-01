package com.stonebreak.blocks.container;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.ContainersAbi.sbg_containers_host;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.campfire.CampAnchor;
import com.stonebreak.blocks.campfire.CampfireRegistry;
import com.stonebreak.blocks.furnace.FurnaceStateRegistry;
import com.stonebreak.blocks.meatrack.MeatRackRegistry;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.items.NativeStacks;
import com.stonebreak.util.BlockPos;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/**
 * The furnaces, campfires, chests and meat racks of one world: libstonebreak's {@code sbg_containers} ({@code stonebreak/containers.h}), which smelts, cooks,
 * and keeps what they hold in the world's block states. The registries are views of it, one for each kind. What stays on this side: dropping items,
 * telling clients, and the goblin camps at fires.
 */
public final class Containers implements AutoCloseable {

    /** A block holds something else now, and this is its new state. */
    @FunctionalInterface
    public interface StateListener {
        void onStateChanged(BlockPos pos, String state);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(Containers.class);

    private static final Map<Long, WeakReference<Containers>> OPEN = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final MemorySegment HOST = functions();

    /** The calls of this thread that are under way here, and what one of the functions above threw meanwhile. */
    private static final class Calls {
        int depth;
        RuntimeException failed;
    }

    private static final ThreadLocal<Calls> CALLS = ThreadLocal.withInitial(Calls::new);

    private final World world;
    private final MemorySegment containers;
    private final MemorySegment versions;
    private final StateListener[] listeners = new StateListener[ContainersAbi.SBG_OLD_WORKBENCH];
    private volatile CampAnchor anchor = CampAnchor.NONE;

    private final FurnaceStateRegistry furnaces;
    private final ChestRegistry chests;
    private final MeatRackRegistry racks;
    private final CampfireRegistry fires;

    /**
     * @param world    null: nothing is written anywhere
     * @param smelting null: nothing smelts or cooks
     */
    public Containers(World world, SmeltingManager smelting) {
        this.world = world;
        long number = NEXT.getAndIncrement();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment host = sbg_containers_host.allocate(arena);
            MemorySegment.copy(HOST, 0, host, 0, HOST.byteSize());
            sbg_containers_host.set_user(host, MemorySegment.ofAddress(number));
            MemorySegment in = world == null ? null : world.handle();
            MemorySegment made = ContainersAbi.sbg_containers_create(GameContent.handle(), in == null ? MemorySegment.NULL : in,
                smelting == null ? MemorySegment.NULL : smelting.handle(), host);
            if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
            Arena mine = Arena.ofAuto();
            containers = made.reinterpret(mine, c -> {
                OPEN.remove(number);
                ContainersAbi.sbg_containers_destroy(c);
            });
            versions = ContainersAbi.sbg_containers_versions(containers).reinterpret(8L * ContainersAbi.SBG_OLD_WORKBENCH, mine, null);
        }
        furnaces = new FurnaceStateRegistry(this);
        chests = new ChestRegistry(this);
        racks = new MeatRackRegistry(this);
        fires = new CampfireRegistry(this, smelting);
        OPEN.put(number, new WeakReference<>(this));
    }

    /** {@code sbg_containers*}; it goes with this object. */
    public MemorySegment handle() {
        return containers;
    }

    MemorySegment versions() {
        return versions;
    }

    public FurnaceStateRegistry furnaces() {
        return furnaces;
    }

    public ChestRegistry chests() {
        return chests;
    }

    public MeatRackRegistry racks() {
        return racks;
    }

    public CampfireRegistry fires() {
        return fires;
    }

    /** From now on they come, go and are saved with the world's cubes. */
    public void attach() {
        call(() -> ContainersAbi.sbg_containers_attach(containers));
    }

    /** Furnaces and fires burn for a tick of the world. */
    public void tick(float seconds) {
        call(() -> ContainersAbi.sbg_containers_tick(containers, seconds));
    }

    /** Before the last save: every camp goes into its cube, and every fire's state into the world, as when their cubes leave. */
    public void freezeCamps() {
        call(() -> ContainersAbi.sbg_containers_freeze(containers));
    }

    /** They belong to no world any more; what somebody still has of them stays good. Before {@code sbg_world_close}. */
    @Override
    public void close() {
        ContainersAbi.sbg_containers_close(containers);
    }

    // ---- for the registries -----------------------------------------------------------------------------------------------------------------

    /** What a call returns, unless it failed or one of the functions it asked did. */
    public int call(IntSupplier call) {
        Calls calls = CALLS.get();
        calls.depth++;
        int result;
        try {
            result = call.getAsInt();
        } finally {
            calls.depth--;
        }
        RuntimeException failed = calls.failed;
        if (failed != null) {
            calls.failed = null;
            throw failed;
        }
        com.stonebreak.world.WorldHost.rethrow();
        return GameLibrary.check(result);
    }

    public <S extends BlockHolder> Holders<S> holders(int kind, java.util.function.BiFunction<BlockPos, MemorySegment, S> object) {
        return new Holders<>(this, kind, object);
    }

    public void listen(int kind, StateListener listener) {
        synchronized (listeners) {
            listeners[kind] = listener;
        }
    }

    public void setAnchor(CampAnchor anchor) {
        this.anchor = anchor != null ? anchor : CampAnchor.NONE;
    }

    public void placed(int kind, int x, int y, int z) {
        call(() -> ContainersAbi.sbg_containers_placed(containers, kind, x, y, z));
    }

    /** @param near where whoever broke it is, or null */
    public void broken(int kind, int x, int y, int z, org.joml.Vector3dc near) {
        try (com.stonebreak.abi.Scratch s = com.stonebreak.abi.Scratch.open()) {
            MemorySegment at = near == null ? MemorySegment.NULL : s.bytes(24);
            if (near != null) {
                at.set(ValueLayout.JAVA_DOUBLE, 0, near.x());
                at.set(ValueLayout.JAVA_DOUBLE, 8, near.y());
                at.set(ValueLayout.JAVA_DOUBLE, 16, near.z());
            }
            call(() -> ContainersAbi.sbg_containers_broken(containers, kind, x, y, z, at));
        }
    }

    public void persist(int kind, BlockPos pos) {
        call(() -> ContainersAbi.sbg_containers_persist(containers, kind, pos.x(), pos.y(), pos.z()));
    }

    public void echo(int kind, BlockPos pos, String state, int ack) {
        try (com.stonebreak.abi.Scratch s = com.stonebreak.abi.Scratch.open()) {
            MemorySegment text = s.of(state);
            call(() -> ContainersAbi.sbg_containers_echo(containers, kind, pos.x(), pos.y(), pos.z(), text, ack));
        }
    }

    public boolean cook(BlockPos pos, int item) {
        return call(() -> ContainersAbi.sbg_containers_cook(containers, pos.x(), pos.y(), pos.z(), item)) != 0;
    }

    // ---- what the native side asks for ---------------------------------------------------------------------------------------------------------

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment host = sbg_containers_host.allocate(forever);
        sbg_containers_host.set_changed(host, ContainersAbi.sbg_containers_host_changed.pointer((user, kind, x, y, z, state) -> of(user, c -> {
            StateListener listener;
            synchronized (c.listeners) {
                listener = c.listeners[kind];
            }
            if (listener != null) listener.onStateChanged(new BlockPos(x, y, z), NativeApi.text(state));
        }), forever));
        sbg_containers_host.set_drop(host, ContainersAbi.sbg_containers_host_drop.pointer((user, x, y, z, stack, near) -> of(user, c -> {
            MemorySegment n = near.reinterpret(24);
            DropUtil.createItemDrop(c.world, new Vector3d(x, y, z), NativeStacks.read(stack.reinterpret(com.stonebreak.abi.ItemsAbi.sbg_stack.BYTES), 0),
                near.address() == 0 ? null : new Vector3d(n.get(ValueLayout.JAVA_DOUBLE, 0), n.get(ValueLayout.JAVA_DOUBLE, 8), n.get(ValueLayout.JAVA_DOUBLE, 16)));
        }), forever));
        sbg_containers_host.set_camps(host, ContainersAbi.sbg_containers_host_camps.pointer((user, what, cx, cy, cz) -> of(user, c -> c.camps(what, new CubePos(cx, cy, cz))), forever));
        sbg_containers_host.set_camp(host, ContainersAbi.sbg_containers_host_camp.pointer((user, x, y, z, old) -> of(user, c -> {
            BlockPos fire = new BlockPos(x, y, z);
            if (old.address() == 0) c.anchor.extinguished(fire);
            else c.anchor.legacyCamp(fire, NativeApi.text(old));
        }), forever));
        return host;
    }

    private void camps(int what, CubePos pos) {
        Cube cube = anchor == CampAnchor.NONE || world == null ? null : world.getCube(pos.x(), pos.y(), pos.z());
        if (cube == null) return;
        switch (what) {
            case ContainersAbi.SBG_CAMPS_COME -> anchor.cubeInstalled(cube);
            case ContainersAbi.SBG_CAMPS_LEAVE -> anchor.cubeUnloading(cube);
            default -> anchor.cubeSaving(cube);
        }
    }

    /** What it throws is thrown again by {@link #call}, as nothing may be thrown into the native code. When the world called, nobody waits for that. */
    private static void of(MemorySegment user, Consumer<Containers> what) {
        try {
            WeakReference<Containers> open = OPEN.get(user.address());
            Containers containers = open == null ? null : open.get();
            if (containers != null) what.accept(containers);
        } catch (RuntimeException e) {
            Calls calls = CALLS.get();
            if (calls.depth > 0 && calls.failed == null) calls.failed = e;
            else LOGGER.error("What a furnace, a fire, a chest or a rack led to failed", e);
        } catch (Throwable t) {
            LOGGER.error("What a furnace, a fire, a chest or a rack led to failed", t);
        }
    }
}
