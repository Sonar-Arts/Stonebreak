package com.stonebreak.frozen;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * Resolves the tile covering a world column. Production code always wires
 * {@link FrozenTileCache} (hard dependency on FrozenTerrainPipe, no
 * fallback — see plan.md Phase 2). Tests inject a deterministic fake so
 * terrain-shape logic can be exercised offline without a live bridge.
 */
public interface FrozenTileSource {
    FrozenTile getTile(int worldX, int worldZ);
}
