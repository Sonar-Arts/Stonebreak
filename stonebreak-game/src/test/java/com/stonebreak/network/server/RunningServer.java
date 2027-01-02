package com.stonebreak.network.server;

import java.nio.file.Path;
import java.util.List;

/**
 * A server that {@link HarnessClient}s play on over TCP: the Java one in this JVM ({@link ServerHarness}) or the native program ({@link NativeServer}).
 * Only what can be asked of either, so that one test holds both to the same behaviour.
 */
public interface RunningServer extends AutoCloseable {

    /** What a server is started with; what a test says nothing of is as it usually is. */
    record Limits(long admissionMillis, long outboundBytes, long silenceSeconds, int keepaliveTicks) {
        public static final Limits USUAL = new Limits(0, 0, 0, 0);

        public Limits admission(long millis) { return new Limits(millis, outboundBytes, silenceSeconds, keepaliveTicks); }
        public Limits outbound(long bytes) { return new Limits(admissionMillis, bytes, silenceSeconds, keepaliveTicks); }
        public Limits silence(long seconds, int ticks) { return new Limits(admissionMillis, outboundBytes, seconds, ticks); }
    }

    /** Starts one: the Java server or the native one. */
    @FunctionalInterface
    interface Boot {
        RunningServer boot(Path home, String world, Limits limits) throws Exception;
    }

    /** The seed of every world these tests make. */
    long SEED = 347L;

    int port();

    /** Who is connected and past the handshake, also those who are making a character. */
    List<String> roster() throws Exception;

    /** Who is in the world. */
    List<String> players() throws Exception;

    default boolean has(String name) {
        try {
            return roster().contains(name);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** What went wrong in the server by itself, or null. */
    String failure();

    /** {@code times} lines of chat to everybody. */
    void say(String line, int times) throws Exception;

    /** Puts something ({@code stonebreak:stick}) into somebody's inventory; he is told. */
    void give(String name, String item, int count) throws Exception;

    void setTime(long ticks) throws Exception;

    long time() throws Exception;

    /** The world's folder. */
    Path folder();

    /** Ends it in an orderly way: everything is saved. */
    @Override
    void close() throws InterruptedException;
}
