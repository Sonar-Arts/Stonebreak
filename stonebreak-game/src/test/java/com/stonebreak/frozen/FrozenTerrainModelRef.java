package com.stonebreak.frozen;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public record FrozenTerrainModelRef(String path, String contentId) {

    /**
     * The model of worlds saved without one (every Daedalus world before 2026-11-19): DaedalusTGM-Exp v4 (EXP-1). v4 was
     * removed from the game on 2026-11-19, so such a world runs the default model with a notice
     * ({@code TerrainModels#resolve}); the value stays the world's honest record of what made its explored area.
     */
    public static final FrozenTerrainModelRef LEGACY = new FrozenTerrainModelRef("checkpoints/v4", "");

    /** Longest path / content id accepted from a save or the network (a path, a sha256 hex). */
    public static final int MAX_CHARS = 512;

    public FrozenTerrainModelRef {
        path = path == null ? "" : path.trim().replace('\\', '/');
        contentId = contentId == null ? "" : contentId.trim();
        if (path.isEmpty()) {
            throw new IllegalArgumentException("a terrain model needs a path");
        }
    }

    /** A persisted value: {@code path} (null/blank = {@link #LEGACY}, a world saved before models were recorded). */
    public static FrozenTerrainModelRef parse(String path, String contentId) {
        if (path == null || path.isBlank()) {
            return LEGACY;
        }
        return new FrozenTerrainModelRef(path, contentId);
    }

    /** {@code ref}, or {@link #LEGACY} when null. */
    public static FrozenTerrainModelRef orLegacy(FrozenTerrainModelRef ref) {
        return ref == null ? LEGACY : ref;
    }

    /** True for a release (it has a content id). */
    public boolean isRelease() {
        return !contentId.isEmpty();
    }

    /** The folder's last name ({@code exp2-r3}, {@code world_exp2f}): what the player is told. */
    public String displayName() {
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int slash = p.lastIndexOf('/');
        String name = slash >= 0 ? p.substring(slash + 1) : p;
        return contentId.isEmpty() ? name : name + " (" + contentId.substring(0, Math.min(12, contentId.length())) + ")";
    }
}
