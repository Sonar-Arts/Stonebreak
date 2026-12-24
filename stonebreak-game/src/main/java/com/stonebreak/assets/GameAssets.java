package com.stonebreak.assets;

import com.openmason.engine.assets.Asset;
import com.openmason.engine.assets.AssetException;
import com.openmason.engine.assets.AssetLoad;
import com.openmason.engine.assets.AssetRegistry;
import com.openmason.engine.assets.AssetSource;
import com.openmason.engine.assets.AssetType;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.format.sbui.SbuiArchive;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.fx.FxLibrary;
import com.stonebreak.fx.sbfx.SbfxCodec;
import com.stonebreak.fx.sbfx.SbfxDocument;
import com.stonebreak.ui.runtime.GameUiDocuments;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The game's assets in the engine's {@link AssetRegistry} (OpenMason#133): which types there are, how each is decoded
 * and which folders are catalogs. The engine shares, loads in the background and tracks what each was made from; the
 * familiar entry points ({@code SbeEntityRegistry}, {@code ShippedFx}, {@code BlockRegistry}, {@code ItemRegistry},
 * {@code GameSbeAssets}, {@code GameUiDocuments.readScreen}) read their values from here.
 *
 * <p>What the game asks for stays loaded until it exits: its assets are few and used everywhere.
 *
 * <p><b>Loaders decode formats and nothing else.</b> They run on worker threads while the main thread may be inside a
 * class initialiser that waits for them ({@code BlockType} waits for the block catalog), so a loader that touched
 * {@code BlockType} would never return.
 */
public final class GameAssets {

    private static final Logger LOGGER = LoggerFactory.getLogger(GameAssets.class);

    /** Catalog ids: the folders whose files each holds. */
    private static final String BLOCK_FOLDER = "/sbo/blocks", ITEM_FOLDER = "/sbo/items", FX_FOLDER = "/sbfx",
        ENTITIES = "entities";
    /** Creatures, and vehicles (the dinghy). */
    private static final List<String> ENTITY_FOLDERS = List.of("/sbe/Mobs", "/sbe/Vehicles");

    /** This module's resources (JPMS: only code in this module can open them). */
    private static final AssetSource PACKAGED = AssetSource.resources(
        GameAssets.class::getResourceAsStream, GameAssets.class.getClassLoader()::getResource);
    private static volatile AssetSource source = PACKAGED;
    private static volatile boolean hotReload;

    static final AssetRegistry REGISTRY = new AssetRegistry(new AssetSource() {
        @Override
        public InputStream open(String path) throws IOException {
            return source.open(path);
        }

        @Override
        public List<String> list(String folder, String suffix) throws IOException {
            return source.list(folder, suffix);
        }
    }, Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4));

    /** An entity or attachable model ({@code .sbe}, {@code .sbo}, {@code .omo}), by path. */
    static final AssetType<EntityAsset> MODELS = REGISTRY.type("model", load -> {
        try (InputStream in = open(load)) {
            return EntityModelLoader.build(EntityModelLoader.importSource(load.id(), in));
        }
    });
    /** Every creature and vehicle by SBE object id. */
    static final AssetType<Map<String, EntityAsset>> ENTITY_CATALOG = REGISTRY.type("entity catalog", load -> {
        Map<String, EntityAsset> byId = new LinkedHashMap<>();
        for (String folder : ENTITY_FOLDERS) {
            for (EntityAsset asset : each(load, MODELS, folder, ".sbe")) byId.put(asset.objectId(), asset);
        }
        return Collections.unmodifiableMap(byId);
    });

    /** An SBO block or item, by path. */
    static final AssetType<SBOParseResult> SBOS = REGISTRY.type("sbo", load -> {
        try (InputStream in = open(load)) {
            return new SBOParser().parse(in, load.id());
        }
    });
    /** Every SBO of a folder, by file name. */
    static final AssetType<List<SBOParseResult>> SBO_CATALOG =
        REGISTRY.type("sbo catalog", load -> each(load, SBOS, load.id(), ".sbo"));

    /** An FX document, by path. */
    static final AssetType<SbfxDocument> FX = REGISTRY.type("fx", load -> {
        try (InputStream in = open(load)) {
            return SbfxCodec.read(in);
        }
    });
    static final AssetType<FxLibrary> FX_CATALOG = REGISTRY.type("fx library",
        load -> new FxLibrary(each(load, FX, load.id(), SbfxCodec.FILE_EXTENSION)));

    /** A UI screen imported for the runtime, by screen id; made from its document and everything that uses. */
    static final AssetType<SbuiArchive> SCREENS = REGISTRY.type("ui screen",
        load -> GameUiDocuments.importScreen(load.id(), load::open));

    /** The bytes of a file something else decodes, by path; only used while hot reload is on. */
    static final AssetType<byte[]> FILES = REGISTRY.type("file", load -> load.read(load.id()));

    /** One reference per asset the game asked for, held until exit. */
    private static final Map<AssetType<?>, Map<String, Asset<?>>> HELD = new ConcurrentHashMap<>();

    private GameAssets() {
    }

    private static InputStream open(AssetLoad load) throws IOException {
        InputStream in = load.open(load.id());
        if (in == null) throw new FileNotFoundException("game resource not found: " + load.id());
        return in;
    }

    /** The assets of a folder in file-name order; one that does not load is left out (the registry logged why). */
    private static <T> List<T> each(AssetLoad load, AssetType<T> type, String folder, String suffix) throws IOException {
        List<String> files = load.list(folder, suffix);
        load.prepare(type, files);
        List<T> out = new ArrayList<>(files.size());
        for (String file : files) {
            try {
                out.add(load.require(type, file));
            } catch (AssetException e) {
                LOGGER.error("{} left out of {}: {}", file, folder, e.getMessage());
            }
        }
        return Collections.unmodifiableList(out);
    }

    @SuppressWarnings("unchecked")
    static <T> Asset<T> hold(AssetType<T> type, String id) {
        return (Asset<T>) HELD.computeIfAbsent(type, t -> new ConcurrentHashMap<>())
            .computeIfAbsent(id, i -> REGISTRY.acquire(type, i));
    }

    // ── what the game reads ─────────────────────────────────────────────────

    /** Begins loading the catalogs in the background, so that start-up finds them ready. */
    public static void preload() {
        hold(SBO_CATALOG, BLOCK_FOLDER);
        hold(SBO_CATALOG, ITEM_FOLDER);
        hold(ENTITY_CATALOG, ENTITIES);
        hold(FX_CATALOG, FX_FOLDER);
    }

    /** The model at {@code path}. @throws IllegalStateException when it is missing or does not decode */
    public static EntityAsset model(String path) {
        return hold(MODELS, path).get();
    }

    public static Map<String, EntityAsset> entities() {
        return hold(ENTITY_CATALOG, ENTITIES).get();
    }

    public static Collection<SBOParseResult> blocks() {
        return hold(SBO_CATALOG, BLOCK_FOLDER).get();
    }

    public static Collection<SBOParseResult> items() {
        return hold(SBO_CATALOG, ITEM_FOLDER).get();
    }

    public static FxLibrary fx() {
        return hold(FX_CATALOG, FX_FOLDER).get();
    }

    /** The shipped UI screen {@code id}. @throws IOException why it could not be imported */
    public static SbuiArchive screen(String id) throws IOException {
        try {
            return hold(SCREENS, id).get();
        } catch (IllegalStateException e) {
            if (e.getCause() instanceof IOException io) throw io;
            throw e;
        }
    }

    /** Opens a game resource, or returns null; from the source tree first while hot reload is on. */
    public static InputStream open(String path) throws IOException {
        return source.open(path);
    }

    /** The game resources directly in {@code folder} whose names end with {@code suffix}, sorted. */
    public static List<String> list(String folder, String suffix) throws IOException {
        return source.list(folder, suffix);
    }

    /**
     * {@link #open} for a file whose user can take a new version ({@link HotReload}): while hot reload is on, a change
     * of it is reported there.
     */
    public static InputStream openWatched(String path) throws IOException {
        if (!hotReload) return open(path);
        try {
            return new ByteArrayInputStream(hold(FILES, path).get());
        } catch (IllegalStateException e) {
            if (e.getCause() instanceof FileNotFoundException) return null;
            throw new IOException(path, e);
        }
    }

    // ── hot reload ──────────────────────────────────────────────────────────

    static boolean isHotReloading() {
        return hotReload;
    }

    /** Reads {@code resources} (the source tree) in front of the packaged copies from now on, and watches it. */
    static void startHotReload(Path resources, int intervalMillis) {
        if (!HELD.isEmpty()) throw new IllegalStateException("hot reload must start before the first asset is used");
        source = AssetSource.overlay(resources, PACKAGED);
        REGISTRY.watch(resources, "/", intervalMillis);
        hotReload = true;
    }

    /** Stops loading and watching; values already handed out stay usable. */
    public static void close() {
        REGISTRY.close();
    }
}
