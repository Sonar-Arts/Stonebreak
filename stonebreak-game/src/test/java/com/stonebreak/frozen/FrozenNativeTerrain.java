package com.stonebreak.frozen;

import com.stonebreak.frozen.FrozenNativeCubeGenerator.TerrainScalePreset;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.BlockStateRegistry;
import com.stonebreak.world.voxel.StonebreakBlockTable;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public final class FrozenNativeTerrain {

    private FrozenNativeTerrain() {
    }

    static final int COARSE_CACHED_TILES = 32;

    public static int overviewLod(TerrainScalePreset scale) {
        double metres = scale.horizontalMetresPerBlock();
        int lod = 4;
        while (lod < 16 && lod * metres < 240.0 - 1e-6) {
            lod *= 2;
        }
        return lod;
    }

    public static FrozenNativeCubeGenerator.Config config(long seed, TerrainScalePreset scale, BlockStateRegistry states) {
        FrozenNativeCubeGenerator.Config config = new FrozenNativeCubeGenerator.Config();
        config.seed = seed;
        config.minY = WorldConfiguration.MIN_Y;
        config.maxY = WorldConfiguration.MAX_Y;
        config.seaLevel = WorldConfiguration.SEA_LEVEL;
        config.scale = scale;
        config.blockIds = FrozenNativeCubeGenerator.registryBlockIds();
        config.blockFlags = StonebreakBlockTable.flags();
        config.waterLayer = 0;
        config.stateLayer = 1;
        config.snowLayer = 2;
        config.waterSourceValue = 0; // source = 0 in the WATER layer (cv_fluid rule): ocean cubes stay empty
        for (int octant = 0; octant < 8; octant++) config.waterRiverValues[octant] = (short) (octant + 1 << 5); // VoxelLayers.riverRawValues
        BlockStateRegistry s = states != null ? states : new BlockStateRegistry();
        for (int i = 0; i < 24; i++) config.stalagmiteStates[i] = (short) (1 + i); // BlockStateRegistry.stalagmiteAnchorIds
        config.stalagmitePartStates = new short[] {25, 26};
        FrozenBlueberryBushState.Stage[] wild = FrozenBlueberryBushState.Stage.values(); // BlockStateRegistry.blueberryWildStateIds
        for (int i = 0; i < 4; i++) config.blueberryStates[i] = (short) s.idOf(new FrozenBlueberryBushState(wild[3 + i], 0).toStageString());
        return config;
    }

    public static void applyStandardShape(FrozenNativeCubeGenerator.Config config, TerrainScalePreset scale,
                                          FrozenStandardShapeVersion shape) {
        FrozenStandardShapeVersion sv = FrozenStandardShapeVersion.orCurrent(shape);
        config.standardShape = sv.number();
        if (!sv.surfaceFeatures()) {
            return;
        }
        FrozenNativeCubeGenerator.HeightCurveSpec curve = scale.heightCurve(sv.heightCurve());
        config.curveRates = curve.rates();
        config.curveKnots = curve.knots();
        config.flags |= FrozenNativeCubeGenerator.FLAG_SEA_FLOOR;
        if (!"off".equalsIgnoreCase(System.getProperty("stonebreak.boulders"))) {
            config.flags |= FrozenNativeCubeGenerator.FLAG_BOULDERS;
            config.rockBank = sv.rockBank();
        }
        if (!"off".equalsIgnoreCase(System.getProperty("stonebreak.landSurface"))) {
            config.flags |= FrozenNativeCubeGenerator.FLAG_LAND_SURFACE;
        }
        if (!"off".equalsIgnoreCase(System.getProperty("stonebreak.vegetation"))) {
            config.flags |= FrozenNativeCubeGenerator.FLAG_VEGETATION;
        }
    }

    /** What {@code create} handed to the generator. */
    public static FrozenNativeCubeGenerator.Config configOf(long seed, TerrainGeneratorType type, TerrainScalePreset scale, FrozenClimateLayout layout,
                                                            FrozenHeightCurveVersion curve, FrozenWorldFeatureVersion features,
                                                            FrozenStandardShapeVersion standard, BlockStateRegistry states,
                                                            FrozenNativeCubeGenerator.ColumnProfiles profiles) {
        FrozenWorldFeatureVersion f = FrozenWorldFeatureVersion.orCurrent(features);
        FrozenStandardShapeVersion sv = FrozenStandardShapeVersion.orCurrent(standard);
        TerrainGeneratorType t = type == null ? TerrainGeneratorType.STANDARD : type;
        TerrainScalePreset s = scale == null ? TerrainScalePreset.ONE_TO_FOUR : scale;
        FrozenClimateLayout l = FrozenClimateLayout.orDefault(layout);
        FrozenHeightCurveVersion c = FrozenHeightCurveVersion.orCurrent(curve);
        FrozenNativeCubeGenerator.Config config = config(seed, s, states);
        // The Shade (Project-Heracles): worlds created with it only, Standard and DaedalusTGM-Exp alike (the native
        // selector's dry temperate band / the chance-based overlay on the model's biomes). -Dstonebreak.shade=off: A/B.
        boolean shade = f.shade() && !"off".equalsIgnoreCase(System.getProperty("stonebreak.shade"));
        if (shade) {
            config.flags |= FrozenNativeCubeGenerator.FLAG_SHADE;
        }
        if (t == TerrainGeneratorType.DIFFUSION) {
            config.kind = FrozenNativeCubeGenerator.Kind.PROFILE;
            config.profiles = profiles;
            // Terrain-aware ravines and sinkholes from the model's carve node (TGMPipe v2 plane 6).
            config.flags |= FrozenNativeCubeGenerator.FLAG_PROFILE_CARVE;
            // Height-curve v2 worlds: a sea floor of sand, gravel, clay and rock by depth / slope / shelter.
            if (c != FrozenHeightCurveVersion.V1) {
                config.flags |= FrozenNativeCubeGenerator.FLAG_SEA_FLOOR;
            }
            // Boulders, scree and erratics: worlds created with them only (never beside a saved world's old terrain).
            // Dev A/B only (never saved): -Dstonebreak.boulders=off renders a boulder world without them.
            if (f.boulders() && !"off".equalsIgnoreCase(System.getProperty("stonebreak.boulders"))) {
                config.flags |= FrozenNativeCubeGenerator.FLAG_BOULDERS;
                config.rockBank = f.rockBank();
            }
            // Land surface materials from the surface-detail node's channels (no-op for tiles without them): worlds
            // created with them only. Dev A/B only (never saved): -Dstonebreak.landSurface=off.
            if (f.landSurface() && !"off".equalsIgnoreCase(System.getProperty("stonebreak.landSurface"))) {
                config.flags |= FrozenNativeCubeGenerator.FLAG_LAND_SURFACE;
            }
            // Vegetation from the vegetation node's channels (no-op for tiles without them): worlds created with it
            // only. Dev A/B only (never saved): -Dstonebreak.vegetation=off.
            if (f.vegetation() && !"off".equalsIgnoreCase(System.getProperty("stonebreak.vegetation"))) {
                config.flags |= FrozenNativeCubeGenerator.FLAG_VEGETATION;
                if (f.openLand()) {
                    config.flags |= FrozenNativeCubeGenerator.FLAG_VEG_OPEN_LAND;
                }
            }
        } else {
            applyStandardShape(config, s, sv);
        }
        return config;
    }

    /** Lod-1 tile cache bounds (tiles of ~1.8 MB each in Java). */
    static final int NEAR_TILES_MIN = 64, NEAR_TILES_MAX = 384;
    /** Coarse tile cache bounds. */
    static final int COARSE_TILES_MAX = 128;

    /** {@code lodRing}'s numbers: exact tiles, then those of each coarse lod. */
    public static int[] budget(int innerBlocks, int outerBlocks, int blocksPerCell, TerrainScalePreset scale) {
        int[] coarseLods = {2, overviewLod(scale)};
        int tile = 256;
        long lod1Reach = Math.max(innerBlocks, Math.min(outerBlocks, 8L * blocksPerCell));
        int[] out = new int[3];
        out[0] = clamp(squareTiles(lod1Reach + tile, tile), NEAR_TILES_MIN, NEAR_TILES_MAX);
        for (int i = 0; i < coarseLods.length; i++) {
            int tileBlocks = tile * coarseLods[i];
            long from = i == 0 ? 8L * blocksPerCell : 16L * blocksPerCell;
            long to = i == 0 ? Math.min(outerBlocks, 16L * blocksPerCell) : outerBlocks;
            int want = to <= from ? COARSE_CACHED_TILES
                    : ringTiles(from - tileBlocks, to + tileBlocks, tileBlocks);
            out[1 + i] = clamp(want, COARSE_CACHED_TILES, COARSE_TILES_MAX);
        }
        return out;
    }

    static int squareTiles(long radius, int tileBlocks) {
        long across = (2 * Math.max(0, radius) + tileBlocks - 1) / tileBlocks + 1;
        return (int) Math.min(Integer.MAX_VALUE, across * across);
    }

    static int ringTiles(long inner, long outer, int tileBlocks) {
        long inside = Math.max(0, 2 * Math.max(0, inner) / tileBlocks - 1);
        return (int) Math.max(1, squareTiles(outer, tileBlocks) - inside * inside);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** {@code lodCacheTag}, without what names the model's tiles. */
    public static String tag(TerrainGeneratorType type, TerrainScalePreset scale, FrozenClimateLayout climateLayout,
                             FrozenHeightCurveVersion heightCurve, FrozenStandardShapeVersion standardShape) {
        String base = "native-" + type.name().toLowerCase() + "-" + scale.name().toLowerCase();
        if (type == TerrainGeneratorType.DIFFUSION) {
            if (climateLayout != FrozenClimateLayout.DEFAULT) {
                base += "-" + climateLayout.value();
            }
            if (heightCurve != FrozenHeightCurveVersion.V1) {
                base += "-c" + heightCurve.number();
            }
            return base;
        }
        return standardShape == FrozenStandardShapeVersion.V1 ? base : base + "-s" + standardShape.number();
    }

    /** The version of {@code FarLand.source}. */
    public static long version(long seed, String lodCacheTag) {
        String tag = seed + "|" + lodCacheTag;
        long version = 0xcbf29ce484222325L;
        for (int i = 0; i < tag.length(); i++) version = (version ^ tag.charAt(i)) * 0x100000001b3L;
        return version;
    }
}
