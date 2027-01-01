package com.stonebreak.frozen;

import com.stonebreak.world.generation.NativeCubeGenerator;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.operations.WorldConfiguration;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenTileProfiles {

    private FrozenTileProfiles() {
    }

    public static final class Fine implements NativeCubeGenerator.ColumnProfiles {
        private static final int CS = WorldConfiguration.CHUNK_SIZE;
        private final FrozenTileCache tiles;
        private final FrozenTileHeights heights;
        private final FrozenTileBiomes biomes;

        public Fine(FrozenTileCache tiles, FrozenBeachRule beach, FrozenShadeOverlay shade) {
            this.tiles = tiles;
            this.heights = new FrozenTileHeights(tiles);
            this.biomes = new FrozenTileBiomes(tiles, beach, shade);
        }

        @Override
        public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                            byte[] biome, byte[] riverFlow, short[] carve) {
            byte[] surface = new byte[NativeCubeGenerator.SURFACE_SLOTS * 1024];
            java.util.Arrays.fill(surface, (byte) 0xFF);
            return fill(cx, cz, height, water, riverFloor, riverRoof, biome, riverFlow, carve, surface);
        }

        /** Also copies the tiles' surface channels (FrozenTerrainPipe v3) into their native slots; absent ones stay 255. */
        /** One thread's per-chunk planes (cleared per use, as fresh arrays; fresh ones for a re-entrant call). */
        private static final class ChunkScratch {
            final int[] h = new int[CS * CS], w = new int[CS * CS], f = new int[CS * CS], r = new int[CS * CS],
                flow = new int[CS * CS];
            final BiomeType[] b = new BiomeType[CS * CS];
            boolean inUse;

            ChunkScratch reset() {
                java.util.Arrays.fill(h, 0);
                java.util.Arrays.fill(w, 0);
                java.util.Arrays.fill(f, 0);
                java.util.Arrays.fill(r, 0);
                java.util.Arrays.fill(flow, 0);
                java.util.Arrays.fill(b, null);
                return this;
            }
        }

        private static final ThreadLocal<ChunkScratch> CHUNK_SCRATCH = ThreadLocal.withInitial(ChunkScratch::new);

        @Override
        public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                            byte[] biome, byte[] riverFlow, short[] carve, byte[] surface) {
            ChunkScratch shared = CHUNK_SCRATCH.get();
            ChunkScratch s = shared.inUse ? new ChunkScratch() : shared.reset();
            s.inUse = true;
            try {
                return fillWith(s, cx, cz, height, water, riverFloor, riverRoof, biome, riverFlow, carve, surface);
            } finally {
                s.inUse = false;
            }
        }

        private boolean fillWith(ChunkScratch s, long cx, long cz, int[] height, int[] water, int[] riverFloor,
                                 int[] riverRoof, byte[] biome, byte[] riverFlow, short[] carve, byte[] surface) {
            int[] h = s.h, w = s.w, f = s.f, r = s.r, flow = s.flow;
            BiomeType[] b = s.b;
            for (int sx = 0; sx < 2; sx++) {
                for (int sz = 0; sz < 2; sz++) {
                    int chunkX = Math.toIntExact(cx * 2 + sx);
                    int chunkZ = Math.toIntExact(cz * 2 + sz);
                    heights.populateChunkHeights(chunkX, chunkZ, h, w, f, r, flow);
                    biomes.populateChunkBiomes(chunkX, chunkZ, h, b);
                    FrozenTile tile = tiles.getTile(chunkX * CS, chunkZ * CS);   // a chunk never straddles tiles
                    for (int x = 0; x < CS; x++) {
                        for (int z = 0; z < CS; z++) {
                            int src = x * CS + z;
                            int dst = (sz * CS + z) * 32 + (sx * CS + x);
                            height[dst] = h[src];
                            water[dst] = w[src] == FrozenTile.NO_WATER ? NativeCubeGenerator.NO_WATER : w[src];
                            riverFloor[dst] = f[src];
                            riverRoof[dst] = r[src];
                            biome[dst] = (byte) (b[src] != null ? b[src].ordinal() : 0);
                            riverFlow[dst] = (byte) (flow[src] < 0 || flow[src] > 7 ? -1 : flow[src]);
                            carve[dst] = tile.carveAt(chunkX * CS + x, chunkZ * CS + z);
                        }
                    }
                    copySurface(tile, chunkX, chunkZ, sx, sz, surface);
                }
            }
            return true;
        }

        /** The tile's surface channel planes for one 16x16 chunk into the column cube's slot planes. */
        private static void copySurface(FrozenTile tile, int chunkX, int chunkZ, int sx, int sz, byte[] surface) {
            var channels = tile.surface();
            if (channels.isEmpty()) {
                return;
            }
            for (int slot = 0; slot < NativeCubeGenerator.SURFACE_SLOTS; slot++) {
                byte[] plane = channels.plane(slot);
                if (plane == null) {
                    continue;
                }
                for (int x = 0; x < CS; x++) {
                    int row = chunkX * CS + x - tile.worldI1();
                    for (int z = 0; z < CS; z++) {
                        int col = chunkZ * CS + z - tile.worldJ1();
                        surface[slot * 1024 + (sz * CS + z) * 32 + (sx * CS + x)] = plane[row * tile.width() + col];
                    }
                }
            }
        }
    }

    public static final class Coarse implements NativeCubeGenerator.ColumnProfiles {
        private static final int TOP = WorldConfiguration.MAX_Y;
        private final int lod;
        /** Tiles in SAMPLE units (block / lod). */
        private final FrozenTileSource tiles;
        /** The world's beach height band (FrozenBeachRule.of); the coarse reach is one sample. */
        private final FrozenBeachRule beach;
        /** The world's Shade overlay, at each sample's centre block. */
        private FrozenShadeOverlay shade = FrozenShadeOverlay.NONE;

        public Coarse(int lod, FrozenTileSource tiles, FrozenBeachRule beach, FrozenShadeOverlay shade) {
            this.shade = shade;
            if (lod < 2 || 32 % lod != 0) {
                throw new IllegalArgumentException("coarse lod must be 2..32 and divide 32, got " + lod);
            }
            this.lod = lod;
            this.tiles = tiles;
            this.beach = beach;
        }

        @Override
        public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                            byte[] biome, byte[] riverFlow, short[] carve) {
            byte[] surface = new byte[NativeCubeGenerator.SURFACE_SLOTS * 1024];
            java.util.Arrays.fill(surface, (byte) 0xFF);
            return fill(cx, cz, height, water, riverFloor, riverRoof, biome, riverFlow, carve, surface);
        }

        @Override
        public boolean fill(long cx, long cz, int[] height, int[] water, int[] riverFloor, int[] riverRoof,
                            byte[] biome, byte[] riverFlow, short[] carve, byte[] surface) {
            int n = 32 / lod;                                  // samples per axis in this column cube
            int si0 = Math.toIntExact(Math.floorDiv(cx * 32, lod));
            int sj0 = Math.toIntExact(Math.floorDiv(cz * 32, lod));
            FrozenTile tile = tiles.getTile(si0, sj0);
            var channels = tile.surface();
            var seaProbe = FrozenTileBiomes.seaProbe(tiles, lod);
            for (int a = 0; a < n; a++) {
                for (int b = 0; b < n; b++) {
                    int si = si0 + a, sj = sj0 + b;
                    int h = Math.max(1, Math.min(tile.heightAt(si, sj), TOP - 1));
                    short w = tile.waterLevelAt(si, sj);
                    int wv = w == FrozenTile.NO_WATER ? NativeCubeGenerator.NO_WATER : w;
                    int fl = tile.riverFloorAt(si, sj), rf = tile.riverRoofAt(si, sj);
                    short f = tile.riverFlowAt(si, sj);
                    byte flow = (byte) (f < 0 || f > 7 ? -1 : f);
                    BiomeType bt = FrozenTileBiomes.biomeAt(tile, si, sj, h, beach);
                    bt = shade.apply(bt, tile.biomeIdAt(si, sj), (long) si * lod + lod / 2, (long) sj * lod + lod / 2,
                            seaProbe);
                    byte bo = (byte) (bt != null ? bt.ordinal() : 0);
                    short cv = tile.carveAt(si, sj);
                    int src = (si - tile.worldI1()) * tile.width() + (sj - tile.worldJ1());
                    for (int x = a * lod; x < (a + 1) * lod; x++) {
                        for (int z = b * lod; z < (b + 1) * lod; z++) {
                            int dst = z * 32 + x;
                            height[dst] = h;
                            water[dst] = wv;
                            riverFloor[dst] = fl;
                            riverRoof[dst] = rf;
                            biome[dst] = bo;
                            riverFlow[dst] = flow;
                            carve[dst] = cv;
                        }
                    }
                    if (!channels.isEmpty()) {
                        for (int slot = 0; slot < NativeCubeGenerator.SURFACE_SLOTS; slot++) {
                            byte[] plane = channels.plane(slot);
                            if (plane == null) continue;
                            byte v = plane[src];
                            for (int x = a * lod; x < (a + 1) * lod; x++) {
                                for (int z = b * lod; z < (b + 1) * lod; z++) {
                                    surface[slot * 1024 + z * 32 + x] = v;
                                }
                            }
                        }
                    }
                }
            }
            return true;
        }
    }
}
