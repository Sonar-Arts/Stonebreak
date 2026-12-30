package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.data.ValueCodec;
import com.openmason.engine.ui.paint.MasonPaint;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.List;

/**
 * The checks an editor runs on documents, hosts and scripts ({@code mua_call}, mason/ui_author.h; the operations are in
 * OpenMason's {@code native/ui_author/src/*_ops.cpp}). The game itself needs none of them. Not a test class.
 */
public final class UiTools {

    private static final MethodHandle CALL = MasonPaint.function("mua_call", ValueLayout.JAVA_LONG, ValueLayout.ADDRESS,
        ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
    private static final MethodHandle LAST_ERROR = MasonPaint.function("mua_last_error", ValueLayout.ADDRESS);

    private UiTools() {
    }

    /** @throws IllegalArgumentException when the operation refuses its arguments */
    public static UiValue ask(String operation, UiValue... args) {
        try (Arena arena = Arena.ofConfined()) {
            ValueCodec in = new ValueCodec(arena).encode(new UiValue.Arr(List.of(args)));
            MemorySegment out = arena.allocate(ValueLayout.ADDRESS);
            long length = (long) CALL.invokeExact(arena.allocateFrom(operation), in.segment(), in.length(),
                MemorySegment.NULL, MemorySegment.NULL, out);
            if (length < 0) {
                throw new IllegalArgumentException(operation + ": "
                    + ((MemorySegment) LAST_ERROR.invokeExact()).reinterpret(Long.MAX_VALUE).getString(0));
            }
            return ValueCodec.decode(out.get(ValueLayout.ADDRESS, 0), length);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
