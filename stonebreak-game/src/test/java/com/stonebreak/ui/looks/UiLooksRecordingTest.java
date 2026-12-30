package com.stonebreak.ui.looks;

import com.openmason.engine.format.omui.OmuiArchive;
import com.openmason.engine.format.omui.UiDocument;
import com.openmason.engine.format.omui.UiManifest;
import com.openmason.engine.format.omui.UiNode;
import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.format.omui.io.CanonicalJson;
import com.openmason.engine.ui.masonry.MPainter;
import com.openmason.engine.ui.masonry.MStyle;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.rendering.RasterMasonryBackend;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiRect;
import com.openmason.engine.ui.runtime.UiRuntimeContext;
import com.openmason.engine.ui.runtime.paint.UiPaintHost;
import com.openmason.engine.ui.theme.UiTheme;
import com.openmason.engine.ui.theme.UiThemeWidget;
import com.openmason.engine.ui.theme.UiThemes;
import com.stonebreak.ui.UiWallClock;
import com.stonebreak.ui.runtime.GameUiProviders;
import com.stonebreak.ui.runtime.GameUiResources;
import com.stonebreak.ui.theme.StonebreakUiTheme;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Pictures of everything the game paints itself in its UI documents: the theme's surfaces, symbols and widgets, and the draw
 * providers an editor's preview has. {@code looks.lua} of the plugin ({@code META-INF/openmason/ui}) paints the same for the C++
 * editor, and OpenMason's {@code editor_uidoc_looks_test.cpp} holds it to these pictures (a copy of
 * {@code src/test/resources/ui/looks}, together with the plugin's files).
 *
 * <p>This fails when the game paints something else than was recorded. Then {@code looks.lua} has to follow, and the pictures are
 * made anew with {@code -Dstonebreak.ui.looks.write=true} and copied to OpenMason.
 */
class UiLooksRecordingTest {

    private static final Path FOLDER = Path.of("src", "test", "resources", "ui", "looks");
    private static final int WIDTH = 720;
    private static final int BACKDROP = 0xFF203040;
    private static final double SECONDS = 12.34;

    private final UiTheme theme = UiThemes.compose(UiThemes.neutral(), List.of(new StonebreakUiTheme()));
    private final Map<String, UiPaintHost.UiDrawProvider> providers = GameUiProviders.skiaOnly();

    /** One thing painted in its place on a sheet. */
    private record Case(String kind, String name, float x, float y, float w, float h, float scale, int color, boolean shadow,
                        Map<String, UiValue> props, Map<String, UiValue> style, List<String> classes, List<String> states) {
        UiValue wire() {
            Map<String, UiValue> out = new LinkedHashMap<>();
            out.put("kind", UiValue.of(kind));
            out.put("name", UiValue.of(name));
            out.put("rect", new UiValue.Arr(List.of(UiValue.of(x), UiValue.of(y), UiValue.of(w), UiValue.of(h))));
            out.put("scale", UiValue.of(scale));
            if (kind.equals("symbol")) {
                out.put("color", UiValue.of(color & 0xFFFFFFFFL));
                out.put("shadow", UiValue.of(shadow ? MStyle.TEXT_SHADOW & 0xFFFFFFFFL : 0));
            }
            if (!props.isEmpty()) out.put("props", new UiValue.Obj(props));
            if (!style.isEmpty()) out.put("customs", new UiValue.Obj(style));
            if (!classes.isEmpty()) out.put("classes", texts(classes));
            if (!states.isEmpty()) out.put("states", texts(states));
            return new UiValue.Obj(out);
        }

        private static UiValue texts(List<String> list) {
            return new UiValue.Arr(list.stream().map(s -> (UiValue) UiValue.of(s)).toList());
        }
    }

    /** Puts cases beside each other, each kind of size once at whole pixels and once, larger, between them. */
    private static final class Sheet {
        final List<Case> cases = new ArrayList<>();
        float x = 12;
        float y = 12;
        float row;

        void add(String kind, String name, float w, float h, int color, boolean shadow, Map<String, UiValue> props,
                 Map<String, UiValue> style, List<String> classes, List<String> states) {
            for (float scale : new float[]{1f, 1.5f}) {
                float cw = w * scale;
                float ch = h * scale;
                if (x + cw + 24 > WIDTH) {
                    x = 12;
                    y += (float) Math.ceil(row) + 24;
                    row = 0;
                }
                float off = scale == 1f ? 0f : 0.4f;
                cases.add(new Case(kind, name, x + off, y + off, cw, ch, scale, color, shadow, props, style, classes, states));
                x += (float) Math.ceil(cw) + 24;
                row = Math.max(row, ch);
            }
        }

        int height() {
            return (int) Math.ceil(y + row) + 24;
        }
    }

    @Test
    void theGameStillPaintsWhatIsRecorded() throws IOException {
        Map<String, UiValue> sheets = new LinkedHashMap<>();
        try (UiWallClock.Restore ignored = UiWallClock.pinScoped(SECONDS, 1)) {
            for (Map.Entry<String, Sheet> e : List.of(Map.entry("surfaces", surfaces()), Map.entry("symbols", symbols()),
                    Map.entry("widgets", widgets()), Map.entry("providers", providers()), Map.entry("battle", battle()))) {
                record(e.getKey(), e.getValue(), sheets);
            }
        }
        Map<String, UiValue> all = new LinkedHashMap<>();
        all.put("backdrop", UiValue.of(BACKDROP & 0xFFFFFFFFL));
        all.put("seconds", UiValue.of(SECONDS));
        all.put("millis", UiValue.of(UiWallClock.PINNED_EPOCH_MILLIS + (long) (SECONDS * 1000)));
        all.put("sheets", new UiValue.Obj(sheets));
        String text = new String(CanonicalJson.write(new UiValue.Obj(all)), StandardCharsets.UTF_8).strip() + "\n";
        Path file = FOLDER.resolve("looks.json");
        if (write()) Files.writeString(file, text);
        assertEquals(text, Files.readString(file).replace("\r\n", "\n"));
    }

    private static boolean write() throws IOException {
        if (!Boolean.getBoolean("stonebreak.ui.looks.write")) return false;
        Files.createDirectories(FOLDER);
        return true;
    }

    private Sheet surfaces() {
        Sheet s = new Sheet();
        for (String name : theme.surfaceNames()) {
            if (name.indexOf(':') >= 0) plain(s, "surface", name, 88, 40);
        }
        plain(s, "surface", "stonebreak:hotbar", 300, 48);
        plain(s, "surface", "stonebreak:tab", 9, 7);
        plain(s, "surface", "slot", 40, 40); // by its old name
        return s;
    }

    private Sheet symbols() {
        Sheet s = new Sheet();
        for (String name : theme.symbolNames()) {
            if (name.indexOf(':') < 0) continue;
            for (int color : new int[]{MStyle.TEXT_PRIMARY, 0x80CC2222}) {
                s.add("symbol", name, 24, 24, color, color == MStyle.TEXT_PRIMARY, Map.of(), Map.of(), List.of(), List.of());
            }
            s.add("symbol", name, 40, 18, MStyle.TEXT_ACCENT, false, Map.of(), Map.of(), List.of(), List.of());
        }
        return s;
    }

    private Sheet widgets() {
        Sheet s = new Sheet();
        String slot = "stonebreak:ItemSlot";
        Map<String, UiValue> selected = Map.of("stack", object("selected", UiValue.of(true)));
        s.add("widget", slot, 40, 40, 0, false, Map.of(), Map.of(), List.of(), List.of());
        s.add("widget", slot, 40, 40, 0, false, Map.of(), Map.of(), List.of(), List.of("hover"));
        s.add("widget", slot, 40, 40, 0, false, selected, Map.of(), List.of(), List.of());
        s.add("widget", slot, 40, 40, 0, false, selected, Map.of(), List.of("skinned"), List.of("hover"));
        s.add("widget", "ItemSlot", 32, 44, 0, false, Map.of("provider", UiValue.of("p")), Map.of(), List.of(), List.of("hover"));
        return s;
    }

    private Sheet providers() {
        Sheet s = new Sheet();
        for (double fuel : new double[]{0, 0.12, 0.45, 0.8, 1}) {
            UiValue params = object("fuel", UiValue.of(fuel), "progress", UiValue.of(1 - fuel), "cooking", UiValue.of(fuel < 0.2));
            provider(s, "stonebreak:furnace-crucible", 200, 152, params);
            provider(s, "stonebreak:furnace-progress", 200, 152, params);
        }
        provider(s, "stonebreak:furnace-crucible", 200, 160, object("slotSize", UiValue.of(48), "slotGap", UiValue.of(4)));
        provider(s, "stonebreak:furnace-progress", 200, 160, null);
        for (String emoji : List.of("banana", "sword", "swords_crossed", "rage", "rampage", "skull_crusher", "problem", "nobody")) {
            provider(s, "stonebreak:chat-emoji", 40, 22, object("emoji", UiValue.of(emoji)));
        }
        provider(s, "stonebreak:dirt-backdrop", 150, 90, null);
        provider(s, "stonebreak:dirt-backdrop", 70, 50, object("tileScale", UiValue.of(2)));
        provider(s, "stonebreak:wood-panel", 150, 90, null);
        provider(s, "stonebreak:ability-icon", 24, 24, object("path", UiValue.of("/ui/abilities/berserker/Rampage.png")));
        provider(s, "stonebreak:ability-icon", 36, 24, object("path", UiValue.of("/ui/abilities/ranger/Snare.png")));
        provider(s, "stonebreak:ability-icon", 24, 24, object("path", UiValue.of("")));
        provider(s, "stonebreak:pips", 100, 16, object("count", UiValue.of(5), "filled", UiValue.of(3)));
        provider(s, "stonebreak:pips", 100, 16, object("shape", UiValue.of("diamond"), "count", UiValue.of(4), "filled", UiValue.of(2),
            "size", UiValue.of(11), "gap", UiValue.of(3), "color", UiValue.of("#3366CC"), "dim", UiValue.of("#11224480")));
        provider(s, "stonebreak:pips", 20, 16, null);
        for (String status : List.of("pending", "running", "done", "failed", "skipped")) {
            provider(s, "stonebreak:setup-icon", 34, 26, object("status", UiValue.of(status), "angle", UiValue.of(77)));
        }
        provider(s, "stonebreak:screen-vignette", 200, 112, object("intensity", UiValue.of(1)));
        provider(s, "stonebreak:screen-vignette", 200, 112, object("vignette", UiValue.of(0.4), "color", UiValue.of("#2266FF"),
            "inner", UiValue.of(0.2)));
        Map<String, UiValue> style = new LinkedHashMap<>();   // Map.of has another order in every JVM, and the text keeps it
        style.put("--vignette-inner", UiValue.of(0.7));
        style.put("--vignette-color", UiValue.of("#22AA44"));
        s.add("provider", "stonebreak:screen-vignette", 200, 112, 0, false, Map.of("params", object("intensity", UiValue.of(0.7))),
            style, List.of(), List.of());
        provider(s, "stonebreak:class-gauge", 60, 30, object("classId", UiValue.of("berserker")));
        provider(s, "stonebreak:intro-video", 60, 30, null);
        provider(s, "stonebreak:terrain-map", 90, 60, null);
        Set<String> shown = new TreeSet<>(Set.of("stonebreak:battle-hud")); // has a sheet of its own
        s.cases.forEach(c -> shown.add(c.name));
        assertEquals(new TreeSet<>(providers.keySet()), shown, "every provider of a preview is recorded");
        return s;
    }

    private Sheet battle() {
        Sheet s = new Sheet();
        for (int[] window : new int[][]{{1280, 720}, {1920, 1080}, {900, 500}}) {
            piece(s, "command", 250, 216, window);
            piece(s, "party", 430, 140, window);
            piece(s, "enemy", 420, 92, window);
            piece(s, "mode", 84, 22, window);
        }
        piece(s, "command", 160, 90, new int[]{1280, 720});
        piece(s, "party", 220, 90, new int[]{1280, 720});
        piece(s, "enemy", 180, 60, new int[]{1280, 720});
        for (String layers : List.of("underlays", "overlays", "topmost")) piece(s, layers, 40, 20, new int[]{640, 360});
        return s;
    }

    private static void piece(Sheet s, String piece, float w, float h, int[] window) {
        provider(s, "stonebreak:battle-hud", w, h, object("piece", UiValue.of(piece), "w", UiValue.of(window[0]), "h", UiValue.of(window[1])));
    }

    private static void plain(Sheet s, String kind, String name, float w, float h) {
        s.add(kind, name, w, h, 0, false, Map.of(), Map.of(), List.of(), List.of());
    }

    private static void provider(Sheet s, String name, float w, float h, UiValue params) {
        s.add("provider", name, w, h, 0, false, params == null ? Map.of() : Map.of("params", params), Map.of(), List.of(), List.of());
    }

    private static UiValue object(Object... pairs) {
        Map<String, UiValue> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], (UiValue) pairs[i + 1]);
        return new UiValue.Obj(out);
    }

    // ── painting ───────────────────────────────────────────────────────────

    private void record(String name, Sheet sheet, Map<String, UiValue> into) throws IOException {
        int height = sheet.height();
        List<UiNode> nodes = new ArrayList<>();
        List<UiValue> cases = new ArrayList<>();
        for (int i = 0; i < sheet.cases.size(); i++) {
            Case c = sheet.cases.get(i);
            cases.add(c.wire());
            nodes.add(new UiNode("c" + i, null, c.kind.equals("widget") ? c.name : "DrawProvider", 1, c.classes, c.props, c.style, null,
                List.of(), null, List.of(), Map.of()));
        }
        OmuiArchive document = OmuiArchive.of(UiManifest.create("test:looks", UiManifest.DocumentKind.SCREEN, "Looks"),
            new UiDocument(UiNode.of("root", "Box", nodes), List.of(), null, null, Map.of()));
        UiDocumentInstance ui = UiDocumentInstance.instantiate(document, UiRuntimeContext.basic());
        RasterMasonryBackend backend = new RasterMasonryBackend(WIDTH, height, GameUiResources.loadTypeface(), true);
        MasonryUI masonry = new MasonryUI(backend);
        int[] argb;
        try {
            backend.beginFrame(WIDTH, height, 1f);
            Canvas canvas = backend.getCanvas();
            canvas.clear(BACKDROP);
            for (int i = 0; i < sheet.cases.size(); i++) {
                UiElement e = ui.find("c" + i);
                sheet.cases.get(i).states.forEach(state -> e.setState(state, true));
                ui.update();
                paint(masonry, canvas, sheet.cases.get(i), e);
            }
            backend.endFrame();
            argb = opaque(backend.premultipliedRgba());
        } finally {
            backend.dispose();
            ui.close();
        }
        Map<String, UiValue> out = new LinkedHashMap<>();
        out.put("width", UiValue.of(WIDTH));
        out.put("height", UiValue.of(height));
        out.put("cases", new UiValue.Arr(cases));
        into.put(name, new UiValue.Obj(out));
        compare(name, height, argb);
    }

    private void paint(MasonryUI masonry, Canvas canvas, Case c, UiElement e) {
        UiRect r = new UiRect(c.x, c.y, c.w, c.h);
        int save = canvas.save();
        switch (c.kind) {
            case "surface" -> theme.surface(c.name).paint(canvas, r, c.scale);
            case "symbol" -> {
                if (c.shadow) theme.symbol(c.name).drawWithShadow(canvas, c.x, c.y, c.w, c.h, c.color, MStyle.TEXT_SHADOW);
                else theme.symbol(c.name).draw(canvas, c.x, c.y, c.w, c.h, c.color);
            }
            // the provider of a slot is a blue square here
            case "widget" -> theme.widget(c.name).painter().paint(new UiThemeWidget.Paint(masonry, canvas, e, r, c.scale,
                () -> MPainter.fillRect(canvas, c.x + 8, c.y + 8, 10, 10, 0xFF3366FF)));
            default -> {
                UiPaintHost.UiDrawProvider p = providers.get(c.name);
                assertNotNull(p, c.name);
                p.draw(canvas, e, r, c.scale);
            }
        }
        canvas.restoreToCount(save);
    }

    /** 0xRRGGBBAA to 0xAARRGGBB. */
    private static int[] opaque(int[] rgba) {
        int[] out = new int[rgba.length];
        for (int i = 0; i < out.length; i++) {
            assertEquals(255, rgba[i] & 0xFF, "nothing makes a hole in the backdrop");
            out[i] = 0xFF000000 | rgba[i] >>> 8;
        }
        return out;
    }

    private static void compare(String name, int height, int[] argb) throws IOException {
        Path file = FOLDER.resolve(name + ".png");
        if (write()) {
            BufferedImage image = new BufferedImage(WIDTH, height, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, WIDTH, height, argb, 0, WIDTH);
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(image, "png", png);
            Files.write(file, png.toByteArray());
        }
        try (InputStream in = new ByteArrayInputStream(Files.readAllBytes(file))) {
            BufferedImage image = ImageIO.read(in);
            assertEquals(height, image.getHeight(), name);
            assertArrayEquals(argb, image.getRGB(0, 0, WIDTH, height, null, 0, WIDTH), name + ".png");
        }
    }
}
