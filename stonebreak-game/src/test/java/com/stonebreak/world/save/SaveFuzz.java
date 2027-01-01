package com.stonebreak.world.save;

import com.stonebreak.items.ItemStack;
import org.joml.Vector2f;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;

/** Random values for saves, files that are damaged in the ways files are, and everything a record has as one text to compare. */
public final class SaveFuzz {

    /** What a damaged or hand-written file could have where a value was. */
    private static final String[] TOKENS = {"null", "true", "false", "0", "-0", "-1", "1.5", "1e5", "1.0E10", "-2.5E-7", "1E400", "-1e-400", "4.9E-324", "1e", "1.", ".5", "-", "--1", "1.2.3", "NaN",
        "2147483647", "2147483648", "-2147483649", "9223372036854775807", "9223372036854775808", "99999999999999999999999", "\"\"", "\" \"", "\"x\"", "\"RAIN\"", "\"storm \"", "\"DIFFUSION\"",
        "\"one_to_two\"", "\"Zones\"", "{", "}", "[", "]", "{}", "[]", "[ ]", "{ }", ",", ":", "\"", "\\", "\\\"", "\\u0041", "\\ud83d", " ", "\n", "\t", "\u000B", "\u00A0", "\u2003", "\uFEFF",
        "\"level\": 42,", "\"x\": 3, \"y\": 4", "\"id\": 3", "\"state\": \"\",", "\"state\": \"lit\"", "\"FIRE\"", "\"MOMENTUM\"", "{\"FIRE\": 3, \"MOMENTUM\": 2, \"KINETIC\": 1.9}", "\"2026-02-29T12:00:00\"",
        "\"2024-02-29t12:00\"", "\"+12024-01-01T00:00:00.5\"", "\"-0001-12-31T23:59:59.000000001\"", "\"2024-01-01T24:00:00\"", "\"2024-01-01T12:00:00.\"", "\"2024-01-01T12:00:00.1234567890\"",
        "\"2024-1-01T12:00:00\"", "\"0000-01-01T00:00:00\"", "\"-0000-01-01T00:00:00\"", "\"12024-01-01T00:00:00\"", "\"+2024-01-01T00:00:00\"", "\"2024-01-01T12:00:\"", "\"2024-01-01T12\"", "\"2024-06-31T12:00:00\""};
    private static final String[] PIECES = {"a", "B", "Stone", " ", "\"", "\\", "\n", "\r", "\t", "\u0000", "\u001F", "\u007F", "é", "漢", "\uD83D\uDE00", "\uD83D", "\uDE00", "\u2028", "]", "}", "{", ",", ":", "/", "'", "_", "-", "."};
    private static final double[] DOUBLES = {0, -0.0, 1, -1, 100, 0.1, 1e7, 9999999, 1e-3, 0.00099999, 1e10 + 0.5, -17_179_869_184.125, Double.MIN_VALUE, 3 * Double.MIN_VALUE, Double.MIN_NORMAL, Double.MAX_VALUE, 1e23, 2e-323};
    private static final float[] FLOATS = {0, -0.0f, 1, 20, 0.1f, 1e7f, 9999999, 1e-3f, 1.0e-5f, Float.MIN_VALUE, 7 * Float.MIN_VALUE, Float.MIN_NORMAL, Float.MAX_VALUE, 3.4028235e38f, 16777216};

    public final Random random;

    public SaveFuzz(long seed) {
        random = new Random(seed + Long.getLong("stonebreak.parity.seed", 0));
    }

    /** {@code n}, or so many times more with {@code -Dstonebreak.parity.times}: for a longer look after a change. */
    public static int rounds(int n) {
        return n * Integer.getInteger("stonebreak.parity.times", 1);
    }

    public int below(int n) {
        return random.nextInt(n);
    }

    public boolean one(int in) {
        return random.nextInt(in) == 0;
    }

    @SafeVarargs
    public final <T> T any(T... of) {
        return of[random.nextInt(of.length)];
    }

    public double real() {
        return switch (below(4)) {
            case 0 -> DOUBLES[below(DOUBLES.length)];
            case 1 -> random.nextGaussian() * 1000;
            case 2 -> (random.nextDouble() - 0.5) * Math.pow(10, below(40) - 20);
            default -> finite(Double.longBitsToDouble(random.nextLong()));
        };
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 12.5;
    }

    public float single() {
        return switch (below(3)) {
            case 0 -> FLOATS[below(FLOATS.length)];
            case 1 -> (float) random.nextGaussian() * 100;
            default -> {
                float v = Float.intBitsToFloat(random.nextInt());
                yield Float.isFinite(v) ? v : 3.5f;
            }
        };
    }

    public int whole() {
        return switch (below(4)) {
            case 0 -> any(0, 1, -1, Integer.MAX_VALUE, Integer.MIN_VALUE);
            case 1 -> random.nextInt();
            default -> below(200);
        };
    }

    public long large() {
        return one(2) ? random.nextLong() : any(0L, 1L, -1L, Long.MAX_VALUE, Long.MIN_VALUE, 42L);
    }

    /** At least one character, which may be any. */
    public String text() {
        StringBuilder out = new StringBuilder();
        for (int n = 1 + below(6); n > 0; n--) out.append(one(3) ? PIECES[below(PIECES.length)] : any("x", "Name", "berserker:p0:0", "mining", "COW", "7"));
        return out.toString();
    }

    /** A name as the game has them. */
    public String name() {
        return any("mining", "logging", "level", "xp", "proficiency.one_handed", "berserker:p0:0", "ranger", "tough", "Zeal", "a", "b") + (one(2) ? "" : below(20));
    }

    public LocalDateTime time() {
        long second = one(3) ? any(0L, -1L, 253402300800L, -62167219200L, -62198755200L, 31556889832780799L, -31557014135596800L) : random.nextLong(-100_000_000_000L, 400_000_000_000L);
        return LocalDateTime.ofEpochSecond(second, one(2) ? 0 : any(1, 500_000_000, 123_456_000, 999_999_999, 120), ZoneOffset.UTC);
    }

    /** The file after something happened to it. */
    public byte[] damaged(byte[] file) {
        byte[] out = file;
        for (int n = 1 + below(3); n > 0; n--) out = once(out);
        return out;
    }

    private byte[] once(byte[] f) {
        if (f.length == 0) return f;
        int at = below(f.length);
        switch (below(9)) {
            case 0: return Arrays.copyOf(f, at);
            case 1: return joined(f, 0, at, new byte[0], Math.min(f.length, at + 1 + below(12)));
            case 2: return joined(f, 0, at, new byte[]{(byte) random.nextInt()}, at + 1);
            case 3: {
                byte[] noise = new byte[1 + below(5)];
                for (int i = 0; i < noise.length; i++) noise[i] = one(2) ? (byte) (0xC0 + below(64)) : one(2) ? (byte) (0x80 + below(64)) : any(0xE0, 0xED, 0xF0, 0xF4, 0xA0, 0x90, 0x22, 0).byteValue();
                return joined(f, 0, at, noise, at);
            }
            case 4: {
                int from = below(f.length), to = Math.min(f.length, from + below(200));
                return joined(f, 0, at, Arrays.copyOfRange(f, from, to), at); // a part of it twice
            }
            default: {
                // another value behind a colon, or anywhere
                byte[] token = TOKENS[below(TOKENS.length)].getBytes(StandardCharsets.UTF_8);
                if (!one(4)) {
                    int colon = at;
                    while (colon < f.length && f[colon] != ':') colon++;
                    if (colon < f.length) {
                        int end = colon + 1;
                        while (end < f.length && f[end] != '\n' && (f[end] != ',' || one(3))) end++;
                        return joined(f, 0, colon + 1, token, one(5) ? colon + 1 : end);
                    }
                }
                return joined(f, 0, at, token, at + below(2));
            }
        }
    }

    private static byte[] joined(byte[] f, int from, int to, byte[] between, int rest) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(f, from, to - from);
        out.writeBytes(between);
        out.write(f, rest, f.length - rest);
        return out.toByteArray();
    }

    // ---- comparing ------------------------------------------------------------------------------------------------

    /** What a call gives, or with what it fails. What Java says about a text that is no time, it says shorter. */
    public static String outcome(Callable<?> call) {
        try {
            return all(call.call());
        } catch (Exception e) {
            return "FAILS " + reason(e.getMessage());
        }
    }

    /** A reason as libstonebreak gives it: its texts end at a zero, which only a damaged file has in one. */
    public static String reason(String message) {
        return String.valueOf(message).replaceAll("(?s)Text '.*", "no time").replaceAll("\\x00[^)]*", "");
    }

    /** Everything that can be asked of a record, to the last bit, in an order of its own. */
    public static String all(Object v) {
        return switch (v) {
            case null -> "null";
            // half a surrogate pair, which only an escape in a look can make, is a question mark in every file and packet
            case String s -> new String(s.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
            case Double d -> Long.toHexString(Double.doubleToRawLongBits(d));
            case Float f -> Integer.toHexString(Float.floatToRawIntBits(f));
            case Vector3d p -> all(p.x) + " " + all(p.y) + " " + all(p.z);
            case Vector3f p -> all(p.x) + " " + all(p.y) + " " + all(p.z);
            case Vector2f p -> all(p.x) + " " + all(p.y);
            case ItemStack s -> s.getItem().getId() + "x" + s.getCount() + " " + s.getState();
            // a file that does not say when it was saved: now
            case LocalDateTime t -> Math.abs(t.toEpochSecond(ZoneOffset.UTC) - LocalDateTime.now().toEpochSecond(ZoneOffset.UTC)) < 3600 ? "now" : t.toString();
            case byte[] bytes -> Arrays.toString(bytes);
            case int[] numbers -> Arrays.toString(numbers);
            case long[] numbers -> Arrays.toString(numbers);
            case Object[] row -> list(Arrays.asList(row));
            case List<?> row -> list(row);
            case Set<?> set -> list(set.stream().map(SaveFuzz::all).sorted().toList());
            case Map<?, ?> map -> {
                Map<String, String> sorted = new TreeMap<>();
                map.forEach((key, value) -> sorted.put(all(key), all(value)));
                yield sorted.toString();
            }
            default -> v.getClass().getName().startsWith("com.stonebreak.world.save.model") ? getters(v) : v.toString();
        };
    }

    private static String list(List<?> row) {
        List<String> out = new ArrayList<>();
        for (Object v : row) out.add(all(v));
        return out.toString();
    }

    private static String getters(Object v) {
        Map<String, String> out = new TreeMap<>();
        for (Method m : v.getClass().getMethods()) {
            if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers()) || m.getDeclaringClass() == Object.class || !m.getName().matches("(get|is|has).*")) continue;
            if (m.getName().equals("hashCode")) continue;
            try {
                out.put(m.getName(), all(m.invoke(v)));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
        StringBuilder text = new StringBuilder();
        out.forEach((name, value) -> text.append(name).append(" = ").append(value).append('\n'));
        return text.toString();
    }
}
