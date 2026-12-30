package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.paint.Typeface;
import com.openmason.engine.ui.rendering.MasonryBackend;

/**
 * Masonry on the CPU: the raster reference of the pixel tests, the engine's own class until its hosts stopped using it.
 * 8-bit premultiplied, top-down, in Skia's native N32 order, exactly what every raster baseline was
 * recorded on. The canvas keeps its picture between frames. Not a test class.
 */
public final class RasterMasonryBackend extends MasonryBackend {

    private final Typeface typeface;
    private final boolean ownsTypeface;
    private MasonPaint.Surface surface;
    private int frameDepth;

    /** @param ownsTypeface close {@code typeface} on {@link #dispose()} */
    public RasterMasonryBackend(int width, int height, Typeface typeface, boolean ownsTypeface) {
        this.typeface = typeface;
        this.ownsTypeface = ownsTypeface;
        surface = MasonPaint.Surface.raster(width, height);
    }

    /** Another size in the outermost frame means a new, transparent picture. */
    @Override
    public void beginFrame(int width, int height, float pixelRatio) {
        if (frameDepth++ == 0 && width > 0 && height > 0 && (width != width() || height != height())) {
            surface.close();
            surface = MasonPaint.Surface.raster(width, height);
        }
    }

    @Override
    public void endFrame() {
        if (frameDepth > 0) {
            frameDepth--;
        }
    }

    @Override
    public Canvas getCanvas() {
        return surface.canvas();
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public Typeface typeface() {
        return typeface;
    }

    public int width() {
        return surface.width();
    }

    public int height() {
        return surface.height();
    }

    /** Unpremultiplied ARGB of one pixel. */
    public int colorAt(int x, int y) {
        return surface.colorAt(x, y);
    }

    /** Premultiplied pixels, top-down, packed as {@code 0xRRGGBBAA} whatever the storage order. */
    public int[] premultipliedRgba() {
        return surface.premultipliedRgba();
    }

    @Override
    public void dispose() {
        surface.close();
        if (ownsTypeface && typeface != null) {
            typeface.close();
        }
    }
}
