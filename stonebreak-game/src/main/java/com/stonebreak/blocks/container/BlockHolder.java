package com.stonebreak.blocks.container;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.StackSlots;
import com.stonebreak.util.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What one block holds: a handle on libstonebreak's {@code sbg_holder} ({@code stonebreak/containers.h}), where it changes. It stays good when the block
 * is gone. A world has one object for each of its blocks ({@link Containers}); one made here belongs to no world.
 */
public abstract class BlockHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger(BlockHolder.class);
    /** Who watches a holder, by its address. */
    private static final Map<Long, Runnable> WATCHERS = new ConcurrentHashMap<>();
    private static final MemorySegment CHANGED = ContainersAbi.sbg_holder_changed_fn.pointer(BlockHolder::changed, Arena.global());

    private final BlockPos pos;
    private final MemorySegment holder;
    private final Slots slots;

    /** One by itself, empty. */
    protected BlockHolder(int kind, BlockPos pos) {
        this(pos, ContainersAbi.sbg_holder_create(GameContent.handle(), kind, pos.x(), pos.y(), pos.z()));
    }

    /** @param holder becomes this one's to give back */
    protected BlockHolder(BlockPos pos, MemorySegment holder) {
        if (holder.address() == 0) throw new IllegalStateException(GameLibrary.error());
        Arena mine = Arena.ofAuto();
        this.pos = pos;
        this.holder = holder.reinterpret(mine, BlockHolder::drop);
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(8);
            int count = GameLibrary.check(ContainersAbi.sbg_holder_slots(this.holder, out));
            this.slots = new Slots(this.holder, out.get(ValueLayout.ADDRESS, 0).reinterpret(mine, null), count);
        }
    }

    private static void drop(MemorySegment holder) {
        WATCHERS.remove(holder.address());
        ContainersAbi.sbg_holder_drop(holder);
    }

    /** Called by the native side, where nothing may be thrown. */
    private static void changed(MemorySegment address) {
        try {
            Runnable watcher = WATCHERS.get(address.address());
            if (watcher != null) watcher.run();
        } catch (Throwable t) {
            LOGGER.warn("A furnace's change listener failed", t);
        }
    }

    protected final MemorySegment holder() {
        return holder;
    }

    public final BlockPos getPos() {
        return pos;
    }

    /** The live slots. */
    protected final StackSlots slots() {
        return slots;
    }

    /** The block's state as it should be now ({@code World.setBlockStateAt}). */
    public final String toStateString() {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> ContainersAbi.sbg_holder_state(holder, out, cap));
        }
    }

    /** Becomes what a state says; null or another block's empties it. */
    public final void loadStateString(String raw) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(ContainersAbi.sbg_holder_read(holder, s.of(raw)));
        }
    }

    /**
     * Puts in as much of {@code from} as fits, onto stacks of the same first, then into empty slots; {@code from} keeps the rest. The shift-click, on the
     * server and as the client's prediction alike.
     *
     * @return whether anything moved
     */
    public final boolean fill(ItemStack from) {
        return slots.fill(from);
    }

    /** How many of {@code stack} {@link #fill} would take now. */
    protected int roomFor(ItemStack stack) {
        return stack.getCount() - slots.fill(stack, false);
    }

    /** The last slot that is not empty, or -1. */
    protected final int lastFilled() {
        return Math.max(-1, ContainersAbi.sbg_holder_last(holder));
    }

    /** A click was sent with this number: until the server has seen it, what it says of the slots is from before. */
    public final void markSent(int seq) {
        ContainersAbi.sbg_holder_sent(holder, seq);
    }

    /** What the server says of the block, in place. {@code ack}: the last number it had seen ({@code BlockStateS2C.ack}). */
    public final void applyStateString(String raw, int ack) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(ContainersAbi.sbg_holder_echo(holder, s.of(raw), ack));
        }
    }

    /** The slots as they were before the first correction since this was last asked, or null for none. */
    public final String consumePreEchoSlots() {
        try (Scratch s = Scratch.open()) {
            int room = 1 << 14; // it is given once, so there is no asking again with more; 27 stacks with states are far from that
            MemorySegment out = s.bytes(room);
            int length = ContainersAbi.sbg_holder_corrected(holder, out, room);
            return length < 0 ? null : com.openmason.engine.cenda.NativeApi.text(out);
        }
    }

    protected final void watch(Runnable watcher) {
        if (watcher == null) {
            ContainersAbi.sbg_holder_watch(holder, MemorySegment.NULL, MemorySegment.NULL);
            WATCHERS.remove(holder.address());
        } else {
            WATCHERS.put(holder.address(), watcher);
            ContainersAbi.sbg_holder_watch(holder, CHANGED, MemorySegment.ofAddress(holder.address()));
        }
    }

    private static final class Slots extends StackSlots {

        private final MemorySegment holder;

        Slots(MemorySegment holder, MemorySegment slots, int count) {
            super(slots, count);
            this.holder = holder;
        }

        @Override
        protected String readState(int slot) {
            try (Scratch s = Scratch.open()) {
                return s.text((out, cap) -> ContainersAbi.sbg_holder_slot_state(holder, slot, out, cap));
            }
        }

        @Override
        protected void write(int slot, MemorySegment stack) {
            GameLibrary.check(ContainersAbi.sbg_holder_set(holder, slot, stack));
        }

        /** How many are left over. */
        int fill(ItemStack from, boolean apply) {
            try (Scratch s = Scratch.open()) {
                MemorySegment stack = s.bytes(sbg_stack.BYTES);
                sbg_stack.set_item(stack, from.getItem().getId());
                sbg_stack.set_count(stack, from.getCount());
                sbg_stack.set_state(stack, s.of(from.getState()));
                return GameLibrary.check(ContainersAbi.sbg_holder_fill(holder, stack, apply ? 1 : 0));
            }
        }

        boolean fill(ItemStack from) {
            if (from.isEmpty()) return false;
            releaseEmpty();
            int left = fill(from, true);
            if (left == from.getCount()) return false;
            from.setCount(left);
            return true;
        }
    }
}
