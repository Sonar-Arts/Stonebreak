package com.stonebreak.frozen;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** The order the frozen writers give what has none of its own (#480): by name, byte by byte of its UTF-8. */
final class FrozenOrder {

    private static final Comparator<String> BY_BYTES = (a, b) ->
        Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));

    private FrozenOrder() {
    }

    static <V> List<Map.Entry<String, V>> entries(Map<String, V> map) {
        return map.entrySet().stream().sorted(Map.Entry.comparingByKey(BY_BYTES)).toList();
    }

    static List<String> names(Collection<String> names) {
        return names.stream().sorted(BY_BYTES).toList();
    }
}
