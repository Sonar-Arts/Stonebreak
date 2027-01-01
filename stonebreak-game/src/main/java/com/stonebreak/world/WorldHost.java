package com.stonebreak.world;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.abi.WorldAbi.sbg_world_desc;
import com.stonebreak.abi.WorldAbi.sbg_world_host;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.SimClock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * What libstonebreak's world ({@code sbg_world}) asks of this side and tells it: one set of functions for the process, each of which finds its
 * {@link World} by a number. What one of them throws is kept and thrown again by {@link #rethrow} when the call that led to it is back, because
 * nothing may be thrown into the native code.
 */
public final class WorldHost {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorldHost.class);

    private static final Map<Long, WeakReference<World>> OPEN = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final ThreadLocal<RuntimeException> FAILED = new ThreadLocal<>();
    private static final MemorySegment HOST = functions();

    private WorldHost() {
    }

    /** Makes the native world of {@code world}, which goes with it. */
    static MemorySegment open(World world, MemorySegment voxels, MemorySegment states, int mode, long minY, long maxY, long chance) {
        long number = NEXT.getAndIncrement();
        OPEN.put(number, new WeakReference<>(world));
        MemorySegment handle;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment desc = sbg_world_desc.allocate(arena);
            sbg_world_desc.set_content(desc, GameContent.handle());
            sbg_world_desc.set_states(desc, states);
            sbg_world_desc.set_voxels(desc, voxels);
            sbg_world_desc.set_min_y(desc, minY);
            sbg_world_desc.set_max_y(desc, maxY);
            sbg_world_desc.set_chance(desc, chance);
            sbg_world_desc.set_mode(desc, mode);
            MemorySegment host = desc.asSlice(sbg_world_desc.host, sbg_world_host.BYTES);
            MemorySegment.copy(HOST, 0, host, 0, HOST.byteSize());
            sbg_world_host.set_user(host, MemorySegment.ofAddress(number));
            handle = WorldAbi.sbg_world_create(desc);
        }
        if (handle.address() == 0) {
            OPEN.remove(number);
            throw new IllegalStateException(GameLibrary.error());
        }
        // It goes when nobody can use it any more, also not a call that is still running.
        return handle.reinterpret(Arena.ofAuto(), w -> {
            OPEN.remove(number);
            WorldAbi.sbg_world_destroy(w);
        });
    }

    /** {@code result}, unless a function of this side failed meanwhile or the library says that it did. */
    static int check(int result) {
        rethrow();
        return GameLibrary.check(result);
    }

    /** Throws what a function of this side failed with during the native call that is back now: after any call that may have changed a world. */
    public static void rethrow() {
        RuntimeException failed = FAILED.get();
        if (failed != null) {
            FAILED.remove();
            throw failed;
        }
    }

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment host = sbg_world_host.allocate(forever);
        sbg_world_host.set_nanos(host, WorldAbi.sbg_world_host_nanos.pointer(user -> nanos(), forever));
        sbg_world_host.set_cube(host, WorldAbi.sbg_world_host_cube.pointer((user, what, cx, cy, cz) ->
            of(user, w -> w.onCube(what, new CubePos(cx, cy, cz))), forever));
        sbg_world_host.set_mesh(host, WorldAbi.sbg_world_host_mesh.pointer((user, slot) -> of(user, w -> w.onMesh(slot)), forever));
        sbg_world_host.set_block(host, WorldAbi.sbg_world_host_block.pointer((user, x, y, z, before, now) ->
            of(user, w -> w.getAnimatedBlockRegistry().onBlockChanged((int) x, (int) y, (int) z, BlockType.getById(before), BlockType.getById(now))), forever));
        sbg_world_host.set_state(host, WorldAbi.sbg_world_host_state.pointer((user, x, y, z) ->
            of(user, w -> w.getAnimatedBlockRegistry().onStateChanged((int) x, (int) y, (int) z)), forever));
        sbg_world_host.set_happened(host, WorldAbi.sbg_world_host_happened.pointer((user, what, x, y, z, value) ->
            of(user, w -> w.onHappened(what, x, y, z, value)), forever));
        sbg_world_host.set_broken(host, WorldAbi.sbg_world_host_broken.pointer((user, x, y, z, block, state) ->
            of(user, w -> w.onBroken(x, y, z, BlockType.getById(block), NativeApi.text(state))), forever));
        sbg_world_host.set_physics(host, WorldAbi.sbg_world_host_physics.pointer(WorldHost::physics, forever));
        return host;
    }

    private static long nanos() {
        try {
            return SimClock.nanoTime();
        } catch (Throwable t) {
            LOGGER.error("The clock of play failed", t);
            return System.nanoTime();
        }
    }

    private static MemorySegment physics(MemorySegment user) {
        MemorySegment[] out = {MemorySegment.NULL};
        of(user, w -> {
            com.stonebreak.world.physics.WorldPhysics p = w.physics();
            if (p != null) out[0] = p.engine().nativeHandle();
        });
        return out[0];
    }

    private static void of(MemorySegment user, Consumer<World> what) {
        // What failed before is its own call's: a call made from in here may not take it for its own.
        RuntimeException before = FAILED.get();
        if (before != null) FAILED.remove();
        try {
            WeakReference<World> open = OPEN.get(user.address());
            World world = open == null ? null : open.get();
            if (world != null) what.accept(world);
        } catch (RuntimeException e) {
            if (before == null) before = e;
        } catch (Throwable t) {
            LOGGER.error("The world's host failed", t);
        } finally {
            if (before != null) FAILED.set(before);
        }
    }
}
