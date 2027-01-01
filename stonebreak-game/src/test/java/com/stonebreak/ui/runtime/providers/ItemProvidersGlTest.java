package com.stonebreak.ui.runtime.providers;

import com.openmason.engine.platform.window.DisplayBackend;
import com.openmason.engine.platform.window.Window;
import com.openmason.engine.platform.window.WindowSpec;
import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiRect;
import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.paint.Typeface;
import com.stonebreak.rendering.UI.backend.skija.CallerGlState;
import com.stonebreak.rendering.UI.backend.skija.PreviewFrame;
import com.stonebreak.ui.fidelity.DocumentParts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.opengl.GL33C.*;

/**
 * Real-GL checks of the game's GL-backed draw providers: block icons render once per block and
 * size into the atlas and paint upright inside the element; previews render per frame into
 * per-element targets that are evicted when no longer prepared; neither phase leaves GL state
 * changed (a past Skia sampler leak smeared terrain). The cube renderer itself is replaced by a
 * painter that fills its viewport, so the test needs no world.
 *
 * <p>Needs a display: {@code -Dstonebreak.ui.gl=true}.
 */
@Tag("integration")
class ItemProvidersGlTest {

    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int BG = 0xFF000000;

    private static Window window;
    private static Typeface typeface;

    @BeforeAll
    static void openContext() throws Exception {
        assumeTrue(Boolean.getBoolean("stonebreak.ui.gl"), "needs a display: -Dstonebreak.ui.gl=true");
        DisplayBackend.initialize();
        window = new Window(new WindowSpec("item-providers", 64, 64).forwardCompatible().hidden());
        window.create();
        
        try (InputStream in = ItemProvidersGlTest.class.getResourceAsStream("/fonts/Minecraft.ttf")) {
            typeface = Typeface.makeFromData(in.readAllBytes());
        }
    }

    @AfterAll
    static void closeContext() {
        if (window != null) {
            GL.setCapabilities(null);
            window.destroy();
            DisplayBackend.terminate();
            window = null;
        }
    }

    private static UiElement element(String type, Map<String, UiValue> props) throws IOException {
        UiValue.Obj el = DocumentParts.node("el", type, props, Map.of(), List.of());
        return DocumentParts.instance(DocumentParts.document("stonebreak:ui/test_gl_icons",
            DocumentParts.node("root", "Box", Map.of(), Map.of(), List.of(el)))).find("el");
    }

    /** Odd caller state the providers must give back untouched. */
    private static void dirtyCallerState() {
        glClearColor(0.25f, 0.5f, 0.75f, 1f);
        glViewport(3, 4, 50, 40);
        glEnable(GL_SCISSOR_TEST);
        glScissor(1, 2, 30, 20);
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE);
        glDisable(GL_DEPTH_TEST);
        glActiveTexture(GL_TEXTURE3);
    }

    private static void resetCallerState() {
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_BLEND);
        glActiveTexture(GL_TEXTURE0);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
    }

    /** Paints with {@code draw} into a 64 x 64 frame on the graphics card; the picture as {@code 0xAARRGGBB}. */
    private static int[] paint(Consumer<Canvas> draw) {
        int[] rgba = PreviewFrame.paint(64, 64, typeface, (ui, canvas) -> {
            canvas.clear(BG);
            draw.accept(canvas);
        });
        for (int i = 0; i < rgba.length; i++) {
            rgba[i] = rgba[i] >>> 8 | rgba[i] << 24;
        }
        return rgba;
    }

    private static int at(int[] picture, int x, int y) {
        return picture[y * 64 + x];
    }

    @Test
    void blockIconsRenderOncePerSizeAndPaintUprightInTheElement() throws IOException {
        List<String> painted = new ArrayList<>();
        // fills the bottom half of the viewport red, the top half green: catches a y flip
        ItemIconAtlas atlas = new ItemIconAtlas((type, size) -> {
            int[] cell = new int[4];
            glGetIntegerv(GL_VIEWPORT, cell);
            assertEquals(size, cell[2], "the cell is the viewport");
            int x = cell[0], y = cell[1];
            painted.add(type.name() + "@" + size);
            glScissor(x, y, size, size / 2);
            glClearColor(1f, 0f, 0f, 1f);
            glClear(GL_COLOR_BUFFER_BIT);
            glScissor(x, y + size / 2, size, size - size / 2);
            glClearColor(0f, 1f, 0f, 1f);
            glClear(GL_COLOR_BUFFER_BIT);
        });
        ItemIconProvider provider = new ItemIconProvider(atlas, () -> typeface);
        UiElement icon = element("DrawProvider", Map.of("provider", UiValue.of(ItemIconProvider.ID),
            "item", UiValue.of("stonebreak:dirt")));
        UiRect rect = new UiRect(8, 8, 32, 32);
        try {
            dirtyCallerState();
            String before = CallerGlState.read();
            provider.prepare(icon, rect, 1f);
            provider.prepare(icon, rect, 1f);
            assertEquals(List.of("DIRT@32"), painted, "rendered once, then cached");
            assertEquals(before, CallerGlState.read());
            assertEquals(GL_NO_ERROR, glGetError());

            int[] picture = paint(canvas -> provider.draw(canvas, icon, rect, 1f));
            assertEquals(GREEN, at(picture, 20, 10), "viewport top is the image top");
            assertEquals(RED, at(picture, 20, 37));
            assertEquals(BG, at(picture, 4, 4), "nothing outside the element");
            assertEquals(BG, at(picture, 44, 20));

            provider.prepare(icon, new UiRect(0, 0, 48, 48), 1f);
            assertEquals(List.of("DIRT@32", "DIRT@48"), painted, "a new size renders, never resamples");
            assertEquals(2, atlas.cachedIcons());
        } finally {
            atlas.close();
            resetCallerState();
        }
    }

    @Test
    void emptyAndUnknownSlotsNeverTouchGl() throws IOException {
        ItemIconAtlas atlas = new ItemIconAtlas((type, size) -> {
            throw new AssertionError("nothing to render");
        });
        ItemIconProvider provider = new ItemIconProvider(atlas, () -> typeface);
        provider.prepare(element("ItemSlot", Map.of()), new UiRect(0, 0, 40, 40), 1f);
        provider.prepare(element("ItemSlot", Map.of("item", UiValue.of("stonebreak:nothing"))),
            new UiRect(0, 0, 40, 40), 1f);
        assertEquals(0, atlas.cachedIcons());
        atlas.close();
    }

    @Test
    void previewsRenderEveryFrameAndAreEvictedWhenNoLongerPrepared() throws IOException {
        AtomicLong now = new AtomicLong(1_000L);
        int[] frames = {0};
        GlPreviewProvider preview = new GlPreviewProvider(now::get) {
            @Override
            protected boolean render(UiElement element, int width, int height) {
                frames[0]++;
                glClearColor(0f, 1f, 0f, 1f);
                glClear(GL_COLOR_BUFFER_BIT); // fills the target (no scissor)
                return true;
            }
        };
        UiElement a = element("DrawProvider", Map.of("provider", UiValue.of(EntityPreviewProvider.ID)));
        UiRect rect = new UiRect(16, 16, 24, 24);
        try {
            dirtyCallerState();
            String before = CallerGlState.read();
            preview.prepare(a, rect, 1f);
            preview.prepare(a, rect, 1f);
            assertEquals(2, frames[0], "live content renders every frame");
            assertEquals(before, CallerGlState.read());
            assertEquals(GL_NO_ERROR, glGetError());

            int[] picture = paint(canvas -> preview.draw(canvas, a, rect, 1f));
            assertEquals(GREEN, at(picture, 20, 20));
            assertEquals(GREEN, at(picture, 39, 39));
            assertEquals(BG, at(picture, 41, 20));

            assertEquals(1, preview.liveTargets());
            now.addAndGet(GlPreviewProvider.EVICT_AFTER_NANOS + 1);
            UiElement b = element("DrawProvider", Map.of("provider", UiValue.of(EntityPreviewProvider.ID)));
            preview.prepare(b, rect, 1f); // same key in a new document: a fresh slot replaces the stale one
            assertEquals(1, preview.liveTargets());
        } finally {
            preview.close();
            resetCallerState();
        }
        assertEquals(0, preview.liveTargets());
    }
}
