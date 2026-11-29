package com.stonebreak.ui.runtime.providers;

import com.openmason.engine.ui.runtime.UiRect;
import com.stonebreak.ui.startupIntro.IntroVideo;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code stonebreak:intro-video} on a CPU raster: the film fills the element when the aspect matches, is
 * letterboxed over black when it does not, and without a film (the editor preview) the element is black.
 */
class IntroVideoProviderTest {

    /** A 16x9 film whose every frame is pure red. */
    private static IntroVideo redFilm() {
        IntroVideo v = new IntroVideo(new IntroVideo.Frames() {
            @Override
            public int width() {
                return 16;
            }

            @Override
            public int height() {
                return 9;
            }

            @Override
            public double duration() {
                return 1;
            }

            @Override
            public int frameAt(double seconds, byte[] dst) {
                for (int i = 0; i < 16 * 9; i++) {
                    dst[i * 4] = (byte) 255;
                    dst[i * 4 + 1] = 0;
                    dst[i * 4 + 2] = 0;
                    dst[i * 4 + 3] = (byte) 255;
                }
                return 0;
            }

            @Override
            public void close() {
            }
        });
        v.seek(0);
        return v;
    }

    /** Draws the provider over a {@code w}x{@code h} raster; returns {r,g,b} at the given pixels. */
    private static int[][] draw(IntroVideo film, int w, int h, int[][] at) {
        try (Surface surface = Surface.makeRasterN32Premul(w, h)) {
            surface.getCanvas().clear(0xFF00FF00); // green: shows anything the provider failed to cover
            new IntroVideoProvider(() -> film).draw(surface.getCanvas(), null, new UiRect(0, 0, w, h), 1f);
            try (Bitmap bmp = new Bitmap()) {
                bmp.allocN32Pixels(w, h);
                surface.readPixels(bmp, 0, 0);
                int[][] out = new int[at.length][];
                for (int i = 0; i < at.length; i++) {
                    int c = bmp.getColor(at[i][0], at[i][1]);
                    out[i] = new int[]{(c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF};
                }
                return out;
            }
        }
    }

    @Test
    void aSixteenByNineWindowShowsTheWholeFrame() {
        int[][] px = draw(redFilm(), 160, 90, new int[][]{{1, 1}, {80, 45}, {158, 88}});
        for (int[] p : px) {
            assertArrayEquals(new int[]{255, 0, 0}, p, Arrays.toString(p));
        }
    }

    @Test
    void aSquareWindowLetterboxesOverBlack() {
        // 100x100: the film is 100x56.25, centred -> black bars above y~22 and below y~78
        int[][] px = draw(redFilm(), 100, 100, new int[][]{{50, 5}, {50, 50}, {50, 95}});
        assertArrayEquals(new int[]{0, 0, 0}, px[0]);
        assertArrayEquals(new int[]{255, 0, 0}, px[1]);
        assertArrayEquals(new int[]{0, 0, 0}, px[2]);
    }

    @Test
    void withoutAFilmTheElementIsBlack() {
        int[][] px = draw(null, 32, 18, new int[][]{{0, 0}, {16, 9}, {31, 17}});
        for (int[] p : px) {
            assertArrayEquals(new int[]{0, 0, 0}, p);
        }
    }

    @Test
    void fitKeepsTheAspectAndCentres() {
        float[] at = IntroVideoProvider.fit(1920, 1080, 0, 0, 1000, 1000);
        assertEquals(0, at[0], 1e-4);
        assertEquals(218.75f, at[1], 1e-3);
        assertEquals(1000, at[2], 1e-3);
        assertEquals(562.5f, at[3], 1e-3);
    }
}
