package com.stonebreak.ui.runtime;

import com.openmason.engine.platform.window.DisplayBackend;
import com.openmason.engine.platform.window.Window;
import com.openmason.engine.platform.window.WindowSpec;
import com.openmason.engine.ui.data.UiValue;
import com.stonebreak.ui.fidelity.DocumentParts;
import com.stonebreak.ui.fidelity.FidelityImage;
import com.stonebreak.ui.fidelity.PixelComparator;
import com.stonebreak.ui.fidelity.PixelReport;
import com.stonebreak.ui.fidelity.PixelTolerance;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.rendering.GpuMasonryBackend;
import com.openmason.engine.ui.rendering.MasonryBackend;
import com.stonebreak.rendering.UI.backend.skija.OffscreenFramebuffer;
import com.openmason.engine.ui.rendering.UiRenderTarget;
import com.openmason.engine.ui.runtime.UiRect;
import com.openmason.engine.ui.runtime.UiContent;
import com.openmason.engine.ui.runtime.UiDocument;
import com.openmason.engine.ui.runtime.UiDocumentView;
import com.openmason.engine.ui.runtime.UiDocuments;
import com.stonebreak.rendering.UI.backend.skija.SkijaUIBackend;
import com.stonebreak.rendering.UI.masonryUI.textures.MTextureRegistry;
import com.openmason.engine.ui.paint.Typeface;
import com.stonebreak.ui.fidelity.RasterMasonryBackend;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.opengl.GL33C.*;

/**
 * #328: sprites and nine-slices on the GPU Skia backend. Every other sprite gate (the #294
 * goldens, the #296 baselines and {@code MigrationGate}) runs on the CPU raster backend, so a
 * GPU-only fault — sampler or wrap state, texel bleeding at a fractional scale, cached
 * shaders/Paints — would pass them all and still show in the game and the editor preview.
 *
 * <p>One sprite showcase (whole texture, regions, stretched and tiled nine-slices with a hollow
 * centre, integer pixel art, linear filtering, tint + opacity, an animated frame, and a
 * {@code stone.sprites.json}-style skinned button in its normal and hover states), opened
 * as the game opens documents, is painted at 0.75x, 1x, 1.25x
 * and 2x into the game window (framebuffer 0), the editor's offscreen preview framebuffer, and
 * the CPU raster reference. The window and the framebuffer must agree exactly; the GPU and the
 * raster within {@link PixelTolerance#RASTER_DRIFT}. On a failure the three captures and the
 * diff are written to {@code target/ui-fidelity/sprite-gpu/}.
 *
 * <p>The fixture deliberately puts nearest-sampled texel edges exactly on pixel centres (the
 * whole texture stretched 4.5x at 2x, the hover skin at 3.75x, tiled bars at 0.75x). Each target
 * breaks such a tie its own way; only {@code SpritePainter.NEAREST_TIE_BIAS} makes them agree.
 *
 * <p>Needs a display: {@code -Dstonebreak.ui.gl=true}.
 */
@Tag("integration")
class SpriteGpuParityGlTest {

    /** Logical layout size; the framebuffer is this times the UI scale. */
    private static final int LW = 240;
    private static final int LH = 176;
    private static final float MAX_SCALE = 2f;
    private static final int WIN_W = Math.round(LW * MAX_SCALE);
    private static final int WIN_H = Math.round(LH * MAX_SCALE);
    private static final int BG = 0xFF203040;

    private static final String TEXTURE_ID = "t:ui/textures/sprite_parity";
    private static final String SHEET_ID = "t:ui/sprites/sprite_parity";
    private static final String TEXTURE_ENTRY = "assets/sprite_parity.omt";
    private static final String SHEET_ENTRY = "assets/sprite_parity.sprites.json";

    /** The 12x12 frame's corners, edge band and centre: a slice of 3 cuts at the colour boundaries. */
    private static final int TL = 0xFFFF0000;
    private static final int TR = 0xFF00FF00;
    private static final int BL = 0xFFFFFF00;
    private static final int BR = 0xFFFF00FF;
    private static final int EDGE = 0xFF0000FF;
    private static final int CENTER = 0xFF808080;

    private static final Path FAILURES = Path.of("target", "ui-fidelity", "sprite-gpu");

    private static Window window;
    private static Typeface typeface;

    @BeforeAll
    static void openContext() throws Exception {
        assumeTrue(Boolean.getBoolean("stonebreak.ui.gl"), "needs a display: -Dstonebreak.ui.gl=true");
        DisplayBackend.initialize();
        window = new Window(new WindowSpec("sprite-gpu-parity", WIN_W, WIN_H).forwardCompatible().hidden());
        window.create();
        
        assumeTrue(window.width() == WIN_W && window.height() == WIN_H,
            "the window framebuffer is " + window.width() + "x" + window.height() + ", not " + WIN_W + "x" + WIN_H + " (display scaling)");
        try (InputStream in = SpriteGpuParityGlTest.class.getResourceAsStream("/fonts/Minecraft.ttf")) {
            typeface = Typeface.makeFromData(in.readAllBytes());
        }
    }

    @AfterAll
    static void closeContext() {
        if (window != null) {
            MTextureRegistry.disposeAll();
            GL.setCapabilities(null);
            window.destroy();
            DisplayBackend.terminate();
            window = null;
        }
    }

    @TestFactory
    Stream<DynamicTest> spritesPaintAlikeOnTheGpuTargetsAndTheRasterReference() {
        return Stream.of(0.75f, 1f, 1.25f, 2f)
            .map(scale -> DynamicTest.dynamicTest(scale + "x", () -> paintAtScale(scale)));
    }

    private static void paintAtScale(float scale) throws Exception {
        int w = Math.round(LW * scale);
        int h = Math.round(LH * scale);
        String tag = "x" + String.valueOf(scale).replace('.', '_');

        SkijaUIBackend game = new SkijaUIBackend() {
            @Override
            public Typeface getMinecraftTypeface() {
                return typeface;
            }
        };
        game.initialize(UiRenderTarget.gameWindow(WIN_W, WIN_H, 1f));
        GpuMasonryBackend preview = new GpuMasonryBackend() {
            @Override
            public Typeface typeface() {
                return typeface;
            }
        };
        preview.initialize(UiRenderTarget.offscreen(0, 1, 1, 1f));
        OffscreenFramebuffer fbo = new OffscreenFramebuffer();
        fbo.ensureSize(w, h);
        preview.setTarget(fbo.target(1f));
        RasterMasonryBackend raster = new RasterMasonryBackend(w, h, typeface, false);

        UiDocument doc = showcase();
        UiDocuments.Options options = UiDocuments.Options.of(() -> typeface, Map.of());
        UiDocumentView gameView = UiDocuments.open(doc, options);
        UiDocumentView previewView = UiDocuments.open(doc, options);
        UiDocumentView rasterView = UiDocuments.open(doc, options);
        List<UiDocumentView> views = List.of(gameView, previewView, rasterView);
        MasonryUI gameUi = new MasonryUI(game);
        MasonryUI previewUi = new MasonryUI(preview);
        MasonryUI rasterUi = new MasonryUI(raster);
        try {
            for (UiDocumentView v : views) {
                v.frame(0.15); // blink shows its second frame
            }
            List<String> failures = new ArrayList<>();
            int[] normal = null;
            for (String state : List.of("normal", "hover")) {
                if (state.equals("hover")) {
                    UiRect r = rasterView.instance().find("stone").rect();
                    assertFalse(r.isEmpty(), "the stone button was laid out");
                    for (UiDocumentView v : views) {
                        v.pointerMove(r.x() + r.width() / 2, r.y() + r.height() / 2);
                    }
                }
                paint(game, gameUi, gameView, WIN_W, WIN_H, w, h, scale);
                int[] onWindow = argb(readTopDown(0, WIN_W, WIN_H, true, w, h));
                paint(preview, previewUi, previewView, fbo.allocatedWidth(), fbo.allocatedHeight(), w, h, scale);
                int[] offscreen = argb(readTopDown(fbo.framebufferId(), w, h, false, w, h));
                paint(raster, rasterUi, rasterView, w, h, w, h, scale);
                int[] cpu = rasterPixels(raster, w, h);
                assertEquals(GL_NO_ERROR, glGetError(), state);

                String name = tag + "_" + state;
                FidelityImage reference = new FidelityImage(w, h, cpu);
                assertSpritesPainted(reference, scale, name);
                compare(failures, name, "fbo", "window", new FidelityImage(w, h, offscreen),
                    new FidelityImage(w, h, onWindow), PixelTolerance.EXACT);
                compare(failures, name, "raster", "gpu", reference, new FidelityImage(w, h, offscreen),
                    PixelTolerance.RASTER_DRIFT);
                if (normal == null) {
                    normal = cpu;
                } else {
                    assertNotEquals(0, PixelComparator.compare(new FidelityImage(w, h, normal), reference,
                        PixelTolerance.EXACT).mismatched(), name + ": hovering swaps the stone skin's region");
                }
            }
            assertTrue(failures.isEmpty(), String.join("\n", failures)
                + "\n(captures and diffs in " + FAILURES.toAbsolutePath() + ")");
            for (UiDocumentView v : views) {
                assertTrue(v.instance().diagnostics().isEmpty(), v.instance().diagnostics()::toString);
            }
        } finally {
            gameUi.dispose();
            previewUi.dispose();
            rasterUi.dispose();
            for (UiDocumentView v : views) {
                v.close();
            }
            preview.releaseTargetSurface();
            fbo.close();
            preview.dispose();
            game.dispose();
            raster.dispose();
        }
    }

    // ───────────────────────────── fixture ─────────────────────────────

    /**
     * A 28x16 texture. Left 12x12: the pixel-art frame with a translucent glaze over its right
     * half (a second OMT layer at 75 %). Right 16x16: two 16x8 stone buttons (normal, lighter
     * hover) with a dark 3x2 border band and per-texel noise, so tiling and filtering show.
     */
    private static byte[] texture() {
        return omt(28, 16,
            new Layer("base", 1f, png(28, 16, SpriteGpuParityGlTest::basePixel)),
            new Layer("glaze", 0.75f, png(28, 16, (x, y) -> x >= 6 && x < 12 && y < 12 ? 0x9020C040 : 0)));
    }

    private static int basePixel(int x, int y) {
        if (x < 12) {
            return y < 12 ? framePixel(x, y) : 0;
        }
        int lx = x - 12;
        int ly = y % 8;
        boolean hover = y >= 8;
        boolean border = lx < 3 || lx >= 13 || ly < 2 || ly >= 6;
        int grey = (border ? 48 : 112) + ((lx * 37 + ly * 91 + (hover ? 53 : 0)) % 7) * 10 + (hover ? 40 : 0);
        return 0xFF000000 | grey << 16 | grey << 8 | Math.min(255, grey + (hover ? 30 : 0));
    }

    private static int framePixel(int x, int y) {
        boolean left = x < 3;
        boolean right = x >= 9;
        boolean top = y < 3;
        boolean bottom = y >= 9;
        if (top && left) return TL;
        if (top && right) return TR;
        if (bottom && left) return BL;
        if (bottom && right) return BR;
        return left || right || top || bottom ? EDGE : CENTER;
    }

    /** Its {@code button} is stone.sprites.json's: tiled edges, hidden centre, linear, tint + opacity, 2x logical size. */
    private static final String SHEET = """
        {
          "format": "omui-sprites", "version": 1, "texture": "t:ui/textures/sprite_parity", "width": 28, "height": 16,
          "sprites": [
            {"name": "bar", "x": 12, "y": 0, "w": 16, "h": 8, "slice": {"left": 3, "top": 2, "right": 3, "bottom": 2},
             "edges": "tile", "center": "tile"},
            {"name": "blink", "x": 0, "y": 0, "w": 3, "h": 3, "logicalWidth": 12, "logicalHeight": 12,
             "frames": [{"x": 0, "y": 0, "duration": 0.1}, {"x": 9, "y": 0, "duration": 0.1}, {"x": 9, "y": 9, "duration": 0.1}],
             "loop": "ping-pong"},
            {"name": "button", "x": 12, "y": 0, "w": 16, "h": 8, "logicalWidth": 32, "logicalHeight": 16, "pivotX": 0, "pivotY": 1,
             "slice": {"left": 3, "top": 2, "right": 3, "bottom": 2}, "edges": "tile", "center": "hidden",
             "scale": "nine-slice", "sampling": "linear", "tint": "#FF8000C0", "opacity": 0.5},
            {"name": "button_hover", "x": 12, "y": 8, "w": 16, "h": 8},
            {"name": "hollow", "x": 0, "y": 0, "w": 12, "h": 12, "slice": {"left": 3, "top": 3, "right": 3, "bottom": 3},
             "edges": "tile", "center": "hidden"},
            {"name": "panel", "x": 0, "y": 0, "w": 12, "h": 12, "slice": {"left": 3, "top": 3, "right": 3, "bottom": 3}},
            {"name": "pixel", "x": 0, "y": 0, "w": 6, "h": 6, "scale": "integer"},
            {"name": "smooth", "x": 0, "y": 0, "w": 12, "h": 12, "sampling": "linear"},
            {"name": "tinted", "x": 3, "y": 3, "w": 6, "h": 6, "tint": "#80C0FF", "opacity": 0.6}
          ],
          "skins": [{"name": "stone", "normal": "button", "hover": "button_hover"}]
        }
        """;

    /** The showcase as an {@code .omui} with its texture and sprite sheet inside. */
    private static UiDocument showcase() throws IOException {
        List<UiValue.Obj> row = new ArrayList<>();
        int i = 0;
        for (int[] size : new int[][]{{12, 12}, {40, 24}, {90, 36}}) {
            row.add(box("panel" + i, size[0], size[1], "background-image", SHEET_ID + "#panel"));
            row.add(box("hollow" + i++, size[0] + 7, size[1] + 5, "background-image", SHEET_ID + "#hollow"));
        }
        row.add(image("pixel", SHEET_ID + "#pixel", 31, 31));
        row.add(box("smooth", 37, 29, "background-image", SHEET_ID + "#smooth"));
        row.add(box("tinted", 24, 24, "background-color", "#404040", "background-image", SHEET_ID + "#tinted"));
        row.add(image("blink", SHEET_ID + "#blink", 0, 0));
        row.add(image("whole", TEXTURE_ID, 36, 36));
        row.add(box("stone", 64, 24, "background-image", SHEET_ID + "#stone"));
        row.add(box("bar", 101, 15, "background-image", SHEET_ID + "#bar"));
        UiValue.Obj wrap = DocumentParts.node("row", "Box", Map.of(), style("flex-direction", "row", "flex-wrap", "wrap",
            "column-gap", 6, "row-gap", 6, "padding-left", 6, "padding-top", 6, "align-items", "flex-start"), row);
        UiValue.Obj root = DocumentParts.node("root", "Box", Map.of(), style("width", "100%", "height", "100%",
            "background-color", "#182028"), List.of(wrap));

        byte[] texture = texture();
        byte[] sheet = SHEET.getBytes(StandardCharsets.UTF_8);
        UiValue dependencies = DocumentParts.object("dependencies", new UiValue.Arr(List.of(
            embedded(SHEET_ID, "sprites", sheet, SHEET_ENTRY, DocumentParts.texts(TEXTURE_ID)),
            embedded(TEXTURE_ID, "texture", texture, TEXTURE_ENTRY, null))));
        UiValue manifest = DocumentParts.object("format", UiValue.of("omui"), "schemaVersion", UiValue.of("1.0"),
            "documentId", UiValue.of("t:ui/sprite_gpu_parity"), "kind", UiValue.of("screen"), "uiApi", UiValue.of(1),
            "layoutSemantics", UiValue.of("flex-1"), "requires", DocumentParts.texts("ui-sprites"));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("manifest.json", utf8(manifest));
        entries.put("document.json", utf8(DocumentParts.object("root", root)));
        entries.put("dependencies.json", utf8(dependencies));
        entries.put(TEXTURE_ENTRY, texture);
        entries.put(SHEET_ENTRY, sheet);
        return UiDocument.of(UiContent.EMPTY, zip(entries), false);
    }

    private static UiValue embedded(String id, String kind, byte[] bytes, String entry, UiValue requires) {
        try {
            String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            return DocumentParts.object("id", UiValue.of(id), "kind", UiValue.of(kind), "sha256", UiValue.of(sha256),
                "size", UiValue.of(bytes.length), "mode", UiValue.of("embedded"), "entry", UiValue.of(entry), "requires", requires);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] utf8(UiValue json) {
        return DocumentParts.json(json).getBytes(StandardCharsets.UTF_8);
    }

    private static UiValue.Obj box(String id, int w, int h, Object... kv) {
        Map<String, UiValue> st = style(kv);
        st.put("width", UiValue.of(w));
        st.put("height", UiValue.of(h));
        return DocumentParts.node(id, "Box", Map.of(), st, List.of());
    }

    /** An {@code Image}; {@code w == 0} keeps the sprite's natural (logical) size. */
    private static UiValue.Obj image(String id, String source, int w, int h) {
        Map<String, UiValue> st = w == 0 ? Map.of() : style("width", w, "height", h);
        return DocumentParts.node(id, "Image", Map.of("source", UiValue.of(source)), st, List.of());
    }

    private static Map<String, UiValue> style(Object... kv) {
        Map<String, UiValue> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            out.put((String) kv[i], v instanceof Number n ? UiValue.of(n.doubleValue()) : UiValue.of((String) v));
        }
        return out;
    }

    private record Layer(String name, float opacity, byte[] png) {
    }

    /** A straight-alpha PNG whose pixel {@code (x, y)} is {@code argb.applyAsInt(x, y)}. */
    private static byte[] png(int w, int h, IntBinaryOperator argb) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, argb.applyAsInt(x, y));
            }
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An OMT archive (the Texture Editor's save format) with {@code layers} bottom to top. */
    private static byte[] omt(int w, int h, Layer... layers) {
        StringBuilder manifest = new StringBuilder("{\"version\":\"1.0\",\"canvasSize\":{\"width\":" + w
            + ",\"height\":" + h + "},\"layers\":[");
        for (int i = 0; i < layers.length; i++) {
            manifest.append(i == 0 ? "" : ",").append("{\"name\":\"").append(layers[i].name())
                .append("\",\"visible\":true,\"opacity\":").append(layers[i].opacity())
                .append(",\"dataFile\":\"layer_").append(i).append(".png\"}");
        }
        manifest.append("],\"activeLayerIndex\":0}");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("manifest.json", manifest.toString().getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < layers.length; i++) {
            entries.put("layer_" + i + ".png", layers[i].png());
        }
        return zip(entries);
    }

    private static byte[] zip(Map<String, byte[]> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    // ───────────────────────────── checks ─────────────────────────────

    /**
     * Guards against two equally blank captures agreeing: the frame's unglazed texels (its left
     * corners, edge band and centre; the glaze layer covers the right half) show unfiltered.
     */
    private static void assertSpritesPainted(FidelityImage img, float scale, String name) {
        for (int colour : new int[]{TL, BL, EDGE, CENTER}) {
            int found = 0;
            for (int p : img.argb()) {
                if (p == colour) {
                    found++;
                }
            }
            assertTrue(found >= Math.max(1, Math.round(scale * scale)),
                name + ": no " + Integer.toHexString(colour) + " texels painted");
        }
    }

    /** Compares and, on a mismatch, records it in {@code failures} and writes both captures and the diff. */
    private static void compare(List<String> failures, String name, String expectedLabel, String actualLabel,
                                FidelityImage expected, FidelityImage actual, PixelTolerance tolerance) {
        PixelReport report = PixelComparator.compare(expected, actual, tolerance);
        if (!report.passed()) {
            String stem = name + "_" + actualLabel + "_vs_" + expectedLabel;
            expected.write(FAILURES.resolve(stem + "." + expectedLabel + ".png"));
            actual.write(FAILURES.resolve(stem + "." + actualLabel + ".png"));
            if (report.diff() != null) {
                report.diff().write(FAILURES.resolve(stem + ".diff.png"));
            }
            failures.add(name + ": " + actualLabel + " vs " + expectedLabel + ": " + report.summary());
        }
    }

    // ───────────────────────────── painting and readback ─────────────────────────────

    private static void paint(MasonryBackend backend, MasonryUI ui, UiDocumentView view, int frameW, int frameH,
                              int w, int h, float scale) {
        assertTrue(ui.beginFrame(frameW, frameH, 1f));
        try {
            backend.getCanvas().clear(BG);
            view.render(ui, w, h, scale, 1f);
        } finally {
            ui.endFrame();
        }
    }

    /** Unpremultiplied ARGB, rows top-down. */
    private static int[] rasterPixels(RasterMasonryBackend raster, int w, int h) {
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out[y * w + x] = raster.colorAt(x, y);
            }
        }
        return out;
    }

    /** 0xRRGGBBAA to 0xAARRGGBB; the backdrop is opaque, so premultiplied equals straight. */
    private static int[] argb(int[] rgba) {
        for (int i = 0; i < rgba.length; i++) {
            rgba[i] = rgba[i] >>> 8 | rgba[i] << 24;
        }
        return rgba;
    }

    /** Top-left {@code w x h} of a framebuffer as 0xRRGGBBAA, rows top-down. */
    private static int[] readTopDown(int framebuffer, int fbW, int fbH, boolean bottomLeft, int w, int h) {
        int previous = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        glReadPixels(0, bottomLeft ? fbH - h : 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, previous);
        int[] raw = new int[w * h];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (buf.get(i * 4) & 0xFF) << 24 | (buf.get(i * 4 + 1) & 0xFF) << 16
                | (buf.get(i * 4 + 2) & 0xFF) << 8 | (buf.get(i * 4 + 3) & 0xFF);
        }
        if (!bottomLeft) {
            return raw;
        }
        int[] out = new int[w * h];
        for (int row = 0; row < h; row++) {
            System.arraycopy(raw, (h - 1 - row) * w, out, row * w, w);
        }
        return out;
    }
}
