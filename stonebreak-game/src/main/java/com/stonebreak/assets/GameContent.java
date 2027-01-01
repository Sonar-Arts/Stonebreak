package com.stonebreak.assets;

import com.openmason.engine.assets.AssetException;
import com.openmason.engine.assets.AssetLoad;
import com.openmason.engine.assets.AssetRegistry;
import com.openmason.engine.assets.AssetSource;
import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.format.container.AssetFile;
import com.stonebreak.abi.ContentAbi;
import com.stonebreak.abi.ContentAbi.sbg_host;
import com.stonebreak.abi.ContentAbi.sbg_sbo;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.gameplay.SboGameplayCodec;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

/**
 * The game's blocks and items, which libstonebreak loads ({@code stonebreak/content.h}, #479): their files as assets of the registry
 * {@link GameAssets} runs, and the tables made of them. This class lends it the resources, passes on the registry's jobs and events, and
 * shows its files to Java as {@link SBOParseResult}s.
 *
 * <p>A test that needs content of its own makes one over its own registry, which it ends with; the game has {@link #get}.
 */
public final class GameContent {

    /** Holds the game's own; loaded with the first use, which may be in the middle of {@code BlockType}'s start. */
    private static final class Game {
        static final GameContent CONTENT = new GameContent(GameAssets.REGISTRY, GameAssets.SOURCE, true);
    }

    private static volatile boolean started;

    /** What the native side calls lives as long as the process, and so does what it holds on to. */
    private final Arena arena = Arena.ofShared();
    private final AssetRegistry registry;
    private final AssetSource source;
    private final MemorySegment content;
    /** By address; a file the running game no longer uses stays as it is. */
    private final Map<Long, SBOParseResult> views = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    /** Before the first asset of {@code registry} is asked for. */
    GameContent(AssetRegistry registry, AssetSource source) {
        this(registry, source, false);
    }

    /** @param forGood stay after the registry: at the game's end others still hold blocks and items */
    private GameContent(AssetRegistry registry, AssetSource source, boolean forGood) {
        ContentAbi.API.require();
        this.registry = registry;
        this.source = source;
        MemorySegment host = sbg_host.allocate(arena);
        sbg_host.set_user(host, MemorySegment.NULL);
        sbg_host.set_read(host, ContentAbi.sbg_read_fn.pointer((user, path, to) -> answer(to, () -> read(NativeApi.text(path))), arena));
        sbg_host.set_list(host, ContentAbi.sbg_list_fn.pointer(
            (user, folder, suffix, to) -> answer(to, () -> list(NativeApi.text(folder), NativeApi.text(suffix))), arena));
        sbg_host.set_run(host, ContentAbi.sbg_run_fn.pointer((user, job) -> runJava(job), arena));
        content = ContentAbi.sbg_content_create(registry.handle(), host);
        if (content.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        Figures.lend(content);
        registry.share(new AssetRegistry.OtherHost() {
            @Override
            public void run(MemorySegment job) {
                GameLibrary.check(ContentAbi.sbg_content_run(content, job));
            }

            @Override
            public void handle(MemorySegment event) {
                GameLibrary.check(ContentAbi.sbg_content_handle(content, event));
            }

            @Override
            public void close() {
                if (forGood) return;
                views.clear();
                ContentAbi.sbg_content_destroy(content);
            }
        });
        GameLibrary.check(ContentAbi.sbg_content_start(content)); // not before: a worker would find nobody for the jobs
    }

    public static GameContent get() {
        started = true;
        return Game.CONTENT;
    }

    static boolean started() {
        return started;
    }

    /** {@code sbg_content*} of the game, with its tables made: for the bindings of what is computed from them. */
    public static MemorySegment handle() {
        return get().loaded();
    }

    /** The same while it may still be loading: for {@link Figures}. */
    MemorySegment content() {
        return content;
    }

    /** @throws IllegalStateException when a file that the game names itself is missing */
    MemorySegment loaded() {
        if (!loaded) {
            GameLibrary.check(ContentAbi.sbg_content_load(content));
            loaded = true;
        }
        return content;
    }

    // ── what the native side asks ───────────────────────────────────────────

    @FunctionalInterface
    private interface Answer {
        byte[] get() throws IOException;
    }

    /** Nothing may be thrown into the native code. */
    private static int answer(MemorySegment to, Answer answer) {
        byte[] bytes;
        int result = 1;
        try {
            bytes = answer.get();
            if (bytes == null) return 0;
        } catch (Throwable t) {
            result = GameAbi.SBG_ERROR;
            bytes = String.valueOf(t.getMessage()).getBytes(StandardCharsets.UTF_8);
        }
        try (Arena once = Arena.ofConfined()) {
            GameAbi.sbg_bytes_put(to, once.allocateFrom(ValueLayout.JAVA_BYTE, bytes), bytes.length);
        }
        return result;
    }

    private byte[] read(String path) throws IOException {
        try (InputStream in = source.open(path)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private byte[] list(String folder, String suffix) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String path : source.list(folder, suffix)) {
            out.write(path.getBytes(StandardCharsets.UTF_8));
            out.write(0);
        }
        return out.toByteArray();
    }

    private void runJava(MemorySegment job) {
        try {
            registry.run(job);
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(GameContent.class).error("An asset libstonebreak asked for did not load", t);
        }
    }

    // ── files ───────────────────────────────────────────────────────────────

    /** The blocks' files as they count now, in the order of their names. */
    public List<SBOParseResult> blocks() {
        return files(ContentAbi.SBG_BLOCKS);
    }

    public List<SBOParseResult> items() {
        return files(ContentAbi.SBG_ITEMS);
    }

    private List<SBOParseResult> files(int kind) {
        MemorySegment c = loaded();
        try (Arena once = Arena.ofConfined()) {
            MemorySegment at = once.allocate(ValueLayout.ADDRESS);
            int count = GameLibrary.check(ContentAbi.sbg_content_files(c, kind, at));
            MemorySegment files = at.get(ValueLayout.ADDRESS, 0).reinterpret(ValueLayout.ADDRESS.byteSize() * count);
            return IntStream.range(0, count).mapToObj(i -> view(files.getAtIndex(ValueLayout.ADDRESS, i))).toList();
        }
    }

    /** The same object for the same file. */
    private SBOParseResult view(MemorySegment sbo) {
        return views.computeIfAbsent(sbo.address(), a -> {
            ContentAbi.sbg_sbo_keep(sbo);
            return take(sbo);
        });
    }

    /** A view of a file the caller has kept; it is dropped with the view. */
    public static SBOParseResult take(MemorySegment kept) {
        MemorySegment sbo = kept.reinterpret(sbg_sbo.BYTES);
        MemorySegment data = sbg_sbo.get_gameplay(sbo);
        SboGameplay gameplay = data.equals(MemorySegment.NULL) ? SboGameplay.NONE : SboGameplayCodec.of(data);
        long address = sbo.address();
        return SBOParseResult.of(AssetFile.of(sbg_sbo.get_file(sbo), () -> ContentAbi.sbg_sbo_drop(MemorySegment.ofAddress(address))), gameplay);
    }

    /**
     * An {@code .sbo} that an asset of Java's is made from: it loads again when the file changes, together with everything else that is.
     *
     * @throws AssetException when it failed to load
     */
    public SBOParseResult require(AssetLoad load, String path) throws AssetException {
        AssetRegistry.Required required = load.require(ContentAbi.sbg_content_sbo_type(content), path);
        MemorySegment sbo = ContentAbi.sbg_content_sbo(content, required.asset(), required.staged() ? 1 : 0);
        if (sbo.equals(MemorySegment.NULL)) throw new IllegalStateException(path + " has no value: " + GameLibrary.error());
        return take(sbo);
    }

    // ── hot reload ──────────────────────────────────────────────────────────

    /** Whether a block's or item's file was reloaded since the last {@link #take()}. */
    public boolean changed() {
        return ContentAbi.sbg_content_changed(content) != 0;
    }

    /** Takes the reloaded files as far as a running game can; the log says what waits for the next start. */
    public void take() {
        GameLibrary.check(ContentAbi.sbg_content_take(content));
    }
}
