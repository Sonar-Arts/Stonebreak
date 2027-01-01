package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.cenda.NativeLibraryLocator;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_model_host;
import com.stonebreak.world.generation.abi.TerrainAbi;
import com.stonebreak.world.generation.abi.WorldgenLibraries;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * What libstonebreak's terrain model asks of the process it runs in ({@code sbg_model_host}, {@code stonebreak/terrain_model.h}). It decides what
 * to run, to download and to load; this does it. Called from any thread.
 */
interface ModelHost {

    /** What a program said at its end. */
    record Ran(int exitCode, String text) {
    }

    /** Takes the first {@code length} bytes; false when there is no point in going on. */
    @FunctionalInterface
    interface Sink {
        boolean put(byte[] bytes, int length);
    }

    default String property(String name) {
        return System.getProperty(name);
    }

    /** Null when it was not done in time, or this thread is to stop. */
    Ran run(List<String> command, int seconds) throws IOException;

    /** The server's answer; the file goes to {@code to} when that is 200. */
    int download(String url, int connectSeconds, int seconds, Sink to) throws IOException;

    /** Fills a {@code sbg_tile_maker}. @throws RuntimeException with the reason when there is no terrain library */
    void maker(MemorySegment out);

    /** Files of the engine's library and the terrain library, or null. */
    Path engine();

    Path terrain();

    long ramMiB();

    int cpus();

    /** The {@code sbg_model*} of this game. */
    static MemorySegment model() {
        return Here.MODEL;
    }

    /** A new {@code sbg_model} that asks {@code host}, as long as {@code arena} is there. */
    static MemorySegment create(ModelHost host, Arena arena) {
        MemorySegment s = sbg_model_host.allocate(arena);
        sbg_model_host.set_user(s, MemorySegment.NULL);
        sbg_model_host.set_property(s, TerrainModelAbi.sbg_model_property_fn.pointer((user, name, out) -> answer(out, 0, () -> {
            String value = host.property(NativeApi.text(name));
            if (value == null) return 0;
            say(out, value);
            return 1;
        }), arena));
        sbg_model_host.set_run(s, TerrainModelAbi.sbg_model_run_fn.pointer((user, command, words, seconds, exit, out) ->
            answer(out, GameAbi.SBG_ERROR, () -> {
                List<String> line = new ArrayList<>();
                MemorySegment all = command.reinterpret(words * ValueLayout.ADDRESS.byteSize());
                for (int i = 0; i < words; i++) line.add(NativeApi.text(all.getAtIndex(ValueLayout.ADDRESS, i)));
                Ran ran = host.run(line, seconds);
                if (ran == null) return GameAbi.SBG_NONE;
                exit.reinterpret(4).set(ValueLayout.JAVA_INT, 0, ran.exitCode());
                say(out, ran.text());
                return GameAbi.SBG_OK;
            }), arena));
        sbg_model_host.set_download(s, TerrainModelAbi.sbg_model_download_fn.pointer((user, url, connect, seconds, to, why) ->
            answer(why, GameAbi.SBG_ERROR, () -> {
                try (Arena own = Arena.ofConfined()) {
                    MemorySegment part = own.allocate(1 << 16);
                    return host.download(NativeApi.text(url), connect, seconds, (bytes, length) -> {
                        MemorySegment.copy(bytes, 0, part, ValueLayout.JAVA_BYTE, 0, length);
                        return TerrainModelAbi.sbg_download_put(to, part, length) == GameAbi.SBG_OK;
                    });
                }
            }), arena));
        sbg_model_host.set_maker(s, TerrainModelAbi.sbg_model_maker_fn.pointer((user, out, why) -> answer(why, GameAbi.SBG_ERROR, () -> {
            host.maker(out.reinterpret(TerrainModelAbi.sbg_tile_maker.BYTES));
            return GameAbi.SBG_OK;
        }), arena));
        sbg_model_host.set_engine_file(s, file(host.engine(), arena));
        sbg_model_host.set_terrain_file(s, file(host.terrain(), arena));
        sbg_model_host.set_ram_mib(s, host.ramMiB());
        sbg_model_host.set_cpus(s, host.cpus());
        MemorySegment model = TerrainModelAbi.sbg_model_create(s);
        if (model.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        return model;
    }

    private static MemorySegment file(Path path, Arena arena) {
        return path == null ? MemorySegment.NULL : arena.allocateFrom(path.toString());
    }

    private static void say(MemorySegment out, String text) {
        try (Scratch s = Scratch.open()) {
            MemorySegment utf8 = s.of(text);
            GameAbi.sbg_bytes_put(out, utf8, Scratch.length(utf8));
        }
    }

    interface Question {
        int ask() throws IOException;
    }

    /** Nothing may be thrown into the native code: {@code otherwise}, and the reason in {@code why}. */
    private static int answer(MemorySegment why, int otherwise, Question question) {
        try {
            return question.ask();
        } catch (Throwable t) {
            say(why, String.valueOf(t.getMessage()));
            return otherwise;
        }
    }

    /** This process. */
    final class Here implements ModelHost {

        static final MemorySegment MODEL = create(new Here(), Arena.global());

        @Override
        public Ran run(List<String> command, int seconds) throws IOException {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            try {
                if (process.waitFor(seconds, TimeUnit.SECONDS)) return new Ran(process.exitValue(), text);
                process.destroyForcibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }

        @Override
        public int download(String url, int connectSeconds, int seconds, Sink to) throws IOException {
            try (HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(connectSeconds)).build()) {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(seconds)).GET().build();
                HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body()) {
                    byte[] part = new byte[1 << 16];
                    for (int n; response.statusCode() == 200 && (n = in.read(part)) > 0; ) {
                        if (!to.put(part, n)) break;
                    }
                }
                return response.statusCode();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        }

        @Override
        public void maker(MemorySegment out) {
            if (terrain() == null) throw new IllegalStateException("libstonebreak_terrain not found");
            GameLibrary.check(TerrainModelAbi.sbg_tile_maker_of(TerrainAbi.API.address("sbtg_abi_version"), out));
        }

        @Override
        public Path engine() {
            return CendaKernels.libraryPath().orElse(null);
        }

        @Override
        public Path terrain() {
            return NativeLibraryLocator.locate(WorldgenLibraries.TERRAIN);
        }

        @Override
        public long ramMiB() {
            return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
                ? os.getTotalMemorySize() / (1024 * 1024) : -1;
        }

        @Override
        public int cpus() {
            return Runtime.getRuntime().availableProcessors();
        }
    }
}
