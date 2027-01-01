package com.stonebreak.world.generation;

import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_features;
import com.stonebreak.abi.Scratch;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Which set of world FEATURES a DaedalusTGM-Exp (DIFFUSION) world was created with: fixed at creation and saved with
 * the world ({@code WorldData#getWorldFeatures}, world.json {@code "worldFeatures"}), like the height curve. A feature
 * that writes cells next to already generated terrain (boulders) must never switch on for a saved world, or new cubes
 * would grow boulders beside old ones that have none; so it comes with a new version and only new worlds get it.
 *
 * <p>Unlike {@link HeightCurveVersion} this never changes the TGMPipe tiles (features are native population only), so it
 * is not part of the TGMPipe world identity. Standard (noise) worlds carry the value and ignore it, except for The
 * Shade ({@link #shade()}, V5), which both kinds use. The Shade changes biomes a client reads too (night fog, LOD), so
 * the handshake carries the number ({@code WelcomeS2C}).
 */
public enum WorldFeatureVersion {

    /** Worlds saved before 2026-11-19 (no {@code worldFeatures} in world.json): no boulders. */
    V0,
    /** 2026-11-19: boulders, scree and erratics (native {@code SBW_FLAG_BOULDERS}) with rock shape bank 1. */
    V1,
    /**
     * 2026-11-19 (agent L): V1 + land surface materials from the terrain model's surface-detail channels (native
     * {@code SBW_FLAG_LAND_SURFACE}: bare rock, talus, broken ground where the tiles carry rock / scree / roughness).
     */
    V2,
    /**
     * 2026-11-19 (agent V): V2 + vegetation from the terrain model's vegetation channels (native
     * {@code SBW_FLAG_VEGETATION}: tree density, size and clearings, bushes, grass, bare and wet-meadow patches where
     * the tiles carry canopy / ground-cover channels; ETH canopy height + ESA WorldCover trained).
     */
    V3,
    /**
     * 2026-11-20: V3 + open land (native {@code SBW_FLAG_VEG_OPEN_LAND}): V3 temperate worlds came out ~90 % closed
     * forest (the node predicts natural vegetation and its canopy cover saturates in forest), so V4 adds big meadow
     * patches per biome and a steeper cover-to-density curve; closed forest stays closed.
     */
    V4,
    /**
     * 2026-11-21 (Project-Heracles): V4 + The Shade, dry temperate woodland of dry oaks under a night ground fog (native
     * {@code SBW_FLAG_SHADE}; DaedalusTGM-Exp: the chance-based {@code ShadeOverlay} on the model's plains / sparse
     * forest). Unlike the features above it is used by Standard worlds too. Its dry oak changed shape on 2026-12-02
     * (oak-shaped to the gnarled DryOakTree) without a new version - accepted 2026-12-03: V5 worlds explored before
     * then show half-and-half trees at their explored edge.
     */
    V5;

    /** The feature set of worlds saved without one (older saves). */
    public static final WorldFeatureVersion LEGACY = of(GenerationAbi.SBG_OLDEST_FEATURES);
    /** The feature set new worlds get. */
    public static final WorldFeatureVersion CURRENT = of(GenerationAbi.SBG_CURRENT_FEATURES);

    private final boolean boulders, landSurface, vegetation, shade;
    private final int rockBank;

    WorldFeatureVersion() {
        try (Scratch s = Scratch.open()) {
            MemorySegment all = s.bytes(ValueLayout.ADDRESS.byteSize());
            int count = GenerationAbi.sbg_feature_sets(all);
            MemorySegment sets = all.get(ValueLayout.ADDRESS, 0).reinterpret(count * sbg_features.BYTES);
            long mine = ordinal() * sbg_features.BYTES;
            boulders = sbg_features.get_boulders(sets, mine) != 0;
            rockBank = sbg_features.get_rock_bank(sets, mine);
            landSurface = sbg_features.get_land_surface(sets, mine) != 0;
            vegetation = sbg_features.get_vegetation(sets, mine) != 0;
            shade = sbg_features.get_shade(sets, mine) != 0;
        }
    }

    /** The persisted number. */
    public int number() {
        return ordinal();
    }

    /** Whether the world has The Shade - Standard and DaedalusTGM-Exp worlds alike. */
    public boolean shade() {
        return shade;
    }

    /** Whether trees and ground vegetation follow the tiles' vegetation channels. */
    public boolean vegetation() {
        return vegetation;
    }

    /** Whether dry land's surface block follows the tiles' surface-detail channels. */
    public boolean landSurface() {
        return landSurface;
    }

    /** Whether the world places boulders. */
    public boolean boulders() {
        return boulders;
    }

    /**
     * The rock shape bank the world's boulders read ({@code worldgen/rocks/rock_bank_v<id>.sbrb}); 0 = none. A new bank ships under a new id with
     * a new version, so older worlds keep theirs.
     */
    public int rockBank() {
        return rockBank;
    }

    /** {@code version}, or {@link #CURRENT} when null. */
    public static WorldFeatureVersion orCurrent(WorldFeatureVersion version) {
        return version == null ? CURRENT : version;
    }

    /** The version numbered {@code number}; null for an unknown number. */
    public static WorldFeatureVersion of(int number) {
        WorldFeatureVersion[] all = values();
        return number >= 0 && number < all.length ? all[number] : null;
    }

    /** A persisted number; {@code fallback} when missing (negative) or unknown. */
    public static WorldFeatureVersion of(long number, WorldFeatureVersion fallback) {
        WorldFeatureVersion v = number == (int) number ? of((int) number) : null;
        return v != null ? v : fallback;
    }
}
