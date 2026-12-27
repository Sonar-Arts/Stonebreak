package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.world.CubeWorld.ModelQuad;

import java.util.ArrayList;
import java.util.List;

/**
 * Marks the quads of plants that sway, for {@code world.vert} to bend. The chunk vertex has no spare field, but its
 * texture coordinates repeat, so a whole number added to {@code u} changes nothing that is drawn: a swaying quad's u is
 * shifted by {@link #MARK} + 2 x its {@link Bend}, which the shader reads and takes off again. The drawings themselves
 * stay as authored.
 */
final class PlantSway {

    /** {@code SWAY_MARK} in world.vert: far beyond any texture coordinate a model uses. */
    static final float MARK = 64f;

    /** How far the lower and upper edge of a piece move; pieces that meet move alike, so a tall plant never tears. */
    enum Bend {
        /** Fixed in the ground, free above. */
        ROOTED,
        /** Between two others. */
        MIDDLE,
        /** The end of a taller plant: moves furthest. */
        END,
        /** Wheat: fixed in the ground and leaning before the gusts that cross the field, not with the water. */
        WIND
    }

    private PlantSway() {
    }

    /** The bend of a state of the seaweed or kelp SBO; null for one that does not sway. */
    static Bend ofWaterPlant(String state) {
        return switch (state) {
            case "Tip", "Sprout", "Base" -> Bend.ROOTED;
            case "Stem" -> Bend.MIDDLE;
            case "Upper_Tip" -> Bend.END;
            default -> null;
        };
    }

    static List<ModelQuad> mark(List<ModelQuad> quads, Bend bend) {
        if (bend == null) {
            return quads;
        }
        float shift = MARK + 2f * bend.ordinal();
        List<ModelQuad> out = new ArrayList<>(quads.size());
        for (ModelQuad q : quads) {
            float[] uv = q.uv().clone();
            for (int c = 0; c < uv.length; c += 2) {
                uv[c] += shift;
            }
            out.add(new ModelQuad(q.pos(), uv, q.normal(), q.textureLayer(), q.cullFace(), q.flags()));
        }
        return out;
    }
}
