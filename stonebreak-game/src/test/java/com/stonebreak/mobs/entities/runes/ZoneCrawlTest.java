package com.stonebreak.mobs.entities.runes;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.function.IntUnaryOperator;

import static com.stonebreak.player.PlayerConstants.RUNE_ZONE_CRAWL_SPEED;
import static org.junit.jupiter.api.Assertions.*;

/** A held area crawls along the ground toward where its caster looks. */
class ZoneCrawlTest {

    /** Ground whose top is {@code height(block x)}. */
    private static LightOrbFollow.Solid ground(IntUnaryOperator height) {
        return (x, y, z) -> y < height.applyAsInt((int) Math.floor(x));
    }

    /** Crawls {@code seconds} from {@code at}, the caster looking at {@code target} from above. */
    private static Vector3d crawl(Vector3d at, Vector3d target, float seconds, LightOrbFollow.Solid solid) {
        Vector3d eye = new Vector3d(0.5, 80, 0.5);
        Vector3d d = new Vector3d(target).sub(eye).normalize();
        for (float t = 0; t < seconds - 1e-4f; t += 0.05f) {
            ZoneCrawl.step(0.05, at, eye, new Vector3f((float) d.x, (float) d.y, (float) d.z), solid);
        }
        return at;
    }

    private static Vector3d rest(double x) {
        return new Vector3d(x, 64 + ZoneCrawl.HOVER, 0.5);
    }

    @Test
    void crawlsAtItsSpeedAndStopsWhereTheCasterPoints() {
        Vector3d at = crawl(rest(0.5), new Vector3d(6.5, 64, 0.5), 1f, ground(x -> 64));
        assertEquals(0.5 + RUNE_ZONE_CRAWL_SPEED, at.x, 0.05);
        crawl(at, new Vector3d(6.5, 64, 0.5), 10f, ground(x -> 64));
        assertEquals(6.5, at.x, 0.3);
        assertEquals(64 + ZoneCrawl.HOVER, at.y, 1e-6);
    }

    @Test
    void climbsAStepButNotAWall() {
        assertEquals(65 + ZoneCrawl.HOVER,
                crawl(rest(0.5), new Vector3d(6.5, 65, 0.5), 10f, ground(x -> x >= 3 ? 65 : 64)).y, 1e-6);
        Vector3d stopped = crawl(rest(0.5), new Vector3d(6.5, 66, 0.5), 10f, ground(x -> x >= 3 ? 66 : 64));
        assertTrue(stopped.x < 3);
        assertEquals(64 + ZoneCrawl.HOVER, stopped.y, 1e-6);
    }

    @Test
    void goesDownASlopeButStopsAtALedge() {
        assertEquals(61 + ZoneCrawl.HOVER,
                crawl(rest(0.5), new Vector3d(6.5, 61, 0.5), 10f, ground(x -> x >= 3 ? 61 : 64)).y, 1e-6);
        assertTrue(crawl(rest(0.5), new Vector3d(6.5, 58, 0.5), 10f, ground(x -> x >= 3 ? 58 : 64)).x < 3);
    }

    @Test
    void sinksToTheGroundBeforeItCrawls() {
        Vector3d at = crawl(new Vector3d(0.5, 70, 0.5), new Vector3d(6.5, 64, 0.5), 0.5f, ground(x -> 64));
        assertEquals(0.5, at.x, 1e-9, "nothing to crawl on yet");
        assertTrue(at.y < 70 && at.y > 64);
        crawl(at, new Vector3d(6.5, 64, 0.5), 2f, ground(x -> 64));
        assertEquals(64 + ZoneCrawl.HOVER, at.y, 1e-6);
        assertTrue(at.x > 1);
    }
}
