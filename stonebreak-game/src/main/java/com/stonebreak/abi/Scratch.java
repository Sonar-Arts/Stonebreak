package com.stonebreak.abi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;

/**
 * A thread's own native memory for the texts and small structs of a call, without an arena for each: what is taken between {@link #open} and
 * {@link #close} is given back together. Calls may nest.
 *
 * <pre>{@code
 * try (Scratch s = Scratch.open()) {
 *     return s.text((out, cap) -> BlocksAbi.sbg_state_payload(s.of(raw), out, cap));
 * }
 * }</pre>
 */
public final class Scratch implements AutoCloseable {

    private static final long SIZE = 1 << 16;
    /** Most texts are block states. */
    private static final int TEXT = 512;

    private static final ThreadLocal<Scratch> OWN = ThreadLocal.withInitial(Scratch::new);

    private final MemorySegment memory = Arena.ofAuto().allocate(SIZE, 16);
    private final long[] marks = new long[64];
    private int depth;
    private long used;
    /** For what does not fit; one for each opening that needed it. */
    private final Arena[] large = new Arena[marks.length];

    private Scratch() {
    }

    public static Scratch open() {
        Scratch s = OWN.get();
        s.marks[s.depth++] = s.used;
        return s;
    }

    @Override
    public void close() {
        used = marks[--depth];
        if (large[depth] != null) {
            large[depth].close();
            large[depth] = null;
        }
    }

    /** Not cleared. */
    public MemorySegment bytes(long size) {
        long at = (used + 15) & ~15L;
        if (at + size <= SIZE) {
            used = at + size;
            return memory.asSlice(at, size);
        }
        int top = depth - 1;
        if (large[top] == null) large[top] = Arena.ofConfined();
        return large[top].allocate(size, 16);
    }

    /** A text with its zero; {@code NULL} for null. */
    public MemorySegment of(String text) {
        if (text == null) return MemorySegment.NULL;
        int length = text.length();
        MemorySegment to = bytes(length * 3L + 1);
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            if (c >= 0x80) {
                to.setString(0, text, StandardCharsets.UTF_8);
                return to;
            }
            to.set(ValueLayout.JAVA_BYTE, i, (byte) c);
        }
        to.set(ValueLayout.JAVA_BYTE, length, (byte) 0);
        return to;
    }

    /** Of a text of {@link #of}, in bytes and without its zero. */
    public static long length(MemorySegment text) {
        long n = 0;
        while (text.get(ValueLayout.JAVA_BYTE, n) != 0) n++;
        return n;
    }

    public MemorySegment floats(float... values) {
        MemorySegment to = bytes(4L * values.length);
        MemorySegment.copy(values, 0, to, ValueLayout.JAVA_FLOAT, 0, values.length);
        return to;
    }

    /** x, y and z as doubles. */
    public MemorySegment point(org.joml.Vector3dc at) {
        MemorySegment to = bytes(24);
        to.set(ValueLayout.JAVA_DOUBLE, 0, at.x());
        to.set(ValueLayout.JAVA_DOUBLE, 8, at.y());
        to.set(ValueLayout.JAVA_DOUBLE, 16, at.z());
        return to;
    }

    public MemorySegment ints(int... values) {
        MemorySegment to = bytes(4L * values.length);
        MemorySegment.copy(values, 0, to, ValueLayout.JAVA_INT, 0, values.length);
        return to;
    }

    public static float[] floats(MemorySegment from, int count) {
        float[] out = new float[count];
        MemorySegment.copy(from, ValueLayout.JAVA_FLOAT, 0, out, 0, count);
        return out;
    }

    /** Boxes of 6 floats, one after the other. */
    public static java.util.List<float[]> boxes(MemorySegment from, int count) {
        java.util.List<float[]> out = new java.util.ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(floats(from.asSlice(24L * i, 24), 6));
        return out;
    }

    /** A call with a text result: writes to {@code out}, and returns the length, {@code SBG_NONE} or {@code SBG_ERROR}. */
    @FunctionalInterface
    public interface TextCall {
        int run(MemorySegment out, int cap);
    }

    /** What the call writes; null for none. @throws IllegalStateException when it fails */
    public String text(TextCall call) {
        int room = TEXT;
        MemorySegment out = bytes(room);
        int length = call.run(out, room);
        while (length >= room) { // again when somebody made it longer meanwhile
            room = length + 1;
            out = bytes(room);
            length = call.run(out, room);
        }
        if (length < 0) {
            GameLibrary.check(length);
            return null;
        }
        byte[] utf8 = new byte[length];
        MemorySegment.copy(out, ValueLayout.JAVA_BYTE, 0, utf8, 0, length);
        return new String(utf8, StandardCharsets.UTF_8);
    }
}
