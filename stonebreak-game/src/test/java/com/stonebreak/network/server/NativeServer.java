package com.stonebreak.network.server;

import org.junit.jupiter.api.Assumptions;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The native server as whoever runs it has it: a program with a folder, a console and a port. Tests that need it are skipped where it is not built
 * ({@code native/build/release/src/server/}, or what {@code -Dstonebreak.server.path} names).
 */
public final class NativeServer implements RunningServer {

    public static final String PATH_PROPERTY = "stonebreak.server.path";

    private static final Duration START = Duration.ofSeconds(60);
    private static final Duration ANSWER = Duration.ofSeconds(15);
    private static final Duration STOP = Duration.ofSeconds(30);
    /** "2027-01-01 19:12:01 INFO  what it says". */
    private static final Pattern LINE = Pattern.compile("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d ([A-Z]+) +(.*)");
    private static final Pattern TICKS = Pattern.compile("\\((\\d+) ticks\\)");

    private final Process process;
    private final Path folder;
    private final List<String> said = new ArrayList<>();
    private final Thread reader;
    private final int port;

    private NativeServer(Process process, Path folder) throws InterruptedException {
        this.process = process;
        this.folder = folder;
        reader = new Thread(this::read, "Native-Server-Output");
        reader.setDaemon(true);
        reader.start();
        String listening = "Listening on port ";
        String line;
        try {
            line = awaitLine(0, l -> text(l).startsWith(listening), START);
        } catch (AssertionError e) {
            process.destroyForcibly();
            throw e;
        }
        port = Integer.parseInt(text(line).substring(listening.length()).trim());
    }

    /** The program, or the test is skipped. */
    public static Path program() {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        String given = System.getProperty(PATH_PROPERTY);
        Path program = given != null ? Path.of(given)
                : inModule("native/build/release/src/server").resolve("stonebreak-server" + (windows ? ".exe" : ""));
        Assumptions.assumeTrue(Files.isRegularFile(program), () -> "the native server is not built: " + program.toAbsolutePath());
        return program.toAbsolutePath();
    }

    /** Tests run in the module's folder or in the repository's. */
    private static Path inModule(String path) {
        Path here = Path.of(path);
        return Files.exists(here) ? here : Path.of("stonebreak-game").resolve(path);
    }

    /** Starts it on {@code home}, where an earlier one may have left the world. */
    public static NativeServer boot(Path home, String world, Limits limits, String... more) throws IOException, InterruptedException {
        Path program = program();
        List<String> command = new ArrayList<>(List.of(program.toString(), "--data", home.toString(), "--world", world, "--port", "0",
                "--address", "127.0.0.1", "--seed", Long.toString(SEED), "--resources", inModule("src/main/resources").toAbsolutePath().toString()));
        Path worldgen = worldgen(program);
        if (worldgen != null) command.addAll(List.of("--worldgen", worldgen.toString()));
        if (limits.admissionMillis() > 0) command.addAll(List.of("--hello-ms", Long.toString(limits.admissionMillis())));
        if (limits.outboundBytes() > 0) command.addAll(List.of("--outbound-kib", Long.toString(limits.outboundBytes() >> 10)));
        if (limits.silenceSeconds() > 0) command.addAll(List.of("--silence", Long.toString(limits.silenceSeconds())));
        if (limits.keepaliveTicks() > 0) command.addAll(List.of("--keepalive-ticks", Integer.toString(limits.keepaliveTicks())));
        command.addAll(List.of(more));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        Runtime.getRuntime().addShutdownHook(new Thread(process::destroyForcibly)); // it does not outlive a test that was cut off
        return new NativeServer(process, home.resolve("worlds").resolve(world));
    }

    public static NativeServer boot(Path home, String world) throws IOException, InterruptedException {
        return boot(home, world, Limits.USUAL);
    }

    /** The land's generator: beside the program, or where its build put it. */
    private static Path worldgen(Path program) throws IOException {
        Path build = program.getParent();
        try (Stream<Path> beside = Files.list(build)) {
            if (beside.anyMatch(NativeServer::isWorldgen)) return null; // it finds that one itself
        }
        for (int up = 0; up < 2 && build.getParent() != null; up++) build = build.getParent();
        try (Stream<Path> all = Files.walk(build, 3)) {
            return all.filter(NativeServer::isWorldgen).findFirst().orElse(null);
        }
    }

    private static boolean isWorldgen(Path file) {
        return file.getFileName().toString().matches("(lib)?stonebreak_worldgen\\.(so|dylib|dll)");
    }

    private void read() {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                synchronized (said) {
                    said.add(line);
                    said.notifyAll();
                }
            }
        } catch (IOException e) {
            // it has ended
        }
    }

    private static String text(String line) {
        Matcher m = LINE.matcher(line);
        return m.matches() ? m.group(2) : line;
    }

    /** The first line from {@code from} on that fits. */
    private String awaitLine(int from, Predicate<String> fits, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (said) {
            for (int at = from; ; ) {
                for (; at < said.size(); at++) {
                    if (fits.test(said.get(at))) return said.get(at);
                }
                long left = (deadline - System.nanoTime()) / 1_000_000;
                if (left <= 0 || (!process.isAlive() && !reader.isAlive())) {
                    throw new AssertionError("the server did not say it; its last words:\n"
                            + String.join("\n", said.subList(Math.max(0, said.size() - 30), said.size())));
                }
                said.wait(Math.min(left, 200));
            }
        }
    }

    /** Everything it said so far, without date and level. */
    public List<String> said() {
        synchronized (said) {
            return said.stream().map(NativeServer::text).toList();
        }
    }

    /** Types a line. */
    public void type(String line) throws IOException {
        OutputStream in = process.getOutputStream();
        in.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        in.flush();
    }

    /** Types a line and waits for what it says to that. */
    public String ask(String line, Predicate<String> answer) throws IOException, InterruptedException {
        int from;
        synchronized (said) {
            from = said.size();
        }
        type(line);
        return text(awaitLine(from, l -> answer.test(text(l)), ANSWER));
    }

    /** What {@code list} says of each who is there, by his name. */
    private synchronized List<String> list() throws IOException, InterruptedException {
        int from;
        synchronized (said) {
            from = said.size();
        }
        type("list");
        Pattern head = Pattern.compile("(\\d+) players?:");
        String first = text(awaitLine(from, l -> text(l).equals("Nobody is here.") || head.matcher(text(l)).matches(), ANSWER));
        Matcher m = head.matcher(first);
        if (!m.matches()) return List.of();
        int many = Integer.parseInt(m.group(1));
        Pattern one = Pattern.compile("\\S.*  (at .* health .* ms|is making a character)");
        List<String> out = new ArrayList<>();
        long deadline = System.nanoTime() + ANSWER.toNanos();
        synchronized (said) {
            while (true) {
                out.clear();
                for (int i = from; i < said.size() && out.size() < many; i++) {
                    if (one.matcher(text(said.get(i))).matches()) out.add(text(said.get(i)));
                }
                if (out.size() == many) return out;
                if (System.nanoTime() > deadline) throw new AssertionError("list named " + out.size() + " of " + many);
                said.wait(200);
            }
        }
    }

    private static String nameIn(String line) {
        return line.substring(0, line.lastIndexOf("  "));
    }

    @Override
    public int port() {
        return port;
    }

    @Override
    public List<String> roster() throws Exception {
        return list().stream().map(NativeServer::nameIn).toList();
    }

    @Override
    public List<String> players() throws Exception {
        return list().stream().filter(l -> !l.endsWith("is making a character")).map(NativeServer::nameIn).toList();
    }

    @Override
    public String failure() {
        synchronized (said) {
            if (!process.isAlive()) return "it has ended with " + process.exitValue();
            return said.stream().filter(l -> {
                Matcher m = LINE.matcher(l);
                return m.matches() && m.group(1).equals("ERROR");
            }).findFirst().orElse(null);
        }
    }

    @Override
    public void say(String line, int times) throws IOException {
        OutputStream in = process.getOutputStream();
        in.write(("say " + line + "\n").repeat(times).getBytes(StandardCharsets.UTF_8));
        in.flush();
    }

    @Override
    public void give(String name, String item, int count) throws Exception {
        String answer = ask("give " + name + " " + item + " " + count, l -> l.startsWith(name + ": ") || l.startsWith("Nobody"));
        if (!answer.contains("Gave " + count + "x")) throw new AssertionError(answer);
    }

    @Override
    public void setTime(long ticks) throws Exception {
        ask("time " + ticks, l -> TICKS.matcher(l).find());
    }

    @Override
    public long time() throws Exception {
        Matcher m = TICKS.matcher(ask("time", l -> TICKS.matcher(l).find()));
        if (!m.find()) throw new AssertionError();
        return Long.parseLong(m.group(1));
    }

    @Override
    public Path folder() {
        return folder;
    }

    /** What is in its memory goes to the disk, while it runs on. */
    public void save() throws IOException, InterruptedException {
        ask("save", "Saving."::equals);
    }

    /** As the system ends a program (SIGTERM). */
    public int endBySignal() throws InterruptedException {
        process.toHandle().destroy();
        return ended();
    }

    /** {@code stop}, by somebody whose console stays open. */
    public int endByCommand() throws IOException, InterruptedException {
        type("stop");
        return ended();
    }

    /** As a power cut does: nothing is saved. */
    public void kill() throws InterruptedException {
        process.destroyForcibly();
        ended();
    }

    private int ended() throws InterruptedException {
        if (!process.waitFor(STOP.toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("the server did not end; its last words:\n" + String.join("\n", said()));
        }
        reader.join(5_000);
        return process.exitValue();
    }

    @Override
    public void close() throws InterruptedException {
        if (!process.isAlive()) return;
        try {
            type("stop");
        } catch (IOException e) {
            // it is ending already
        }
        int code = ended();
        if (code != 0) throw new AssertionError("the server ended with " + code + ":\n" + String.join("\n", said()));
    }
}
