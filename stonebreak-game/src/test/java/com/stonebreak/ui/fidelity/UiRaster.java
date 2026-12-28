package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.fidelity.FidelityImage;
import com.stonebreak.config.Settings;
import com.stonebreak.rendering.UI.backend.skija.SkijaUIBackend;
import com.stonebreak.ui.UiWallClock;
import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.paint.Paint;
import com.openmason.engine.ui.paint.Typeface;
import com.openmason.engine.ui.paint.Rect;

import java.io.InputStream;

/**
 * A pinned CPU-raster harness for document captures (#296): an opaque checkerboard backdrop (so a
 * translucent scrim's strength shows in every pixel), the game's bundled typeface, the UI scale set
 * for the capture, and {@link UiWallClock} pinned. A {@link SkijaUIBackend} subclass hands this
 * canvas and the typeface to whatever paints or measures through the backend without
 * {@code initialize()}, the {@code BattleRasterFixture} seam, so no GL context is touched.
 *
 * <p>Close it to restore the UI scale and the clock as it was before. Not a test class.
 */
public final class UiRaster implements AutoCloseable {

    /** Backdrop squares: a dim grass green and a dim sky blue, 64 px. */
    public static final int CHECK_A = 0xFF4E6B34;
    public static final int CHECK_B = 0xFF34506B;
    public static final int CHECK_SIZE = 64;

    /** Pinned UI time and seed of every capture. */
    public static final double PINNED_SECONDS = 1.25;
    public static final long PINNED_SEED = 296L;

    private static final Typeface TYPEFACE = loadGameTypeface();

    public final int width;
    public final int height;
    private final MasonPaint.Surface surface;
    private final Canvas canvas;
    private final SkijaUIBackend backend;
    private final float previousScale;
    private final UiWallClock.Restore clock;

    public UiRaster(int width, int height, float uiScale) {
        this.width = width;
        this.height = height;
        surface = MasonPaint.Surface.raster(width, height);
        canvas = surface.canvas();
        drawBackdrop();
        backend = new RasterBackend(canvas);
        previousScale = Settings.getInstance().getUiScale();
        Settings.getInstance().setUiScale(uiScale);
        clock = UiWallClock.pinScoped(PINNED_SECONDS, PINNED_SEED);
    }

    public SkijaUIBackend backend() {
        return backend;
    }

    private void drawBackdrop() {
        canvas.clear(CHECK_A);
        try (Paint p = new Paint().setColor(CHECK_B)) {
            for (int y = 0; y < height; y += CHECK_SIZE) {
                for (int x = (y / CHECK_SIZE % 2) * CHECK_SIZE; x < width; x += 2 * CHECK_SIZE) {
                    canvas.drawRect(Rect.makeXYWH(x, y, CHECK_SIZE, CHECK_SIZE), p);
                }
            }
        }
    }

    /** Repaints the checkerboard backdrop (a capture that rendered once to learn its layout). */
    public void reset() {
        drawBackdrop();
    }

    /** The frame so far. The backdrop is opaque, so premultiplied and straight alpha agree. */
    public FidelityImage capture() {
        int[] argb = surface.premultipliedRgba();
        for (int i = 0; i < argb.length; i++) {
            argb[i] = Integer.rotateRight(argb[i], 8);
        }
        return new FidelityImage(width, height, argb);
    }

    @Override
    public void close() {
        Settings.getInstance().setUiScale(previousScale);
        clock.close(); // back to the outer pin (a live -Dstonebreak.ui.pinclock), not unpinned
        surface.close();
    }

    private static Typeface loadGameTypeface() {
        try (InputStream in = UiRaster.class.getResourceAsStream("/fonts/Minecraft.ttf")) {
            if (in == null) {
                throw new IllegalStateException("bundled game font missing: /fonts/Minecraft.ttf");
            }
            return Typeface.makeFromData(in.readAllBytes());
        } catch (Exception e) {
            throw new IllegalStateException("could not load the game typeface", e);
        }
    }

    /** Raster canvas + classpath typeface, no GL, no initialize(). */
    private static final class RasterBackend extends SkijaUIBackend {
        private final Canvas canvas;

        RasterBackend(Canvas canvas) {
            this.canvas = canvas;
        }

        @Override
        public Canvas getCanvas() {
            return canvas;
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public Typeface getMinecraftTypeface() {
            return TYPEFACE;
        }
    }
}
