package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.diffusion.DiffusionTileCache;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * An idle pipeline gives its memory back: after {@code stonebreak.terrain.idleTrimSeconds} the unused pooled blocks,
 * after {@code stonebreak.terrain.idleReleaseSeconds} every cached window; tiles still build afterwards (that they are
 * identical is {@link TerrainCacheParityLiveTest}'s release-between-tiles run). Opt-in
 * with short timers: {@code -Dstonebreak.terrain.idle.live=true -Dstonebreak.terrain.idleTrimSeconds=2
 * -Dstonebreak.terrain.idleReleaseSeconds=6}.
 */
@RequiresDaedalus
class NativeTerrainIdleLiveTest {

    @Test
    void anIdlePipelineTrimsThenReleasesAndStillBuildsTiles() throws Exception {
        assumeTrue(Boolean.getBoolean("stonebreak.terrain.idle.live"), "opt-in: -Dstonebreak.terrain.idle.live=true");
        long trim = Long.getLong("stonebreak.terrain.idleTrimSeconds", 5), release = Long.getLong("stonebreak.terrain.idleReleaseSeconds", 120);
        assumeTrue(release <= 20, "run with short idle timers");
        TGMPipe pipe = TGMPipe.getInstance();
        pipe.ensureRunning();
        try {
            tile();
            System.out.println("busy:     " + memory(NativeModel.GAME.status()));
            Thread.sleep(TimeUnit.SECONDS.toMillis(trim + 2));
            String trimmed = NativeModel.GAME.status();
            System.out.println("trimmed:  " + memory(trimmed));
            assertEquals(0, value(trimmed, "pool_cached"), "unused pooled blocks handed back");
            assertTrue(value(trimmed, "host_cache_bytes") > 0, "cached windows kept by a trim");

            Thread.sleep(TimeUnit.SECONDS.toMillis(release));
            String released = NativeModel.GAME.status();
            System.out.println("released: " + memory(released));
            assertEquals(0, value(released, "host_cache_bytes"), "window caches released");
            assertEquals(1, value(released, "releases"));

            tile();   // builds after a release
            assertTrue(value(NativeModel.GAME.status(), "host_cache_bytes") > 0, "and the caches refill");
        } finally {
            pipe.shutdown();
        }
    }

    /** One that is never in the disk tile cache, so the engine builds it. */
    private static void tile() {
        long fresh = java.util.concurrent.ThreadLocalRandom.current().nextLong();
        try (DiffusionTileCache tiles = new DiffusionTileCache(fresh, 1, 0, TerrainScalePreset.ONE_TO_FOUR, ClimateLayout.DEFAULT)) {
            tiles.getTile(0, 0);
        }
    }

    private static long value(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\":(\\d+)").matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    private static String memory(String json) {
        StringBuilder b = new StringBuilder();
        for (String k : new String[] {"host_cache_bytes", "pool_cached", "pool_host_cached", "releases"}) {
            long v = value(json, k);
            b.append(k).append('=').append(k.equals("releases") ? v : v >> 20).append(' ');
        }
        return b.toString().strip();
    }
}
