package com.stonebreak.rendering.player.items;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.MaterialImage;
import com.openmason.engine.rendering.sprite.SpriteMeshOmo;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.openmason.engine.rendering.sprite.SpriteTransition;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.crafting.SmeltingRecipe;
import com.stonebreak.crafting.SmeltingRecipeLoader;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Food cooks as it did when every pixel was a cube of its own ({@link FrozenSpriteVoxels}): the same pixels there, in the
 * same colours, in the same place, at every time, for everything that cooks into an item. That the model pass draws the
 * picture by the rule written out here is the engine's {@code SpriteTransitionGlTest}.
 */
class CookingSpriteParityTest {

    @BeforeEach
    void needsTheLibrary() {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
    }

    @Test
    void everythingThatCooksTurnsAsItDid() {
        SmeltingManager smelting = new SmeltingManager();
        SmeltingRecipeLoader.loadFromSBOs(smelting);
        int pairs = 0;
        for (SmeltingRecipe recipe : smelting.getAllRecipes()) {
            if (!(recipe.getOutput().getItem() instanceof ItemType cooked)) continue;
            for (ItemType raw : ItemType.values()) {
                if (!recipe.matches(new ItemStack(raw, 1))) continue;
                assertTurnsAsItDid(raw, cooked);
                pairs++;
            }
        }
        assertTrue(pairs >= 4, pairs + " pairs");
    }

    private static void assertTurnsAsItDid(ItemType raw, ItemType cooked) {
        MaterialImage from = ItemMeshes.sprite(raw), to = ItemMeshes.sprite(cooked);
        assertNotNull(from, raw.name());
        assertNotNull(to, cooked.name());
        SpriteTransition made = CookingSprite.between(from, to);
        int w = made.mesh().width(), h = made.mesh().height();

        // The picture reaches the renderer whole.
        EntityAsset asset = ItemMeshes.cooking(raw, cooked);
        MaterialImage picture = asset.geometryFor(EntityAsset.DEFAULT_VARIANT).materials().get(SpriteMeshOmo.MATERIAL_ID);
        assertEquals(w, picture.width());
        assertEquals(3 * h, picture.height());
        for (int i = 0; i < made.picture().length; i++) {
            for (int c = 0; c < 4; c++) {
                assertEquals((byte) (made.picture()[i] >>> (c == 3 ? 24 : 16 - 8 * c)), picture.rgba()[4 * i + c]);
            }
        }

        List<FrozenSpriteVoxels.Voxel> rawVoxels = FrozenSpriteVoxels.of(from), cookedVoxels = FrozenSpriteVoxels.of(to);
        for (int step = 0; step <= 100; step++) {
            float t = step / 100f;
            Map<Long, float[]> before = FrozenSpriteVoxels.cooking(rawVoxels, cookedVoxels, t);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    Vector3f at = new Vector3f((w / 2f - x) * SpriteMesher.PIXEL_SIZE,
                            (h / 2f - 1 - y) * SpriteMesher.PIXEL_SIZE + SpriteMesher.LIFT, 0);
                    var pixel = new FrozenSpriteVoxels.Voxel(at, 0, x, y);
                    if (Math.abs(FrozenSpriteVoxels.pixelDoneness(pixel, t) - 0.5f) < 1e-3f) continue; // on the edge
                    String where = raw.name() + " " + x + "," + y + " at " + t;
                    float[] want = before.get(FrozenSpriteVoxels.place(pixel));
                    float[] have = shown(made.picture(), w * h, y * w + x, t);
                    if (want == null) assertNull(have, where);
                    else assertArrayEquals(want, have, 0.05f, where);
                }
            }
        }
    }

    /** A texel at time t, or null when there is none: {@code cenda/sprite_mesh.h}, TRANSITIONS. */
    private static float[] shown(int[] picture, int count, int i, float t) {
        int from = picture[i], to = picture[count + i], timing = picture[2 * count + i];
        float start = (timing >>> 8 & 0xFFFF) / 65535f, length = ((timing & 0xFF) << 8 | timing >>> 24) / 65535f;
        float s = Math.clamp((t - start) / length, 0f, 1f);
        s *= s * (3 - 2 * s);
        if (from == 0 || to == 0) {
            int only = s >= 0.5f ? to : from;
            if (only == 0) return null;
            from = to = only;
        }
        float[] out = new float[4];
        for (int c = 0; c < 4; c++) {
            int shift = c == 3 ? 24 : 16 - 8 * c;
            out[c] = (from >>> shift & 255) * (1 - s) + (to >>> shift & 255) * s;
        }
        return out;
    }
}
