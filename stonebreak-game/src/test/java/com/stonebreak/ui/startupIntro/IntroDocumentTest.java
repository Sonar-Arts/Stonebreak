package com.stonebreak.ui.startupIntro;

import com.openmason.engine.ui.paint.MasonPaint;
import com.stonebreak.ui.fidelity.FidelityImage;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.ui.fidelity.DocumentStage;
import com.stonebreak.ui.fidelity.RecordingServices;
import com.stonebreak.ui.runtime.GameUiDocuments;
import com.stonebreak.ui.runtime.providers.IntroVideoProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static com.openmason.engine.input.InputCodes.KEY_A;
import static com.openmason.engine.input.InputCodes.KEY_ENTER;
import static com.openmason.engine.input.InputCodes.KEY_ESCAPE;
import static com.openmason.engine.input.InputCodes.KEY_SPACE;

/**
 * The shipped {@code screens/intro.omui}: it activates against the game's host (contract
 * {@code stonebreak:screen.intro} 2, provider {@code stonebreak:intro-video}), paints the film over the
 * whole window, maps the skip inputs, and its {@code intro} clock is the film's time.
 */
@Tag("regression")
class IntroDocumentTest {

    static void requireLua() {
        if (!MasonPaint.isAvailable()) {
            assumeTrue(Boolean.getBoolean("ui.script.allowMissingNative"), "the native UI library is not built");
            throw new AssertionError("the native UI library is not built (the Open Mason engine-core jar has no Cenda library for this platform: scripts/openmason-local.sh): "
                + com.openmason.engine.ui.script.UiNativeHealth.check().problems());
        }
    }

    /** A 16x9 film at 24 fps, 2 s long, every frame pure blue. */
    static IntroVideo blueFilm() {
        return new IntroVideo(new IntroVideo.Frames() {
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
                return 2;
            }

            @Override
            public int frameAt(double seconds, byte[] dst) {
                for (int i = 0; i < 16 * 9; i++) {
                    dst[i * 4 + 2] = (byte) 255;
                    dst[i * 4 + 3] = (byte) 255;
                }
                return (int) Math.floor(seconds * 24);
            }

            @Override
            public void close() {
            }
        });
    }

    private static DocumentStage stage(IntroVideo film, int w, int h) throws Exception {
        RecordingServices services = new RecordingServices() {
            @Override
            public IntroVideo introVideo() {
                return film;
            }

            @Override
            public String introSkip() {
                calls.add("stonebreak:screen.intro.skip");
                return null;
            }
        };
        return new DocumentStage(GameUiDocuments.readScreen(SonarArtsIntroScreen.DOCUMENT_ID), w, h, 1f, services,
            MultiplayerSession.Mode.MENU, Map.of(IntroVideoProvider.ID, new IntroVideoProvider(() -> film)));
    }

    @Test
    void theFilmFillsASixteenByNineWindowAndLetterboxesOthers() throws Exception {
        requireLua();
        IntroVideo film = blueFilm();
        film.seek(0.5);
        try (DocumentStage stage = stage(film, 640, 360)) {
            stage.paint();
            FidelityImage img = stage.raster.capture();
            assertEquals(0xFF0000FF, img.pixel(320, 180), "film centre");
            assertEquals(0xFF0000FF, img.pixel(2, 2), "film corner: it fills a 16:9 window");
        }
        try (DocumentStage stage = stage(film, 400, 400)) {
            stage.paint();
            FidelityImage img = stage.raster.capture();
            assertEquals(0xFF0000FF, img.pixel(200, 200), "film centre");
            assertEquals(0xFF000000, img.pixel(200, 10), "black bar above a letterboxed film");
            assertEquals(0xFF000000, img.pixel(200, 390), "black bar below");
        }
    }

    /** Esc, Space, Enter and a left press skip (presses only: other keys do nothing). */
    @Test
    void theSkipInputsSkip() throws Exception {
        requireLua();
        try (DocumentStage stage = stage(blueFilm(), 1920, 1080)) {
            String skip = "stonebreak:screen.intro.skip";
            assertEquals(List.of(), stage.key(KEY_A));
            assertEquals(List.of(skip), stage.key(KEY_ESCAPE));
            assertEquals(List.of(skip), stage.key(KEY_SPACE));
            assertEquals(List.of(skip), stage.key(KEY_ENTER));
            assertEquals(List.of(skip), stage.clickAt(300, 900), "a left press anywhere");
        }
    }

    /** The host publishes the film's timeline, and the document's {@code intro} clock is the film's time. */
    @Test
    void theIntroDataAndClockFollowTheFilm() throws Exception {
        requireLua();
        IntroVideo film = blueFilm();
        film.seek(1.25);
        try (DocumentStage stage = stage(film, 1920, 1080)) {
            stage.host.intro().poll();
            stage.settle();
            var source = (com.openmason.engine.ui.data.DataCell) stage.host.host().data().root("intro").source();
            var intro = (com.openmason.engine.format.omui.UiValue.Obj) source.value();
            assertEquals("playing", ((com.openmason.engine.format.omui.UiValue.Str) intro.fields().get("phase")).value());
            assertEquals(1.25, ((com.openmason.engine.format.omui.UiValue.Num) intro.fields().get("time")).value(), 1e-6);
            assertEquals(2.0, ((com.openmason.engine.format.omui.UiValue.Num) intro.fields().get("duration")).value(), 1e-6);
            stage.view.instance().clocks().set(IntroDocument.CLOCK, film.time());
            assertEquals(1.25, stage.view.instance().clocks().now(IntroDocument.CLOCK), 1e-9);
        }
    }
}
