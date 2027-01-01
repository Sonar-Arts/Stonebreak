package com.stonebreak.frozen;

import com.stonebreak.format.sbo.SBOParseResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** The shipped SBOs, read the way the old registries read them: by file name, without what has no gameProperties. */
public final class FrozenFiles {

    public record Entry(String objectId, String displayName, FrozenGameplay.GameProperties properties, SBOParseResult sboData) {
        public int numericId() { return properties.numericId(); }
    }

    static final FrozenFiles BLOCKS = new FrozenFiles("blocks"), ITEMS = new FrozenFiles("items");

    private final Map<String, Entry> byObjectId = new LinkedHashMap<>();

    private FrozenFiles(String folder) {
        try (Stream<Path> all = Files.list(Path.of("src/main/resources/sbo").resolve(folder))) {
            List<Path> files = all.filter(p -> p.toString().endsWith(".sbo")).sorted((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString())).toList();
            for (Path p : files) {
                SBOParseResult sbo = SBOParseResult.read(p);
                FrozenGameplay.GameProperties gp = FrozenGameplay.of(sbo).gameProperties();
                if (gp != null) byObjectId.put(sbo.getObjectId(), new Entry(sbo.getObjectId(), sbo.getObjectName(), gp, sbo));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Optional<Entry> get(String objectId) { return Optional.ofNullable(byObjectId.get(objectId)); }

    public Collection<Entry> all() { return byObjectId.values(); }

    static String sboNameToEnumName(String objectId) {
        int colon = objectId.indexOf(':');
        String local = colon >= 0 ? objectId.substring(colon + 1) : objectId;
        return local.toUpperCase();
    }

    static com.stonebreak.items.ItemCategory parseCategoryOrDefault(String raw) {
        if (raw == null || raw.isBlank()) return com.stonebreak.items.ItemCategory.TOOLS;
        try {
            return com.stonebreak.items.ItemCategory.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return com.stonebreak.items.ItemCategory.TOOLS;
        }
    }
}
