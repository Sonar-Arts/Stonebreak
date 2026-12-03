package com.stonebreak.ui.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The F3 frame readings: FPS from elapsed time, 1% low from the slowest 1% of frames, max, and the graph's window. */
class FrameTimeHistoryTest {

    @Test
    void anEmptyHistoryReadsZero() {
        assertEquals(FrameTimeHistory.Stats.EMPTY, new FrameTimeHistory().stats());
        assertEquals(0, new FrameTimeHistory().recentMillis(10).length);
    }

    @Test
    void fpsIsFramesOverElapsedTimeNotTheMeanOfPerFrameFps() {
        FrameTimeHistory h = new FrameTimeHistory();
        // alternating 5 ms and 15 ms frames: 100 FPS by time; the mean of 1/dt would claim 133
        for (int i = 0; i < 40; i++) {
            h.record(i % 2 == 0 ? 0.005 : 0.015);
        }
        FrameTimeHistory.Stats s = h.stats();
        assertEquals(100.0, s.fps(), 1e-6);
        assertEquals(10.0, s.frameMs(), 1e-6);
        assertEquals(15.0, s.maxMs(), 1e-9);
    }

    @Test
    void theAverageCoversOnlyTheLastHalfSecond() {
        FrameTimeHistory h = new FrameTimeHistory();
        for (int i = 0; i < 20; i++) {
            h.record(0.050); // an old slow second
        }
        for (int i = 0; i < 60; i++) {
            h.record(0.010); // 0.6 s of fast frames: the window is full of them
        }
        assertEquals(100.0, h.stats().fps(), 1e-6);
        assertEquals(50.0, h.stats().maxMs(), 1e-9, "max looks at the whole ring");
    }

    @Test
    void onePercentLowIsTheFpsOfTheSlowestOnePercent() {
        FrameTimeHistory h = new FrameTimeHistory();
        for (int i = 0; i < 200; i++) {
            h.record(i < 2 ? 0.040 : i < 4 ? 0.020 : 0.010); // the slowest 1% (2 frames) are 40 ms
        }
        assertEquals(25.0, h.stats().lowFps(), 1e-6);
        FrameTimeHistory few = new FrameTimeHistory();
        few.record(0.010);
        few.record(0.050);
        assertEquals(20.0, few.stats().lowFps(), 1e-6, "at least the slowest frame");
    }

    @Test
    void theRingKeepsTheNewestFramesAndSkipsNonsense() {
        FrameTimeHistory h = new FrameTimeHistory();
        h.record(Double.NaN);
        h.record(0);
        h.record(-1);
        h.record(60);
        assertEquals(0, h.size(), "not frames");
        for (int i = 1; i <= FrameTimeHistory.CAPACITY + 5; i++) {
            h.record(i / 1000.0);
        }
        assertEquals(FrameTimeHistory.CAPACITY, h.size());
        int last = FrameTimeHistory.CAPACITY + 5;
        assertArrayEquals(new double[]{last - 2, last - 1, last}, h.recentMillis(3), 1e-9, "oldest first");
        assertEquals(FrameTimeHistory.CAPACITY, h.recentMillis(10_000).length);
    }
}
