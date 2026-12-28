package com.stonebreak.ui.runtime.providers;

import com.openmason.engine.ui.masonry.textures.MTexture;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiRect;
import com.openmason.engine.ui.runtime.paint.UiPaintHost;
import com.stonebreak.core.Game;
import com.stonebreak.ui.startupIntro.IntroVideo;
import com.stonebreak.ui.startupIntro.SonarArtsIntroScreen;
import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.paint.Image;
import com.openmason.engine.ui.paint.Paint;
import com.openmason.engine.ui.paint.SamplingMode;
import com.openmason.engine.ui.paint.Rect;

import java.util.function.Supplier;

/**
 * {@value #ID}: the startup intro's pre-rendered film ({@link IntroVideo}), drawn over black and fitted
 * inside the element with its aspect kept (letterboxed when the window is not 16:9). The frame is decoded
 * (natively) only when the intro's time reaches a new one, and turned into a Skia image only then. No
 * params: the film is game state. Without a game (the editor preview) or before the first frame: black.
 */
public final class IntroVideoProvider implements UiPaintHost.UiDrawProvider {

    public static final String ID = "stonebreak:intro-video";
    public static final int VERSION = 1;

    private final Supplier<IntroVideo> video;
    private IntroVideo imageOf;
    private long imageVersion;
    private Image image;

    public IntroVideoProvider(Supplier<IntroVideo> video) {
        this.video = video;
    }

    @Override
    public void draw(Canvas canvas, UiElement element, UiRect rect, float scale) {
        try (Paint black = new Paint().setColor(0xFF000000)) {
            canvas.drawRect(Rect.makeXYWH(rect.x(), rect.y(), rect.width(), rect.height()), black);
        }
        IntroVideo v = video.get();
        if (v == null || v.width() <= 0) {
            return;
        }
        v.decode();
        if (!v.hasFrame()) {
            return;
        }
        if (image == null || imageOf != v || imageVersion != v.frameVersion()) {
            if (image != null) {
                image.close();
            }
            image = MTexture.rgbaImage(v.width(), v.height(), v.pixels());
            imageOf = v;
            imageVersion = v.frameVersion();
        }
        float[] at = fit(v.width(), v.height(), rect.x(), rect.y(), rect.width(), rect.height());
        canvas.drawImageRect(image, Rect.makeWH(v.width(), v.height()), Rect.makeXYWH(at[0], at[1], at[2], at[3]),
            SamplingMode.LINEAR, null);
    }

    /** The film's placement inside {@code (x, y, w, h)}: as large as fits, aspect kept, centred. */
    static float[] fit(int videoW, int videoH, float x, float y, float w, float h) {
        float s = Math.min(w / videoW, h / videoH);
        float dw = videoW * s;
        float dh = videoH * s;
        return new float[]{x + (w - dw) / 2f, y + (h - dh) / 2f, dw, dh};
    }

    /** The game's intro film, or null (no game: the editor preview, or the intro is over). */
    static IntroVideo gameVideo() {
        try {
            Game game = Game.getInstance();
            SonarArtsIntroScreen intro = game == null ? null : game.getStartupIntroScreen();
            return intro == null || intro.isComplete() ? null : intro.video();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }
}
