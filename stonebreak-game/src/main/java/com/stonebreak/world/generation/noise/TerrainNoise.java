package com.stonebreak.world.generation.noise;

import com.openmason.engine.cenda.CendaKernels;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.ref.Cleaner;

// TODO(native-port): Delete with the Java Standard mirror.
/**
 * Channel construction for Standard world-generation noise: FastNoise2 (SIMD) through the Cenda
 * kernels library. Positions are raw block coordinates (frequency lives inside the node), so
 * per-point and batched sampling are bit-identical at the same coordinate - the FastLOD/chunk
 * parity requirement - and the native worldgen library reproduces the same values.
 *
 * <p>Cenda is required: there is no Java noise fallback (the classic Java simplex backend was
 * retired, 2026-12-03). Building a channel without the Cenda kernels fails loudly instead of
 * silently generating different terrain.
 *
 * @deprecated Builds Cenda FastNoise2 channels only for the Java Standard mirror (DistilledShape, NoiseRouter); the
 * native worldgen library samples FastNoise2 itself. Part of the Java mirror of the native Standard generator (shapes
 * 1-2; the Java height path is deprecated since 2026-12-01, Cenda required since 2026-12-03).
 */
@Deprecated
public final class TerrainNoise {

    private static final Logger LOGGER = LoggerFactory.getLogger(TerrainNoise.class);
    private static final Cleaner CLEANER = Cleaner.create();

    private static volatile boolean announced;

    private TerrainNoise() {
    }

    /**
     * Fails unless the Cenda kernels library is loaded.
     *
     * @throws IllegalStateException when Cenda is unavailable
     */
    public static void requireCenda() {
        if (!CendaKernels.isAvailable()) {
            throw new IllegalStateException("World-gen noise needs the Cenda kernels library (FastNoise2), which "
                + "did not load; there is no Java noise fallback. Check the engine artifact's natives or "
                + "-Dcenda.kernels.path.");
        }
        if (!announced) {
            announced = true;
            LOGGER.info("World-gen noise: Cenda FastNoise2 ({})", CendaKernels.simdLevel());
        }
    }

    /** FastNoise2 takes an int seed; collapse the long world seed deterministically. */
    public static int nativeSeed(long seed) {
        return Long.hashCode(seed);
    }

    /**
     * Builds a 2D channel.
     *
     * @param seed          full channel seed (world seed + channel offset)
     * @param octaves       fbm octaves
     * @param persistence   fbm gain
     * @param lacunarity    fbm lacunarity
     * @param scale         noise frequency (noise units per block)
     * @param xOffsetBlocks whole-block offset added to X before sampling
     * @param zOffsetBlocks whole-block offset added to Z before sampling
     * @throws IllegalStateException when Cenda is unavailable or the node cannot be built
     */
    public static NoiseChannel2D channel2D(long seed, int octaves, double persistence, double lacunarity,
                                           float scale, int xOffsetBlocks, int zOffsetBlocks) {
        requireCenda();
        long node = CendaKernels.createSimplexFbm(octaves, (float) lacunarity, (float) persistence, scale);
        if (node == 0L) {
            throw new IllegalStateException("Cenda FastNoise2 node creation failed (octaves=" + octaves
                + ", scale=" + scale + ")");
        }
        return new CendaChannel(node, nativeSeed(seed), xOffsetBlocks, zOffsetBlocks);
    }

    /** Registers native-node cleanup against the owner's lifetime. */
    public static void destroyOnCollect(Object owner, long node) {
        if (node != 0L) {
            CLEANER.register(owner, () -> CendaKernels.destroy(node));
        }
    }

    /**
     * FastNoise2 channel. The FastNoise2 X axis carries worldZ (its fastest
     * output dimension) and its Y axis carries worldX, so one native call fills
     * the game's z-fastest {@code [x*countZ+z]} layout with no transpose.
     * Offsets are whole blocks, keeping every position an exact integer float —
     * that is what makes {@code sample} (a 1x1 grid) bit-identical to the same
     * cell of a batched {@code fill}.
     */
    private static final class CendaChannel implements NoiseChannel2D {
        private final long node;
        private final int seed;
        private final int xOffsetBlocks;
        private final int zOffsetBlocks;

        CendaChannel(long node, int seed, int xOffsetBlocks, int zOffsetBlocks) {
            this.node = node;
            this.seed = seed;
            this.xOffsetBlocks = xOffsetBlocks;
            this.zOffsetBlocks = zOffsetBlocks;
            TerrainNoise.destroyOnCollect(this, node);
        }

        @Override
        public float sample(int x, int z) {
            float[] out = new float[1];
            fillNative(out, x, z, 1, 1, 1);
            return out[0];
        }

        @Override
        public void fill(float[] out, int baseX, int baseZ, int countX, int countZ, int stride) {
            fillNative(out, baseX, baseZ, countX, countZ, stride);
        }

        @Override
        public float sampleAt(float x, float z) {
            // Fractional positions only make sense without a block offset (the distilled channels
            // carry none); the float position goes to FastNoise2 as is.
            float[] out = new float[1];
            boolean ok = CendaKernels.fillGrid2D(node, out, z + zOffsetBlocks, x + xOffsetBlocks,
                1, 1, 1f, 1f, seed);
            if (!ok) {
                throw new IllegalStateException("Cenda 2D noise fill failed (node=" + node + ")");
            }
            return out[0];
        }

        private void fillNative(float[] out, int baseX, int baseZ, int countX, int countZ, int stride) {
            boolean ok = CendaKernels.fillGrid2D(node, out,
                (float) (baseZ + zOffsetBlocks), (float) (baseX + xOffsetBlocks),
                countZ, countX,
                (float) stride, (float) stride,
                seed);
            if (!ok) {
                throw new IllegalStateException("Cenda 2D noise fill failed (node=" + node + ")");
            }
        }
    }
}
