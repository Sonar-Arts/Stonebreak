package com.stonebreak.blocks.container;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.ContainersAbi.sbg_held_at;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.util.BlockPos;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.BiFunction;

/**
 * The holders of one kind in a world as objects, the same one for the same block as long as it is there. Listed anew when one came or went, which a
 * number in native memory says. Any thread may ask.
 */
public final class Holders<S extends BlockHolder> {

    private static final VarHandle VERSION = ValueLayout.JAVA_LONG.varHandle();

    private record Known<S>(long version, SortedMap<BlockPos, S> byPlace) {
    }

    private final Containers containers;
    private final int kind;
    private final BiFunction<BlockPos, MemorySegment, S> object;
    private volatile Known<S> known = new Known<>(-1, new TreeMap<>(BlockPos.ORDER));

    /** @param object makes one for a {@code sbg_holder*} that it has to give back */
    Holders(Containers containers, int kind, BiFunction<BlockPos, MemorySegment, S> object) {
        this.containers = containers;
        this.kind = kind;
        this.object = object;
    }

    /** All there are now, bottom up, then along z, then along x. Does not change any more. */
    public SortedMap<BlockPos, S> all() {
        Known<S> k = known;
        return k.version == version() ? k.byPlace : list();
    }

    public S get(BlockPos pos) {
        return all().get(pos);
    }

    /** An empty one where there is none. */
    public S getOrCreate(BlockPos pos) {
        S there = get(pos);
        if (there != null) return there;
        MemorySegment made = ContainersAbi.sbg_containers_get(containers.handle(), kind, pos.x(), pos.y(), pos.z(), 1);
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        there = get(pos);
        if (there == null || there.holder().address() != made.address()) return object.apply(pos, made); // gone again already
        ContainersAbi.sbg_holder_drop(made);
        return there;
    }

    private long version() {
        return (long) VERSION.getAcquire(containers.versions(), 8L * kind);
    }

    private synchronized SortedMap<BlockPos, S> list() {
        Known<S> before = known;
        long version = version(); // first: what comes meanwhile is found by the next one who asks
        if (before.version == version) return before.byPlace;
        SortedMap<BlockPos, S> now = new TreeMap<>(BlockPos.ORDER);
        try (Scratch s = Scratch.open()) {
            MemorySegment at;
            int count;
            int room = before.byPlace.size() + 16;
            while (true) {
                at = s.bytes(sbg_held_at.BYTES * room);
                count = GameLibrary.check(ContainersAbi.sbg_containers_list(containers.handle(), kind, at, room));
                if (count <= room) break;
                room = count + 16;
            }
            for (int i = 0; i < count; i++) {
                long a = sbg_held_at.BYTES * i;
                BlockPos pos = new BlockPos(sbg_held_at.get_x(at, a), sbg_held_at.get_y(at, a), sbg_held_at.get_z(at, a));
                S there = before.byPlace.get(pos);
                if (there == null || there.holder().address() != sbg_held_at.get_holder(at, a).address()) {
                    MemorySegment holder = ContainersAbi.sbg_containers_get(containers.handle(), kind, pos.x(), pos.y(), pos.z(), 0);
                    if (holder.address() == 0) continue;
                    there = object.apply(pos, holder);
                }
                now.put(pos, there);
            }
        }
        SortedMap<BlockPos, S> fixed = Collections.unmodifiableSortedMap(now);
        known = new Known<>(version, fixed);
        return fixed;
    }
}
