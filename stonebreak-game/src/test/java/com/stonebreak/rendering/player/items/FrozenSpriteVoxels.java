package com.stonebreak.rendering.player.items;

import com.openmason.engine.entity.model.MaterialImage;
import com.stonebreak.items.ItemType;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How items were drawn before OpenMason #190: a cube per visible pixel, and food cooking as the cubes of two sprites. What
 * the parity tests compare with: never edit it. (The sprites are the item meshes' own.)
 */
public final class FrozenSpriteVoxels {

    private static final float SPRITE_SCALE = 0.02f;
    private static final float VERTICAL_OFFSET = 0.3f;
    private static final float COOK_SCATTER = 0.6f;

    public record Voxel(Vector3f position, int argb, int x, int y) {
    }

    private FrozenSpriteVoxels() {
    }

    public static List<Voxel> of(ItemType type) {
        return of(ItemMeshes.sprite(type));
    }

    public static List<Voxel> of(MaterialImage sprite) {
        List<Voxel> voxels = new ArrayList<>();
        int width = sprite.width();
        int height = sprite.height();
        float startX = -(width * SPRITE_SCALE) / 2.0f;
        float startY = -(height * SPRITE_SCALE) / 2.0f;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int o = (y * width + x) * 4;
                byte[] p = sprite.rgba();
                int alpha = p[o + 3] & 0xFF;
                if (alpha < 10) {
                    continue;
                }
                float voxelX = -(startX + (x * SPRITE_SCALE));
                float voxelY = startY + ((height - 1 - y) * SPRITE_SCALE) + VERTICAL_OFFSET;
                float voxelZ = -((y * width + x) * 0.0001f);
                voxels.add(new Voxel(new Vector3f(voxelX, voxelY, voxelZ),
                        alpha << 24 | (p[o] & 0xFF) << 16 | (p[o + 1] & 0xFF) << 8 | p[o + 2] & 0xFF, x, y));
            }
        }
        return voxels;
    }

    /** What was drawn of {@code raw} cooking into {@code cooked}, {@code t} done: r, g, b, a in 0 .. 255 by pixel place. */
    static Map<Long, float[]> cooking(List<Voxel> raw, List<Voxel> cooked, float t) {
        Map<Long, float[]> drawn = new HashMap<>();
        Map<Long, Voxel> cookedAt = new HashMap<>();
        for (Voxel v : cooked) cookedAt.put(place(v), v);
        for (Voxel voxel : raw) {
            float local = pixelDoneness(voxel, t);
            Voxel match = cookedAt.remove(place(voxel));
            if (match == null) {
                if (local >= 0.5f) {
                    continue; // a raw-only pixel, cooked away
                }
                drawn.put(place(voxel), mix(voxel.argb(), voxel.argb(), 0));
            } else {
                drawn.put(place(voxel), mix(voxel.argb(), match.argb(), local));
            }
        }
        for (Voxel voxel : cookedAt.values()) {
            if (pixelDoneness(voxel, t) >= 0.5f) {
                drawn.put(place(voxel), mix(voxel.argb(), voxel.argb(), 0));
            }
        }
        return drawn;
    }

    static float pixelDoneness(Voxel voxel, float t) {
        int px = Math.round(voxel.position().x / SPRITE_SCALE);
        int py = Math.round(voxel.position().y / SPRITE_SCALE);
        int h = px * 73856093 ^ py * 19349663;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        float start = ((h & 0xFFFF) / 65535.0f) * COOK_SCATTER;
        float x = Math.max(0.0f, Math.min(1.0f, (t - start) / (1.0f - COOK_SCATTER)));
        return x * x * (3.0f - 2.0f * x);
    }

    static long place(Voxel v) {
        long px = Math.round(v.position().x / SPRITE_SCALE);
        long py = Math.round(v.position().y / SPRITE_SCALE);
        return (px << 32) ^ (py & 0xFFFFFFFFL);
    }

    private static float[] mix(int from, int to, float t) {
        float[] out = new float[4];
        for (int c = 0; c < 4; c++) {
            int shift = c == 3 ? 24 : 16 - 8 * c;
            int a = from >>> shift & 0xFF, b = to >>> shift & 0xFF;
            out[c] = a + (b - a) * t;
        }
        return out;
    }
}
