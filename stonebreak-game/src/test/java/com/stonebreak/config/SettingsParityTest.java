package com.stonebreak.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.voxel.lighting.VertexLightSampler;
import com.stonebreak.ui.runtime.contracts.SettingsContract;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Settings} over the engine's store (OpenMason #138) against the class it replaced ({@link FrozenSettings}): the
 * same files read and written byte for byte, the same setters, the same UI contract. Meant to differ:
 * <ul>
 * <li>an unknown crosshair style in the file, which nothing could draw, becomes the default instead of being kept;
 * <li>crosshair colours in the file are brought into 0..1 like every other value;
 * <li>numbers that are not finite are ignored by every setter;
 * <li>a window size beyond an int is refused as such, where the old check saw it wrapped to one of the other sign;
 * <li>a document asking for an unknown anti-aliasing mode or tone curve is refused, not given "off" / "aces".
 * </ul>
 */
class SettingsParityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private boolean smoothLighting;

    @BeforeEach
    void rememberTheSampler() {
        smoothLighting = VertexLightSampler.isSmoothLightingEnabled(); // the old setter reaches it from any instance
    }

    @AfterEach
    void restoreTheSampler() {
        VertexLightSampler.setSmoothLightingEnabled(smoothLighting);
    }

    private static String written(FrozenSettings old) throws Exception {
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(old.toJson());
    }

    @Test
    void theDefaultsAreWrittenTheSame() throws Exception {
        assertEquals(written(FrozenSettings.defaults()), Settings.defaults().store().toJson());
    }

    @Test
    @Tag("data")
    void anyFileIsReadAndWrittenTheSame() throws Exception {
        Random random = new Random(138);
        List<String> keys = new ArrayList<>();
        FrozenSettings.defaults().toJson().fieldNames().forEachRemaining(keys::add);
        keys.add("uiBindings");
        keys.add("connectedShapes");
        int changed = 0;
        for (int round = 0; round < 3000; round++) {
            ObjectNode file = MAPPER.createObjectNode();
            for (String key : keys) {
                if (random.nextInt(4) != 0) putAny(file, key, random);
            }
            FrozenSettings old = FrozenSettings.defaults();
            old.apply(file);
            Settings now = Settings.defaults();
            now.store().loadJson(file.toString());
            String expected = written(old);
            assertEquals(expected, now.store().toJson(), () -> "from " + file);
            assertSameGetters(old, now);
            if (!expected.equals(written(FrozenSettings.defaults()))) changed++;
        }
        assertTrue(changed > 2900, "the files say something");
    }

    private static void putAny(ObjectNode file, String key, Random random) {
        boolean colour = key.startsWith("crosshairColor");
        switch (random.nextInt(colour ? 3 : 9)) {
            case 0 -> file.put(key, random.nextFloat());
            case 1 -> file.put(key, random.nextBoolean());
            case 2 -> file.putNull(key);
            case 3 -> file.put(key, random.nextInt(600) - 100);
            case 4 -> file.put(key, random.nextInt());
            case 5 -> file.put(key, random.nextDouble() * 400 - 50);
            case 6 -> file.put(key, random.nextLong());
            case 7 -> {
                if (key.equals("uiBindings")) {
                    ObjectNode bindings = file.putObject(key);
                    bindings.putArray("ui.submit").add("key:" + random.nextInt(300)).add(5).add("pad:0");
                    bindings.putArray("ui.none");
                    bindings.put("ui.bad", 3);
                } else {
                    file.putArray(key).add(1);
                }
            }
            default -> file.put(key, text(key, random));
        }
    }

    private static final String[] TEXTS = {"", " \t", "off", "FXAA", "smaa", "Taa", "msaa", "aces", "AgX", "LOW", "low",
        "MEDIUM", "HIGH", "ultra", "ULTRA", "localhost", "Zoë \"quoted\" \\ \n\u0001 日本", "Player"};

    private static String text(String name, Random random) {
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith("crosshairstyle")) {
            String[] styles = {"SIMPLE_CROSS", "DOT", "CIRCLE", "SQUARE", "T_SHAPE", "PLUS_DOT"};
            return styles[random.nextInt(styles.length)];
        }
        return TEXTS[random.nextInt(TEXTS.length)];
    }

    @Test
    void anySetterSequenceEndsTheSame() throws Exception {
        List<Method> setters = Arrays.stream(FrozenSettings.class.getMethods())
            .filter(m -> m.getName().startsWith("set"))
            .sorted(Comparator.comparing(Method::getName)).toList();
        assertTrue(setters.size() > 40);
        FrozenSettings old = FrozenSettings.defaults();
        Settings now = Settings.defaults();
        Random random = new Random(139);
        for (int step = 0; step < 20_000; step++) {
            Method setter = setters.get(random.nextInt(setters.size()));
            Class<?>[] types = setter.getParameterTypes();
            Object[] args = new Object[types.length];
            for (int i = 0; i < args.length; i++) args[i] = argument(setter.getName(), types[i], random);
            setter.invoke(old, args);
            Settings.class.getMethod(setter.getName(), types).invoke(now, args);
            assertSameGetters(old, now);
            if (step % 50 == 0) assertEquals(written(old), now.store().toJson());
        }
    }

    private static Object argument(String setter, Class<?> type, Random random) {
        if (type == boolean.class) return random.nextBoolean();
        if (type == int.class) {
            return setter.equals("setResolutionByIndex") ? random.nextInt(10) - 1
                : random.nextInt(20) == 0 ? random.nextInt() : random.nextInt(500) - 50;
        }
        if (type == float.class) return random.nextInt(3) == 0 ? random.nextFloat() * 90 - 10 : random.nextFloat() * 3;
        if (type == Map.class) return random.nextInt(4) == 0 ? null : Map.of("ui.submit", List.of("key:" + random.nextInt(9)));
        return random.nextInt(12) == 0 && !setter.equals("setCrosshairStyle") ? null : text(setter, random);
    }

    private static void assertSameGetters(FrozenSettings old, Settings now) throws Exception {
        for (Method getter : GETTERS) {
            Object expected = getter.invoke(old), actual = Settings.class.getMethod(getter.getName()).invoke(now);
            if (expected instanceof int[][] sizes) {
                assertEquals(Arrays.deepToString(sizes), Arrays.deepToString((int[][]) actual));
            } else {
                assertEquals(expected, actual, getter.getName());
            }
        }
    }

    private static final List<Method> GETTERS = Arrays.stream(FrozenSettings.class.getMethods())
        .filter(m -> m.getParameterCount() == 0 && m.getDeclaringClass() == FrozenSettings.class)
        .filter(m -> m.getName().matches("(get|is).*|antiAliasingMode|toneMappingMode") && !m.getName().equals("getInstance"))
        .toList();

    @Test
    void theUiContractIsTheSame() {
        assertEquals(FrozenSettingsContract.TYPE, SettingsContract.TYPE);
        assertEquals(FrozenSettingsContract.PARTIAL, SettingsContract.PARTIAL);
        assertEquals(List.copyOf(FrozenSettingsContract.fields().keySet()), List.copyOf(SettingsContract.fields().keySet()));
        assertEquals(FrozenSettingsContract.liveFields(), SettingsContract.liveFields());
        assertEquals(FrozenSettingsContract.read(FrozenSettings.defaults()), SettingsContract.read(Settings.defaults()));
    }

    private static List<UiValue> candidates() {
        List<UiValue> out = new ArrayList<>(List.of(UiValue.NULL, UiValue.TRUE, UiValue.FALSE));
        for (double n : new double[] {-1, -0.1, 0, 0.05, 0.1, 0.25, 0.3, 0.5, 0.7, 1, 1.1, 2, 2.01, 3, 3.5, 4, 8, 9, 16, 24,
            25, 30, 48, 64, 65, 100, 128, 150, 160, 161, 239, 240, 260, 261, 319, 320, 384, 385, 1920, 3e9, -3e9}) {
            out.add(UiValue.of(n));
        }
        for (String s : TEXTS) out.add(UiValue.of(s));
        for (String s : new String[] {"DOT", "dot", "PLUS_DOT"}) out.add(UiValue.of(s));
        return out;
    }

    @Test
    void documentsAreToldTheSameAndWriteTheSame() throws Exception {
        for (String field : FrozenSettingsContract.fields().keySet()) {
            for (UiValue value : candidates()) {
                String expected = FrozenSettingsContract.problem(field, value);
                String actual = SettingsContract.problem(field, value);
                if (field.equals("antiAliasing") || field.equals("toneMapping")) {
                    if (value instanceof UiValue.Str s) {
                        assertNull(expected);
                        boolean known = choices(field).contains(s.value());
                        assertEquals(known, actual == null, field + " = " + value);
                        if (!known) continue;
                    }
                }
                if (field.startsWith("window") && value instanceof UiValue.Num n && Math.abs(n.value()) == 3e9) {
                    assertTrue(actual.endsWith(n.value() > 0 ? "is too large" : field.equals("windowWidth")
                        ? "must be at least 320" : "must be at least 240"), actual);
                    continue;
                }
                assertEquals(expected, actual, field + " = " + value);

                FrozenSettings old = FrozenSettings.defaults();
                Settings now = Settings.defaults();
                List<String> oldPushed = new ArrayList<>(), pushed = new ArrayList<>();
                assertEquals(FrozenSettingsContract.setLive(old, field, value, (f, s) -> oldPushed.add(f)),
                    SettingsContract.setLive(now, field, value, (f, s) -> pushed.add(f)), field + " = " + value);
                assertEquals(oldPushed, pushed);
                assertEquals(written(old), now.store().toJson(), field + " = " + value);
                if (expected != null || value instanceof UiValue.Null) continue;
                UiValue.Obj partial = new UiValue.Obj(Map.of(field, value));
                old = FrozenSettings.defaults();
                now = Settings.defaults();
                FrozenSettingsContract.write(old, partial);
                SettingsContract.write(now, partial);
                assertEquals(written(old), now.store().toJson(), field + " = " + value);
            }
        }
        assertNotNull(SettingsContract.problem("noSuchSetting", UiValue.of(1)));
    }

    private static List<String> choices(String field) {
        return List.of(field.equals("antiAliasing") ? Settings.ANTI_ALIASING_MODES : Settings.TONE_MAPPINGS);
    }

    @Test
    void theIntendedDifferences() throws Exception {
        Settings now = Settings.defaults();
        now.store().loadJson("{\"crosshairStyle\": \"STAR\", \"crosshairColorR\": 7}");
        assertEquals("SIMPLE_CROSS", now.getCrosshairStyle());
        assertEquals(1f, now.getCrosshairColorR());
        now.setMasterVolume(0.25f);
        now.setMasterVolume(Float.NaN);
        now.setUiTextScale(2f);
        now.setUiTextScale(Float.POSITIVE_INFINITY);
        assertEquals(0.25f, now.getMasterVolume());
        assertEquals(2f, now.getUiTextScale());
        assertEquals("anti-aliasing must be one of off, fxaa, smaa, taa",
            SettingsContract.problem("antiAliasing", UiValue.of("msaa")));
    }
}
