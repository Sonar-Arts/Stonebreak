import com.openmason.engine.abi.EntityAbi;
import com.openmason.engine.abi.KernelsAbi;
import com.openmason.engine.abi.RenderAbi;
import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.cenda.NativeApi;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * One way for a C++ library to reach the engine, in a process of its own. Java uses the engine through the engine's own classes.
 * Arguments: order (java-first | game-first), way (address | foreign | loaded | open | linked), library, what to look for ("-" = Java's path).
 * The last line is the verdict: ONE, TWO, REFUSED (the library would not bind) or NOT-LOADED.
 */
public final class OneEngine {

    private static final Linker LINKER = Linker.nativeLinker();
    private static SymbolLookup game;
    private static boolean same = true;

    public static void main(String[] args) throws Throwable {
        boolean javaFirst = args[0].equals("java-first");
        String way = args[1];
        if (javaFirst) loadEngine();
        try {
            game = SymbolLookup.libraryLookup(Path.of(args[2]), Arena.global());
        } catch (IllegalArgumentException e) {
            verdict("NOT-LOADED");
            return;
        }
        if (bind(way, args[3]) != 0) {
            System.out.println("  " + text(game("sbp_error", FunctionDescriptor.of(ADDRESS)).invoke()));
            verdict("REFUSED");
            return;
        }
        if (!javaFirst) loadEngine();
        compare();
        verdict(same ? "ONE" : "TWO");
    }

    private static void loadEngine() {
        KernelsAbi.API.require();
        EntityAbi.API.require();
        RenderAbi.API.require();
    }

    /** Loads the engine too: asking {@link CendaKernels} starts it. */
    private static Path enginePath() {
        return CendaKernels.libraryPath().orElseThrow();
    }

    private static int bind(String way, String what) throws Throwable {
        Arena arena = Arena.global();
        MemorySegment argument = switch (way) {
            case "address" -> SymbolLookup.libraryLookup(enginePath(), arena).findOrThrow("ck_abi_version");
            case "foreign" -> game.findOrThrow("sbp_error"); // a function, but not one of the engine's
            default -> arena.allocateFrom(what.equals("-") ? enginePath().toString() : what);
        };
        int number = switch (way) {
            case "address", "foreign" -> 0;
            case "loaded" -> 1;
            case "open" -> 2;
            case "linked" -> 3;
            default -> throw new IllegalArgumentException(way);
        };
        return (int) game("sbp_bind", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS)).invoke(number, argument);
    }

    private static void compare() throws Throwable {
        MethodHandle number = game("sbp_gl_loaded", FunctionDescriptor.of(JAVA_INT));
        MethodHandle lastError = game("sbp_last_engine_error", FunctionDescriptor.of(ADDRESS));
        FunctionDescriptor onWorld = FunctionDescriptor.of(JAVA_INT, ADDRESS);

        // A handle made by one side and used by the other.
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment world = EntityAbi.ce_world_create(8);
            MemorySegment type = EntityAbi.ce_type_desc.allocate(arena);
            EntityAbi.ce_type_desc.set_width(type, 1);
            EntityAbi.ce_type_define(world, 3, type, MemorySegment.NULL);
            long fromJava = EntityAbi.ce_spawn(world, 3, 0, 12.5, 0, 0, 0);
            int committed = (int) game("sbp_commit", onWorld).invoke(world);
            double x = (double) game("sbp_x", FunctionDescriptor.of(JAVA_DOUBLE, ADDRESS, JAVA_LONG)).invoke(world, fromJava);
            long fromGame = (long) game("sbp_spawn", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_DOUBLE)).invoke(world, 3, 99.0);
            EntityAbi.ce_commit_spawns(world, arena.allocate(JAVA_LONG, 16), 16);
            boolean live = EntityAbi.ce_state(world, fromGame) == EntityAbi.CE_STATE_LIVE;
            int count = (int) game("sbp_count", onWorld).invoke(world);
            boolean works = committed == 1 && x == 12.5 && live && count == 2 && EntityAbi.ce_count(world, EntityAbi.CE_COUNT_LIVE) == 2;
            EntityAbi.ce_world_destroy(world);
            // Not part of the verdict: with two copies it works too, which is why nobody would notice them.
            System.out.println("  " + (works ? "works    " : "broken   ") + "  a world made by Java and filled by both (says nothing about copies)");
            if (!works) same = false;
        }

        // What the engine keeps for the process: its GL table.
        check((int) number.invoke() == 0 && RenderAbi.cx_gl_loaded() == 0, "GL table empty on both sides");
        int loaded = (int) game("sbp_load_gl", FunctionDescriptor.of(JAVA_INT)).invoke();
        check(loaded == 0 && (int) number.invoke() == 1 && RenderAbi.cx_gl_loaded() == 1, "GL table loaded by C++ is there for Java");

        // What it keeps for the thread: its last error.
        EntityAbi.ce_type_define(MemorySegment.NULL, 0, MemorySegment.NULL, MemorySegment.NULL);
        String mine = NativeApi.text(EntityAbi.ce_last_error());
        check(!mine.isEmpty() && mine.equals(text(lastError.invoke())), "error made by Java is read by C++");
        game("sbp_fail", FunctionDescriptor.of(JAVA_INT)).invoke();
        String theirs = text(lastError.invoke());
        check(!theirs.isEmpty() && !theirs.equals(mine) && theirs.equals(NativeApi.text(EntityAbi.ce_last_error())), "error made by C++ is read by Java");

        MemorySegment javas = SymbolLookup.libraryLookup(enginePath(), Arena.global()).findOrThrow("ck_abi_version");
        MemorySegment games = (MemorySegment) game("sbp_engine_address", FunctionDescriptor.of(ADDRESS)).invoke();
        check(javas.address() == games.address(), "same function at the same address");
        check(images() == 1, "one image of the engine in the process");
    }

    private static int images() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment to = arena.allocate(65536);
            int n = (int) game("sbp_images", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT)).invoke(to, 65536);
            to.getString(0).lines().forEach(l -> System.out.println("    image " + l));
            // Linux: the kernel's own list has to agree.
            Path maps = Path.of("/proc/self/maps");
            if (System.getProperty("os.name").equals("Linux")) {
                var files = Files.readAllLines(maps).stream().filter(l -> l.contains("cenda_kernels")).map(l -> l.split("\\s+", 6))
                    .map(f -> f[3] + ":" + f[4]).collect(Collectors.toSet());
                check(files.size() == n, "/proc/self/maps counts as many (" + n + ")");
            }
            return n;
        }
    }

    private static MethodHandle game(String name, FunctionDescriptor type) {
        return LINKER.downcallHandle(game.findOrThrow(name), type);
    }

    private static String text(Object address) {
        return NativeApi.text((MemorySegment) address);
    }

    private static void check(boolean ok, String what) {
        System.out.println("  " + (ok ? "same     " : "DIFFERENT") + "  " + what);
        if (!ok) same = false;
    }

    private static void verdict(String v) {
        System.out.println("VERDICT " + v);
    }
}
