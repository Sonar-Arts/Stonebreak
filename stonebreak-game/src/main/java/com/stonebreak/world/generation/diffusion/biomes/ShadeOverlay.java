package com.stonebreak.world.generation.diffusion.biomes;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_rule;
import com.stonebreak.world.generation.biomes.BiomeType;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The Shade in DaedalusTGM-Exp worlds ({@link BiomeType#SHADE}): the world's Shade regions laid over the model's own biomes, kept clear of the sea
 * ({@code sbg_tile_shade} of libstonebreak). Worlds made before it have {@link #NONE}.
 */
public final class ShadeOverlay {

    public static final ShadeOverlay NONE = new ShadeOverlay(0L, false);
    private static final BiomeType[] BIOMES = BiomeType.values();

    /** Whether block (x, z) is the open sea (a model ocean id); the caller's tiles answer it. */
    @FunctionalInterface
    public interface SeaProbe {
        boolean isSea(long x, long z);
    }

    private static final class Asked {
        static final ThreadLocal<Asked> NOW = new ThreadLocal<>();
        static final MemorySegment SEA = TerrainModelAbi.sbg_sea_fn.pointer((user, x, z) -> NOW.get().isSea(x, z), Arena.global());
        private final SeaProbe probe;
        private RuntimeException failure;

        Asked(SeaProbe probe) {
            this.probe = probe;
        }

        int isSea(long x, long z) {
            if (failure != null) return 1;
            try {
                return probe.isSea(x, z) ? 1 : 0;
            } catch (Throwable t) {
                failure = t instanceof RuntimeException r ? r : new IllegalStateException(t);
                return 1;
            }
        }
    }

    private final long seed;
    private final boolean enabled;

    private ShadeOverlay(long seed, boolean enabled) {
        this.seed = seed;
        this.enabled = enabled;
    }

    /** The overlay of a world with seed {@code seed}. */
    public static ShadeOverlay of(long seed) {
        return new ShadeOverlay(seed, true);
    }

    /** Fills in a {@code sbg_tile_rule}. */
    void write(MemorySegment rule) {
        sbg_tile_rule.set_shade(rule, enabled ? 1 : 0);
        sbg_tile_rule.set_seed(rule, seed);
    }

    /**
     * {@code mapped} (the game biome of model id {@code modelId} at block (x, z)), or {@link BiomeType#SHADE} where the
     * column is temperate grassland / woodland inside a Shade region.
     */
    public BiomeType apply(BiomeType mapped, short modelId, long x, long z, SeaProbe sea) {
        Asked before = Asked.NOW.get(), now = new Asked(sea);
        Asked.NOW.set(now);
        int biome;
        try (Scratch s = Scratch.open()) {
            MemorySegment rule = s.bytes(sbg_tile_rule.BYTES);
            write(rule);
            biome = GameLibrary.check(TerrainModelAbi.sbg_tile_shade(rule, mapped.ordinal(), modelId, x, z, Asked.SEA, MemorySegment.NULL));
        } finally {
            Asked.NOW.set(before);
        }
        if (now.failure != null) throw now.failure;
        return BIOMES[biome];
    }
}
