package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.frozen.FrozenDaedalusRequirements;
import com.stonebreak.frozen.FrozenMachine;
import com.stonebreak.frozen.FrozenTileMaker;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

/** A machine a test makes up, for libstonebreak ({@link #create}) and for the frozen Java ({@link #install}) alike. Never a GPU, never the network. */
public final class FakeMachine implements ModelHost {

    /** Kept, or its level would be forgotten with it. */
    private static final java.util.logging.Logger QUIET;

    static {
        // Both say a lot about machines on which nothing works.
        java.util.logging.Logger old = java.util.logging.Logger.getLogger("com.stonebreak.frozen");
        old.setLevel(java.util.logging.Level.OFF);
        QUIET = old;
        // By reflection: the game's module does not read Logback's.
        org.slf4j.Logger now = org.slf4j.LoggerFactory.getLogger("com.stonebreak.native");
        try {
            Class<?> level = now.getClass().getClassLoader().loadClass("ch.qos.logback.classic.Level");
            now.getClass().getMethod("setLevel", level).invoke(now, level.getField("OFF").get(null));
        } catch (ReflectiveOperationException e) {
            now.warn("It stays loud: {}", e.toString());
        }
    }

    public static final String MEMORY = "nvidia-smi --query-gpu=name,memory.total --format=csv,noheader,nounits";
    public static final String COMPUTE = "nvidia-smi --query-gpu=name,compute_cap --format=csv,noheader";

    /** What a program writes, by its command line; null: it fails. */
    public volatile Function<String, String> program = command -> command.equals(MEMORY) ? "NVIDIA RTX 9000, 98304\n" : "NVIDIA RTX 9000, 12.0\n";
    /** Why programs cannot be started. */
    public volatile String noProgram;
    public volatile int status = 404;
    public volatile byte[] file = {};
    public volatile FakeTerrain terrain = new FakeTerrain();
    public volatile String noTerrain;
    public Path engine = Path.of("/lib/engine.so"), library = Path.of("/lib/terrain.so");
    public long ram = 65_536;
    public int cpus = 16;

    @Override
    public Ran run(List<String> command, int seconds) throws IOException {
        if (noProgram != null) throw new IOException(noProgram);
        String said = program.apply(String.join(" ", command));
        return said == null ? new Ran(9, "no devices were found") : new Ran(0, said);
    }

    @Override
    public int download(String url, int connectSeconds, int seconds, Sink to) {
        for (int at = 0; status == 200 && at < file.length; at += 1 << 16) {
            byte[] part = java.util.Arrays.copyOfRange(file, at, Math.min(file.length, at + (1 << 16)));
            to.put(part, part.length);
        }
        return status;
    }

    @Override
    public void maker(MemorySegment out) {
        if (noTerrain != null) throw new IllegalStateException(noTerrain);
        terrain.fill(out);
    }

    @Override
    public Path engine() {
        return engine;
    }

    @Override
    public Path terrain() {
        return library;
    }

    @Override
    public long ramMiB() {
        return ram;
    }

    @Override
    public int cpus() {
        return cpus;
    }

    /** That both saw the same; else says where they part. */
    static void same(List<String> was, List<String> is, String what) {
        for (int i = 0; i < Math.max(was.size(), is.size()); i++) {
            String a = i < was.size() ? String.valueOf(was.get(i)) : "(nothing)", b = i < is.size() ? String.valueOf(is.get(i)) : "(nothing)";
            if (!a.equals(b)) {
                throw new AssertionError(what + ", line " + i + "\nJava: " + a + "\nC++:  " + b + "\nafter: "
                    + String.join("\n       ", was.subList(Math.max(0, i - 12), i)));
            }
        }
    }

    /** A {@code sbg_model} on this machine, which goes with {@code arena}. */
    public MemorySegment create(Arena arena) {
        return ModelHost.create(this, arena).reinterpret(arena, TerrainModelAbi::sbg_model_destroy);
    }

    /** From now on the frozen Java runs on this machine. */
    public void install() {
        FrozenMachine m = new FrozenMachine();
        m.ramMiB = ram;
        m.cpus = cpus;
        m.engine = engine;
        m.program = program;
        m.noProgram = noProgram;
        m.download = url -> new FrozenMachine.Response(status, new ByteArrayInputStream(file));
        FrozenMachine.now = m;
        FrozenTileMaker.unavailable = noTerrain;
        FrozenTileMaker.library = library;
        FrozenTileMaker.opener = terrain.frozen();
        FrozenDaedalusRequirements.forget();
    }
}
