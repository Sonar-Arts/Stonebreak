package com.stonebreak.world.save.serialization;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi.sbg_saved_text;
import com.stonebreak.abi.SavesAbi.sbg_saved_time;
import com.stonebreak.abi.Scratch;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Moves texts, times and rows between Java and the records of {@code stonebreak/saves.h}. */
public final class SavedMemory {

    /** Room for most records; a longer one is asked for again. */
    private static final int RECORD = 1 << 14;

    private SavedMemory() {
    }

    /** Cleared: whatever is not set is 0 or none. */
    public static MemorySegment struct(Scratch s, long size) {
        return s.bytes(Math.max(1, size)).fill((byte) 0);
    }

    public static MemorySegment bytes(Scratch s, byte[] bytes) {
        MemorySegment to = s.bytes(Math.max(1, bytes.length));
        MemorySegment.copy(bytes, 0, to, ValueLayout.JAVA_BYTE, 0, bytes.length);
        return to;
    }

    /** The {@code count} structs of {@code size} bytes a field points to. */
    public static MemorySegment row(MemorySegment pointer, int count, long size) {
        return pointer.reinterpret(count * size);
    }

    /** Into the {@code sbg_saved_text} at {@code to}; null is none. */
    static void text(Scratch s, MemorySegment to, String text) {
        if (text == null) {
            sbg_saved_text.set_data(to, MemorySegment.NULL);
            sbg_saved_text.set_size(to, 0);
            return;
        }
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        sbg_saved_text.set_data(to, bytes(s, utf8));
        sbg_saved_text.set_size(to, utf8.length);
    }

    public static String text(MemorySegment from) {
        MemorySegment data = sbg_saved_text.get_data(from);
        if (data.equals(MemorySegment.NULL)) return null;
        return new String(data.reinterpret(sbg_saved_text.get_size(from)).toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
    }

    static MemorySegment texts(Scratch s, Collection<String> texts) {
        MemorySegment to = struct(s, sbg_saved_text.BYTES * texts.size());
        long at = 0;
        for (String text : texts) {
            text(s, to.asSlice(at, sbg_saved_text.BYTES), text);
            at += sbg_saved_text.BYTES;
        }
        return to;
    }

    static void eachText(MemorySegment from, int count, Consumer<String> take) {
        MemorySegment row = row(from, count, sbg_saved_text.BYTES);
        for (int i = 0; i < count; i++) take.accept(text(row.asSlice(i * sbg_saved_text.BYTES, sbg_saved_text.BYTES)));
    }

    static void time(MemorySegment to, LocalDateTime time) {
        sbg_saved_time.set_second(to, time.toEpochSecond(ZoneOffset.UTC));
        sbg_saved_time.set_nano(to, time.getNano());
    }

    static LocalDateTime time(MemorySegment from) {
        return LocalDateTime.ofEpochSecond(sbg_saved_time.get_second(from), sbg_saved_time.get_nano(from), ZoneOffset.UTC);
    }

    /** A {@code sbg_saved_time} of this moment. */
    public static MemorySegment now(Scratch s) {
        MemorySegment now = struct(s, sbg_saved_time.BYTES);
        time(now, LocalDateTime.now());
        return now;
    }

    /** A text result as its bytes; null for none. @throws IllegalStateException when the call fails */
    static byte[] result(Scratch s, Scratch.TextCall call) {
        MemorySegment out = s.bytes(RECORD);
        int length = call.run(out, RECORD);
        if (length >= RECORD) {
            out = s.bytes(length + 1L);
            length = call.run(out, length + 1);
        }
        if (GameLibrary.check(length) < 0) return null;
        return out.asSlice(0, length).toArray(ValueLayout.JAVA_BYTE);
    }

    /** What {@code read} makes of a record that {@code call} gives, which is dropped again. Null when there is none: {@link GameLibrary#error} says why. */
    public static <T> T read(Supplier<MemorySegment> call, long size, Function<MemorySegment, T> read, Consumer<MemorySegment> drop) {
        MemorySegment given = call.get();
        if (given.equals(MemorySegment.NULL)) return null;
        try {
            return read.apply(given.reinterpret(size));
        } finally {
            drop.accept(given);
        }
    }
}
