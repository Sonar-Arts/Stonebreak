package com.stonebreak.frozen;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * The machine as the frozen terrain model code sees it. Where that code started nvidia-smi, opened a connection or loaded a library itself, its
 * frozen copy asks {@link #now}: the tests never touch a GPU or the network.
 */
public final class FrozenMachine {

    public record Response(int statusCode, InputStream body) {
    }

    public static volatile FrozenMachine now = new FrozenMachine();

    public long ramMiB = 65_536;
    public int cpus = 16;
    /** The engine's library; null when there is none. */
    public Path engine = Path.of("/lib/engine.so");
    /** What a program wrote, by its whole command line; null when it failed. */
    public Function<String, String> program = command -> null;
    /** Said when it cannot be started. */
    public String noProgram;
    public Function<String, Response> download = url -> new Response(404, InputStream.nullInputStream());

    String run(String... command) {
        return noProgram != null ? null : program.apply(String.join(" ", command));
    }

    String runOrFail(String... command) throws IOException {
        if (noProgram != null) throw new IOException(noProgram);
        return run(command);
    }

    Response download(String url) {
        return download.apply(url);
    }
}
