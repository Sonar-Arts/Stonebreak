package com.stonebreak.ui.debug;

import java.util.Arrays;

/**
 * The F3 overlay's frame timing: a ring of the last {@value #CAPACITY} frame times and the readings
 * a modern frame counter shows, computed the right way round:
 *
 * <ul>
 *   <li><b>FPS</b> = frames / elapsed time over the last {@value #AVERAGE_WINDOW_SECONDS} s (not the mean of
 *       per-frame FPS, which overweights fast frames),</li>
 *   <li><b>1% low</b> = the FPS of the slowest 1% of the frames in the ring (frames / their time; at least one
 *       frame), the way frame-time tools report it,</li>
 *   <li><b>frame</b> = mean frame time over the averaging window, <b>max</b> = the slowest frame in the ring.</li>
 * </ul>
 *
 * Main thread only. GL-free and clock-free (callers pass each frame's delta), so tests drive it directly.
 */
public final class FrameTimeHistory {

    /** Frames kept: about 2 s at 144 Hz, 4 s at 60 Hz. */
    public static final int CAPACITY = 288;
    static final double AVERAGE_WINDOW_SECONDS = 0.5;
    /** Deltas outside this range (a paused debugger, a zero delta) are not frames worth plotting. */
    private static final double MIN_SECONDS = 1e-5;
    private static final double MAX_SECONDS = 5.0;

    private final double[] seconds = new double[CAPACITY];
    private final double[] sortScratch = new double[CAPACITY];
    private int head; // next write
    private int size;

    /** Readings in display units; all zero before the first frame. */
    public record Stats(double fps, double frameMs, double lowFps, double maxMs, int frames) {
        public static final Stats EMPTY = new Stats(0, 0, 0, 0, 0);
    }

    /** Records one frame of {@code deltaSeconds}. Non-finite or out-of-range deltas are skipped. */
    public void record(double deltaSeconds) {
        if (!(deltaSeconds >= MIN_SECONDS) || deltaSeconds > MAX_SECONDS) {
            return;
        }
        seconds[head] = deltaSeconds;
        head = (head + 1) % CAPACITY;
        if (size < CAPACITY) {
            size++;
        }
    }

    public int size() {
        return size;
    }

    public void clear() {
        head = 0;
        size = 0;
    }

    public Stats stats() {
        if (size == 0) {
            return Stats.EMPTY;
        }
        double windowSum = 0;
        int windowFrames = 0;
        double max = 0;
        for (int i = 0; i < size; i++) {
            double s = at(size - 1 - i); // newest first
            max = Math.max(max, s);
            if (windowSum < AVERAGE_WINDOW_SECONDS) {
                windowSum += s;
                windowFrames++;
            }
        }
        orderedInto(sortScratch);
        Arrays.sort(sortScratch, 0, size);
        int slowest = Math.max(1, (int) Math.round(size * 0.01));
        double slowSum = 0;
        for (int i = size - slowest; i < size; i++) {
            slowSum += sortScratch[i];
        }
        return new Stats(windowFrames / windowSum, windowSum / windowFrames * 1000.0, slowest / slowSum, max * 1000.0,
            size);
    }

    /**
     * The newest {@code count} frame times in milliseconds, oldest first (fewer when the ring holds fewer):
     * what the graph plots.
     */
    public double[] recentMillis(int count) {
        int n = Math.min(Math.max(0, count), size);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            out[i] = at(size - n + i) * 1000.0;
        }
        return out;
    }

    /** The {@code i}-th oldest frame still held (0 = oldest), in seconds. */
    private double at(int i) {
        int oldest = (head - size + CAPACITY) % CAPACITY;
        return seconds[(oldest + i) % CAPACITY];
    }

    private void orderedInto(double[] out) {
        for (int i = 0; i < size; i++) {
            out[i] = at(i);
        }
    }
}
