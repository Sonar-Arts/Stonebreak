package com.stonebreak.ui.startupIntro;

import com.openmason.engine.video.CendaVideo;

/**
 * The startup intro's timeline and picture: the pre-rendered Sonar Arts film ({@value #RESOURCE}, MPEG-1,
 * decoded natively by the engine's Cenda video module) played on the intro's own clock. GL-free: the
 * {@code stonebreak:intro-video} provider asks for the current frame's pixels and draws them.
 *
 * <p>The clock is set from outside ({@link #seek}) so the picture follows the wall clock the audio plays
 * on, never the summed (clamped) frame steps. One thread: the game's main thread.
 */
public final class IntroVideo implements AutoCloseable {

    /** The shipped film (1920x1080, 24 fps, 17 s; its own fade to black at the end). */
    public static final String RESOURCE = "/intro/sonar_arts_intro.mpg";
    /** The film's soundtrack, played separately on the music bus. */
    public static final String AUDIO_RESOURCE = "/intro/sonar_arts_intro.ogg";

    /** Where the intro is, as published on {@code stonebreak:screen.intro}. */
    public enum Phase {
        PLAYING("playing"),
        COMPLETE("complete");

        private final String wire;

        Phase(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    /** The decoded film: the engine's {@link CendaVideo.Video}, or a stand-in in tests. */
    public interface Frames extends AutoCloseable {
        int width();

        int height();

        double duration();

        /** Writes the frame showing at {@code seconds} into {@code dst} if it changed; returns its index. */
        int frameAt(double seconds, byte[] dst);

        @Override
        void close();

        /** The engine decoder as {@link Frames}. */
        static Frames of(CendaVideo.Video v) {
            return new Frames() {
                @Override
                public int width() {
                    return v.width();
                }

                @Override
                public int height() {
                    return v.height();
                }

                @Override
                public double duration() {
                    return v.duration();
                }

                @Override
                public int frameAt(double seconds, byte[] dst) {
                    return v.frameAt(seconds, dst);
                }

                @Override
                public void close() {
                    v.close();
                }
            };
        }
    }

    private final Frames frames;
    private final byte[] rgba;
    private double time;
    private boolean complete;
    private int shownFrame = -1;
    private long version;
    private boolean closed;

    /** @param frames the film, or null when it could not be loaded (the intro then ends at once) */
    public IntroVideo(Frames frames) {
        this.frames = frames;
        this.rgba = frames == null ? new byte[0] : new byte[frames.width() * frames.height() * 4];
    }

    /** Opens the shipped film; null (with the reason logged) when it or the native decoder is missing. */
    public static Frames openShipped() {
        if (!CendaVideo.isAvailable()) {
            System.err.println("[SonarIntro] No video decoder (" + CendaVideo.unavailableReason() + "); skipping the intro");
            return null;
        }
        try (var in = IntroVideo.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                System.err.println("[SonarIntro] Missing " + RESOURCE + "; skipping the intro");
                return null;
            }
            return Frames.of(CendaVideo.open(in.readAllBytes()));
        } catch (java.io.IOException | RuntimeException e) {
            System.err.println("[SonarIntro] Could not open " + RESOURCE + ": " + e.getMessage() + "; skipping the intro");
            return null;
        }
    }

    /**
     * Moves the intro to {@code seconds} since it started.
     *
     * @return true once the film has ended (or there is none), i.e. when the intro should hand off
     */
    public boolean seek(double seconds) {
        time = Math.max(0, seconds);
        if (frames == null || time >= frames.duration()) {
            complete = true;
        }
        return complete;
    }

    /** Ends the intro (finished or skipped) and frees the decoder. Idempotent. */
    public void complete() {
        complete = true;
        close();
    }

    /**
     * Decodes the frame for the current time if it is not the one already held.
     *
     * @return true when {@link #pixels()} changed
     */
    public boolean decode() {
        if (frames == null || closed) {
            return false;
        }
        int f = frames.frameAt(time, rgba);
        if (f < 0 || f == shownFrame) {
            return false;
        }
        shownFrame = f;
        version++;
        return true;
    }

    /** The current frame, RGBA8, {@link #width()} x {@link #height()}; valid after a {@link #decode()}. */
    public byte[] pixels() {
        return rgba;
    }

    /** Bumps whenever {@link #pixels()} change; 0 before the first frame. */
    public long frameVersion() {
        return version;
    }

    public boolean hasFrame() {
        return version > 0;
    }

    public int width() {
        return frames == null ? 0 : frames.width();
    }

    public int height() {
        return frames == null ? 0 : frames.height();
    }

    public double time() {
        return time;
    }

    public double duration() {
        return frames == null ? 0 : frames.duration();
    }

    public Phase phase() {
        return complete ? Phase.COMPLETE : Phase.PLAYING;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            if (frames != null) {
                frames.close();
            }
        }
    }
}
