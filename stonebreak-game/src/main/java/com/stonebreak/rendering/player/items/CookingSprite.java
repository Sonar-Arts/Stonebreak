package com.stonebreak.rendering.player.items;

import com.openmason.engine.entity.model.MaterialImage;
import com.openmason.engine.rendering.sprite.SpriteMeshOmo;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.openmason.engine.rendering.sprite.SpriteTransition;

import java.io.IOException;

/**
 * How food turns from raw to cooked on a fire: every pixel at its own pace, so the sprite browns unevenly instead of
 * fading as one. The rest - blending the pixels both sprites have, dropping and adding those only one has - is the engine's
 * {@link SpriteTransition}.
 */
final class CookingSprite {

    /** The share of the cooking that the pixels' starts are spread over; the rest is how long each takes. */
    private static final float SCATTER = 0.6f;

    private CookingSprite() {
    }

    /** The mesh of {@code raw} turning into {@code cooked}, as {@code .omo} bytes. */
    static byte[] omo(MaterialImage raw, MaterialImage cooked) throws IOException {
        SpriteTransition made = between(raw, cooked);
        int width = made.mesh().width(), height = made.mesh().height();
        return SpriteMeshOmo.build(made.mesh(), SpriteMeshOmo.png(made.picture(), width, 3 * height), "cooking");
    }

    static SpriteTransition between(MaterialImage raw, MaterialImage cooked) {
        int width = Math.max(raw.width(), cooked.width()), height = Math.max(raw.height(), cooked.height());
        float[] starts = new float[width * height];
        for (int i = 0; i < starts.length; i++) starts[i] = start(i % width, i / width, width, height);
        return SpriteMesher.transition(argb(raw), raw.width(), raw.height(), argb(cooked), cooked.width(), cooked.height(),
                starts, 1 - SCATTER, SpriteMesher.Params.voxelCompatible());
    }

    /** When a pixel begins to turn: a fixed scatter over its place about the sprite's centre. */
    private static float start(int x, int y, int width, int height) {
        int px = Math.round(width / 2f - x);
        int py = Math.round(height / 2f - 1 - y + SpriteMesher.LIFT / SpriteMesher.PIXEL_SIZE);
        int h = px * 73856093 ^ py * 19349663;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        return (h & 0xFFFF) / 65535f * SCATTER;
    }

    private static int[] argb(MaterialImage image) {
        byte[] rgba = image.rgba();
        int[] argb = new int[image.width() * image.height()];
        for (int i = 0; i < argb.length; i++) {
            argb[i] = (rgba[4 * i + 3] & 255) << 24 | (rgba[4 * i] & 255) << 16 | (rgba[4 * i + 1] & 255) << 8
                    | rgba[4 * i + 2] & 255;
        }
        return argb;
    }
}
