package com.stonebreak.ui.startupIntro;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pre-rendered intro's timeline ({@link IntroVideo}) and its screen ({@link SonarArtsIntroScreen}) over a
 * stand-in film: frames decode only when the time reaches a new one, the intro hands off once at the end
 * or on a skip, runs on the wall clock (not the frame steps), and a missing film ends it at once.
 */
class IntroVideoTest {

    /** A 4x2 film at 24 fps whose frame i is filled with the byte i; records every decode call. */
    static final class FakeFrames implements IntroVideo.Frames {
        final double duration;
        final List<Double> asked = new ArrayList<>();
        int written;
        boolean closed;
        private int last = -1;

        FakeFrames(double duration) {
            this.duration = duration;
        }

        @Override
        public int width() {
            return 4;
        }

        @Override
        public int height() {
            return 2;
        }

        @Override
        public double duration() {
            return duration;
        }

        @Override
        public int frameAt(double seconds, byte[] dst) {
            asked.add(seconds);
            int n = (int) Math.round(duration * 24);
            int f = Math.max(0, Math.min(n - 1, (int) Math.floor(seconds * 24 + 1e-6)));
            if (f != last) {
                java.util.Arrays.fill(dst, 0, 4 * 2 * 4, (byte) f);
                written++;
                last = f;
            }
            return f;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    @Test
    void framesDecodeOnlyWhenTheTimeReachesANewOne() {
        FakeFrames film = new FakeFrames(1.0);
        IntroVideo v = new IntroVideo(film);
        assertFalse(v.hasFrame());
        assertEquals(4 * 2 * 4, v.pixels().length);

        v.seek(0.0);
        assertTrue(v.decode(), "the first frame always decodes");
        assertEquals(1, v.frameVersion());
        v.seek(0.02);
        assertFalse(v.decode(), "still frame 0 at 0.02 s");
        assertEquals(1, v.frameVersion());
        v.seek(0.5);
        assertTrue(v.decode());
        byte[] twelve = new byte[32];
        java.util.Arrays.fill(twelve, (byte) 12);
        assertArrayEquals(twelve, v.pixels(), "frame 12 shows at 0.5 s");
        assertEquals(2, v.frameVersion());
        assertEquals(2, film.written);
    }

    @Test
    void theIntroCompletesAtTheEndOfTheFilmAndClosesIt() {
        FakeFrames film = new FakeFrames(1.0);
        IntroVideo v = new IntroVideo(film);
        assertFalse(v.seek(0.99));
        assertEquals(IntroVideo.Phase.PLAYING, v.phase());
        assertTrue(v.seek(1.0));
        assertEquals(IntroVideo.Phase.COMPLETE, v.phase());
        v.complete();
        assertTrue(film.closed);
        int calls = film.asked.size();
        assertFalse(v.decode(), "a closed film decodes nothing");
        assertEquals(calls, film.asked.size());
        v.complete(); // idempotent
    }

    @Test
    void withoutAFilmTheIntroIsOverAtOnce() {
        IntroVideo v = new IntroVideo(null);
        assertTrue(v.seek(0));
        assertEquals(0, v.width());
        assertFalse(v.decode());
        assertFalse(v.hasFrame());
    }

    @Test
    void theScreenPlaysOnTheWallClockAndHandsOffOnceAtTheEnd() {
        AtomicLong now = new AtomicLong(5_000_000_000L);
        List<String> handOffs = new ArrayList<>();
        FakeFrames film = new FakeFrames(2.0);
        SonarArtsIntroScreen intro = new SonarArtsIntroScreen(new IntroVideo(film), now::get, () -> handOffs.add("next"));

        intro.update(0.016f); // starts the clock
        assertEquals(0.0, intro.video().time(), 1e-9);
        now.addAndGet(1_250_000_000L);
        intro.update(0.1f); // a clamped frame step: the film still follows the wall clock
        assertEquals(1.25, intro.video().time(), 1e-9);
        assertFalse(intro.isComplete());
        now.addAndGet(800_000_000L);
        intro.update(0.016f);
        assertTrue(intro.isComplete());
        assertEquals(List.of("next"), handOffs);
        assertTrue(film.closed);
        intro.update(0.016f);
        intro.skipToMainMenu();
        assertEquals(List.of("next"), handOffs, "hands off exactly once");
    }

    @Test
    void skippingHandsOffAtOnce() {
        List<String> handOffs = new ArrayList<>();
        FakeFrames film = new FakeFrames(17.0);
        SonarArtsIntroScreen intro = new SonarArtsIntroScreen(new IntroVideo(film), () -> 0L, () -> handOffs.add("next"));
        intro.update(0.016f);
        intro.skipToMainMenu();
        assertTrue(intro.isComplete());
        assertEquals(List.of("next"), handOffs);
        assertEquals(IntroVideo.Phase.COMPLETE, intro.video().phase());
        assertTrue(film.closed);
    }

    /** The shipped film through the engine's native decoder: 1080p, 17 s, and a picture mid-way (the logo is up). */
    @Test
    void theShippedFilmDecodes() {
        org.junit.jupiter.api.Assumptions.assumeTrue(com.openmason.engine.video.CendaVideo.isAvailable(),
            () -> "Cenda video not built: " + com.openmason.engine.video.CendaVideo.unavailableReason());
        IntroVideo.Frames frames = IntroVideo.openShipped();
        org.junit.jupiter.api.Assertions.assertNotNull(frames, "the shipped film opens");
        try (IntroVideo v = new IntroVideo(frames)) {
            assertEquals(1920, v.width());
            assertEquals(1080, v.height());
            assertEquals(17.0, v.duration(), 0.05);
            v.seek(10.0);
            assertTrue(v.decode());
            byte[] px = v.pixels();
            long sum = 0;
            for (int i = 0; i < px.length; i += 4) {
                sum += (px[i] & 0xFF) + (px[i + 1] & 0xFF) + (px[i + 2] & 0xFF);
                assertEquals((byte) 255, px[i + 3], "opaque");
            }
            double mean = sum / (px.length / 4.0 * 3);
            assertTrue(mean > 15 && mean < 160, "a lit, dark underwater frame at 10 s, mean " + mean);
        }
    }

    @Test
    void aMissingFilmSkipsTheIntroOnTheFirstUpdate() {
        List<String> handOffs = new ArrayList<>();
        SonarArtsIntroScreen intro = new SonarArtsIntroScreen(new IntroVideo(null), () -> 0L, () -> handOffs.add("next"));
        intro.update(0.016f);
        assertTrue(intro.isComplete());
        assertEquals(List.of("next"), handOffs);
    }
}
