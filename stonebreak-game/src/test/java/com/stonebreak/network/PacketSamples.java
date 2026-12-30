package com.stonebreak.network;

import com.openmason.engine.net.Packet;
import com.stonebreak.network.packet.world.CubeDataS2C;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Packets built from a seed: the same seed gives the same packet, so its bytes can be compared with recorded ones. */
final class PacketSamples {

    private static final String LETTERS = "abz09_ :^=,\u00e9\u20ac\ud83d\ude00";

    private PacketSamples() {}

    /** A packet of {@code type}, or null when this seed gives values it refuses. */
    static Packet of(Class<?> type, long seed) {
        Object value = value(type, type, new Random(seed), 0);
        return value instanceof Packet p ? p : null;
    }

    /** A cube batch large enough to be compressed. */
    static CubeDataS2C cubes(long seed) {
        Random rnd = new Random(seed);
        List<CubeDataS2C.CubeRecord> cubes = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            byte[] bytes = new byte[2000 + rnd.nextInt(2000)];
            for (int k = 0; k < bytes.length; k++) bytes[k] = (byte) (rnd.nextInt(8) == 0 ? rnd.nextInt() : k / 300);
            cubes.add(new CubeDataS2C.CubeRecord(rnd.nextLong() >> 20, -3 + i, rnd.nextInt(), bytes,
                new int[] {i, 32767}, new String[] {"lit^facing=EAST", ""}));
        }
        return new CubeDataS2C(List.of(new CubeDataS2C.Column(-1, 1L << 40, new byte[] {1, 2, 3})), cubes);
    }

    private static Object value(Class<?> type, Type generic, Random rnd, int depth) {
        if (depth > 6) return null;
        if (type == int.class || type == Integer.class) return number(rnd);
        if (type == long.class || type == Long.class) return rnd.nextInt(3) == 0 ? rnd.nextLong() : (long) number(rnd);
        if (type == short.class || type == Short.class) return (short) rnd.nextInt();
        if (type == byte.class || type == Byte.class) return (byte) rnd.nextInt(rnd.nextBoolean() ? 4 : 256);
        if (type == float.class || type == Float.class) return (rnd.nextFloat() - 0.5f) * 300f;
        if (type == double.class || type == Double.class) return (rnd.nextDouble() - 0.5) * (rnd.nextBoolean() ? 300 : 3e9);
        if (type == boolean.class || type == Boolean.class) return rnd.nextBoolean();
        if (type == String.class) return text(rnd);
        if (type.isArray()) {
            Object array = Array.newInstance(type.getComponentType(), 3 * rnd.nextInt(4));
            for (int i = 0; i < Array.getLength(array); i++)
                Array.set(array, i, value(type.getComponentType(), type.getComponentType(), rnd, depth + 1));
            return array;
        }
        if (type.isEnum()) return type.getEnumConstants()[rnd.nextInt(type.getEnumConstants().length)];
        if (List.class.isAssignableFrom(type)) {
            List<Object> list = new ArrayList<>();
            if (generic instanceof ParameterizedType p) {
                Type of = p.getActualTypeArguments()[0];
                Class<?> raw = of instanceof ParameterizedType inner ? (Class<?>) inner.getRawType() : (Class<?>) of;
                for (int i = 1 + rnd.nextInt(3); i > 0; i--) {
                    Object element = value(raw, of, rnd, depth + 1);
                    if (element == null) return null;
                    list.add(element);
                }
            }
            return list;
        }
        if (!type.isRecord()) return null;
        try {
            RecordComponent[] parts = type.getRecordComponents();
            Class<?>[] types = new Class<?>[parts.length];
            Object[] args = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) {
                types[i] = parts[i].getType();
                args[i] = value(types[i], parts[i].getGenericType(), rnd, depth + 1);
            }
            Constructor<?> canonical = type.getDeclaredConstructor(types);
            canonical.setAccessible(true);
            return canonical.newInstance(args);
        } catch (ReflectiveOperationException | RuntimeException refused) {
            return null;
        }
    }

    private static int number(Random rnd) {
        return switch (rnd.nextInt(4)) {
            case 0 -> rnd.nextInt(3);
            case 1 -> rnd.nextInt(300);
            case 2 -> -rnd.nextInt(5000);
            default -> rnd.nextInt();
        };
    }

    private static String text(Random rnd) {
        int[] letters = LETTERS.codePoints().toArray();
        StringBuilder s = new StringBuilder();
        for (int i = rnd.nextInt(14); i > 0; i--) s.appendCodePoint(letters[rnd.nextInt(letters.length)]);
        return s.toString();
    }
}
