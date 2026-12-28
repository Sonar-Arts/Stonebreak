package com.stonebreak.rendering.gameWorld.fog;

/**
 * The Shade's fog as {@code ground_fog.glsl} and {@code GroundFog} drew it until OpenMason #187, for parity: never edit.
 * A march of up to 20 steps through a grid of cells, its first step jittered per pixel. Transmittance only (its light
 * was {@code color * (1 - transmittance)}).
 */
final class FrozenGroundFog {

    private static final int CELLS = 128, CELL = 8, SIZE = CELLS * CELL;
    private static final float DEPTH = 10f, BELOW = 6f, DENSITY = 0.08f, HAZE = 24f;

    private final int originX, originZ;
    private final float[] coverage = new float[CELLS * CELLS];
    private final float[] height = new float[CELLS * CELLS];
    private final float[] boxMin = new float[3], boxMax = new float[3];

    FrozenGroundFog(int originX, int originZ, ShadeFogMap.Source source) {
        this.originX = originX;
        this.originZ = originZ;
        float[] shade = new float[CELLS * CELLS];
        for (int iz = 0; iz < CELLS; iz++) {
            for (int ix = 0; ix < CELLS; ix++) {
                int x = originX + ix * CELL + CELL / 2, z = originZ + iz * CELL + CELL / 2;
                shade[iz * CELLS + ix] = source.isShade(x, z) ? 1f : 0f;
                height[iz * CELLS + ix] = source.groundHeight(x, z);
            }
        }
        int minX = CELLS, minZ = CELLS, maxX = -1, maxZ = -1;
        float minGround = Float.MAX_VALUE, maxGround = -Float.MAX_VALUE;
        for (int iz = 0; iz < CELLS; iz++) {
            for (int ix = 0; ix < CELLS; ix++) {
                float sum = 0f;
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) sum += shade[clamp(iz + dz) * CELLS + clamp(ix + dx)];
                }
                float c = sum / 25f;
                if (c > 0f) {
                    minX = Math.min(minX, ix);
                    maxX = Math.max(maxX, ix);
                    minZ = Math.min(minZ, iz);
                    maxZ = Math.max(maxZ, iz);
                    minGround = Math.min(minGround, height[iz * CELLS + ix]);
                    maxGround = Math.max(maxGround, height[iz * CELLS + ix]);
                }
                float t = Math.min(1f, Math.min(edge(ix), edge(iz)) / 0.125f);
                coverage[iz * CELLS + ix] = c * t * t * (3f - 2f * t);
            }
        }
        boxMin[0] = originX + Math.max(0f, minX * CELL - CELL / 2f);
        boxMin[1] = minGround - BELOW;
        boxMin[2] = originZ + Math.max(0f, minZ * CELL - CELL / 2f);
        boxMax[0] = originX + Math.min(SIZE, (maxX + 1) * CELL + CELL / 2f);
        boxMax[1] = maxGround + DEPTH;
        boxMax[2] = originZ + Math.min(SIZE, (maxZ + 1) * CELL + CELL / 2f);
    }

    private static int clamp(int i) {
        return Math.clamp(i, 0, CELLS - 1);
    }

    private static float edge(int i) {
        float uv = (i + 0.5f) / CELLS;
        return Math.min(uv, 1f - uv);
    }

    private static float smoothstep(float e0, float e1, float x) {
        float t = Math.clamp((x - e0) / (e1 - e0), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private float fogAt(double x, double y, double z) {
        double fx = (x - originX) / CELL - 0.5, fz = (z - originZ) / CELL - 0.5;
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = (float) (fx - x0), tz = (float) (fz - z0), c = 0f, g = 0f;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                float w = (dx == 0 ? 1f - tx : tx) * (dz == 0 ? 1f - tz : tz);
                int i = clamp(z0 + dz) * CELLS + clamp(x0 + dx);
                c += w * coverage[i];
                g += w * height[i];
            }
        }
        float above = (float) (y - g);
        return c * (1f - smoothstep(0f, DEPTH, above)) * smoothstep(-BELOW, 0f, above);
    }

    /** What of a surface {@code dist} from the eye showed, at a pixel whose jitter was {@code jitter}. */
    float transmittance(double[] eye, double[] dir, float dist, float jitter) {
        float depth = fogAt(eye[0], eye[1], eye[2]) * Math.min(dist, HAZE);
        double t0 = 0, t1 = dist;
        for (int i = 0; i < 3; i++) {
            double inv = 1.0 / ((dir[i] >= 0 ? 1 : -1) * Math.max(Math.abs(dir[i]), 1e-6));
            double a = (boxMin[i] - eye[i]) * inv, b = (boxMax[i] - eye[i]) * inv;
            t0 = Math.max(t0, Math.min(a, b));
            t1 = Math.min(t1, Math.max(a, b));
        }
        if (t1 > t0) {
            double span = t1 - t0;
            int steps = Math.clamp((int) Math.ceil(span), 6, 20);
            double layer = 0, prev = 0;
            for (int i = 1; i <= steps; i++) {
                double u = (double) i / steps, next = u * u, t = t0 + (prev + (next - prev) * jitter) * span;
                layer += fogAt(eye[0] + dir[0] * t, eye[1] + dir[1] * t, eye[2] + dir[2] * t) * (next - prev) * span;
                prev = next;
                if (layer > 6.0 / DENSITY) break;
            }
            depth = Math.max(depth, (float) layer);
        }
        return (float) Math.exp(-DENSITY * depth);
    }
}
