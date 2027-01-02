package com.stonebreak.network;

import java.lang.reflect.Array;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * A packet's fields as text that C++ can write too: {@code name=value} in the record's order. Whole numbers are decimal, floats and
 * doubles the hex of their bits, bytes {@code 0x} and hex, texts quoted with everything but plain ASCII as {@code \\u},
 * lists and arrays in {@code []}, records in {@code {}}, enums by name.
 */
final class PacketWords {

    private PacketWords() {}

    static String fields(Record record) {
        return String.join(" ", parts(record));
    }

    static String text(String s) {
        if (s == null) return "null";
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c >= ' ' && c <= '~') out.append(c);
            else out.append(String.format("\\u%04x", (int) c));
        }
        return out.append('"').toString();
    }

    private static List<String> parts(Record record) {
        List<String> parts = new ArrayList<>();
        for (RecordComponent part : record.getClass().getRecordComponents()) {
            try {
                part.getAccessor().setAccessible(true);
                parts.add(part.getName() + "=" + value(part.getAccessor().invoke(record)));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return parts;
    }

    private static String value(Object v) {
        return switch (v) {
            case null -> "null";
            case String s -> text(s);
            case Float f -> HexFormat.of().toHexDigits(Float.floatToRawIntBits(f));
            case Double d -> HexFormat.of().toHexDigits(Double.doubleToRawLongBits(d));
            case byte[] bytes -> "0x" + HexFormat.of().formatHex(bytes);
            case Enum<?> e -> e.name();
            case List<?> list -> list(list);
            case Record record -> "{" + String.join(",", parts(record)) + "}";
            default -> {
                if (!v.getClass().isArray()) yield v.toString();
                List<Object> all = new ArrayList<>();
                for (int i = 0; i < Array.getLength(v); i++) all.add(Array.get(v, i));
                yield list(all);
            }
        };
    }

    private static String list(List<?> all) {
        return "[" + String.join(",", all.stream().map(PacketWords::value).toList()) + "]";
    }
}
