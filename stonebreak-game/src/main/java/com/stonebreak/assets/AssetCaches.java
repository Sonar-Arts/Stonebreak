package com.stonebreak.assets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What the game computed from assets and keeps: a class with such a cache registers how to forget it where the cache is
 * declared, so a reload ({@link HotReload}) drops all of them without a list of them anywhere. A class nobody loaded
 * has nothing to forget and is not registered.
 */
public final class AssetCaches {

    /** What a cache was computed from. */
    public enum From {
        /** Block and item SBOs. */
        SBO,
        /** Entity models. */
        MODELS
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(AssetCaches.class);
    private static final Map<From, List<Runnable>> DROPS = new EnumMap<>(From.class);

    static {
        for (From f : From.values()) DROPS.put(f, new CopyOnWriteArrayList<>());
    }

    private AssetCaches() {
    }

    /** Runs {@code drop} whenever assets of {@code from} were replaced. It may run while other threads read. */
    public static void onReload(From from, Runnable drop) {
        DROPS.get(from).add(drop);
    }

    /** Forgets everything computed from {@code from}. */
    public static void drop(From from) {
        for (Runnable drop : DROPS.get(from)) {
            try {
                drop.run();
            } catch (RuntimeException e) {
                LOGGER.error("A cache computed from {} could not be dropped", from, e);
            }
        }
    }
}
