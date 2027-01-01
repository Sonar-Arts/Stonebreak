package com.stonebreak.abi;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.cenda.NativeLibraryLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.List;

/**
 * {@code libstonebreak}: the parts of the game that are C++ already (#477). The classes generated beside this one ({@code bindings-game.txt}) are
 * its headers. There is no Java version to fall back to.
 *
 * <p>Whoever uses one of them first loads the library here, which gives it the engine of this process by the address of one function
 * ({@link CendaKernels#engineFunction}), and sends its messages to the log.
 */
public final class GameLibrary {

    private static final Logger LOGGER = LoggerFactory.getLogger("com.stonebreak.native");

    public static final NativeLibraryLocator.Spec GAME = new NativeLibraryLocator.Spec(
        "stonebreak", "stonebreak.game.path", "STONEBREAK_GAME_PATH",
        List.of(
            "stonebreak-game/native/build/release/src/game/",
            "stonebreak-game/native/build/debug/src/game/",
            "native/build/release/src/game/",
            "native/build/debug/src/game/",
            "../stonebreak-game/native/build/release/src/game/",
            "../stonebreak-game/native/build/debug/src/game/"),
        resource -> GameLibrary.class.getResourceAsStream("/" + resource));

    static {
        connect();
    }

    private GameLibrary() {
    }

    /** What goes wrong here is said again, with the reason, by the first call ({@code NativeApi.require}, {@link #check}). */
    private static void connect() {
        try {
            Path file = NativeLibraryLocator.locate(GAME);
            if (file == null) return;
            SymbolLookup library = SymbolLookup.libraryLookup(file, Arena.global());
            MethodHandle log = MethodHandles.lookup().findStatic(GameLibrary.class, "log",
                MethodType.methodType(void.class, int.class, MemorySegment.class));
            FunctionDescriptor logs = FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.ADDRESS);
            Linker linker = Linker.nativeLinker();
            linker.downcallHandle(library.findOrThrow("sbg_log_to"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS))
                .invokeExact(linker.upcallStub(log, logs, Arena.global()));
            int bound = (int) linker.downcallHandle(library.findOrThrow("sbg_engine"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)).invokeExact(CendaKernels.engineFunction());
            if (bound < 0) {
                MemorySegment why = (MemorySegment) linker.downcallHandle(library.findOrThrow("sbg_last_error"),
                    FunctionDescriptor.of(ValueLayout.ADDRESS)).invokeExact();
                LOGGER.error("libstonebreak cannot use the engine: {}", NativeApi.text(why));
            }
        } catch (Throwable t) {
            LOGGER.error("libstonebreak could not be connected to the engine", t);
        }
    }

    /** Called from any thread of the library's; nothing may leave it. */
    @SuppressWarnings("unused")
    private static void log(int level, MemorySegment text) {
        try {
            String message = NativeApi.text(text);
            switch (level) {
                case GameAbi.SBG_LOG_ERROR -> LOGGER.error(message);
                case GameAbi.SBG_LOG_WARN -> LOGGER.warn(message);
                case GameAbi.SBG_LOG_INFO -> LOGGER.info(message);
                default -> LOGGER.debug(message);
            }
        } catch (Throwable ignored) {
            // a message is not worth more
        }
    }

    /** What the library said about the call that just failed on this thread. */
    public static String error() {
        return NativeApi.text(GameAbi.sbg_last_error());
    }

    /** {@code result}, unless it is {@code SBG_ERROR}. @throws IllegalStateException with the library's reason */
    public static int check(int result) {
        if (result == GameAbi.SBG_ERROR) throw new IllegalStateException(error());
        return result;
    }
}
