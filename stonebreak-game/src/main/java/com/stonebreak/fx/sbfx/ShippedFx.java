package com.stonebreak.fx.sbfx;

import com.openmason.engine.rendering.particles.FxSystem;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.fx.FxLibrary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Loads every shipped {@code sbfx/*.sbfx} (Stonebreak#435) into the game's {@link FxLibrary} at start-up, like the
 * SBO and SBE registries do for their folders. A file that fails to load is logged and skipped (with its reason);
 * the rest still load. {@link #library()} is what the FX runtime and the asset bindings resolve against.
 */
public final class ShippedFx {

    private static final Logger logger = LoggerFactory.getLogger(ShippedFx.class);

    /** Resource folder the Open Mason plugin deploys SBFX files into. */
    public static final String RESOURCE_FOLDER = "sbfx";

    private static volatile FxLibrary library = FxLibrary.EMPTY;

    private ShippedFx() {
    }

    /** The loaded library ({@link FxLibrary#EMPTY} until {@link #scanAndLoad()} ran). */
    public static FxLibrary library() {
        return library;
    }

    /** Replaces the library (tests, or a reload). */
    public static void install(FxLibrary next) {
        library = next == null ? FxLibrary.EMPTY : next;
    }

    /** Discovers and loads every shipped SBFX; returns the new library (also installed). */
    public static synchronized FxLibrary scanAndLoad() {
        install(GameAssets.fx());
        logger.info("Shipped FX: {} system(s) loaded from {}/", library.size(), RESOURCE_FOLDER);
        return library;
    }

    /** Systems loaded and per-file failures ("name: reason"). */
    public record LoadResult(List<FxSystem> systems, List<String> failures) {
    }

    /** Loads the given resource paths ({@code /sbfx/SB_Name.sbfx}); never throws for one bad file. */
    public static LoadResult load(List<String> resourcePaths) {
        List<FxSystem> systems = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        for (String path : resourcePaths) {
            try (InputStream in = GameAssets.open(path)) {
                if (in == null) {
                    failures.add(path + ": resource not found");
                    continue;
                }
                systems.add(Sbfx.read(in));
            } catch (IOException | RuntimeException e) {
                failures.add(path + ": " + e.getMessage());
            }
        }
        return new LoadResult(Collections.unmodifiableList(systems), Collections.unmodifiableList(failures));
    }

    /** Resource paths of every shipped {@code .sbfx}, sorted by file name. */
    public static List<String> discover() {
        try {
            return GameAssets.list("/" + RESOURCE_FOLDER, Sbfx.FILE_EXTENSION);
        } catch (IOException e) {
            logger.error("Error discovering SBFX files", e);
            return List.of();
        }
    }
}
