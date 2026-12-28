package com.stonebreak.rendering.UI.menus;

import com.openmason.engine.ui.paint.MasonPaint;
import com.openmason.engine.ui.masonry.MPainter;
import com.openmason.engine.ui.masonry.textures.MTexture;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.registry.ItemRegistry;
import com.stonebreak.rendering.UI.masonryUI.textures.MTextureRegistry;
import com.openmason.engine.ui.paint.Image;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #330 rule: an SBO item sprite in a slot is drawn with its alpha, from the one shared
 * {@link MTextureRegistry} image, which the {@code stonebreak:item-icon} document provider draws.
 * The old slot renderers once built their own {@code OPAQUE} copy, which painted transparent
 * pixels black.
 */
class ItemSlotSpriteAlphaTest {

    private static final int BACKDROP = 0xFFFF00FF;

    @Test
    void everySboItemSpriteLetsTheSlotShowThroughItsTransparentPixels() {
        int sprites = 0;
        int withTransparency = 0;
        List<String> failures = new ArrayList<>();
        ItemType.values(); // its static init re-scans the registry; finish that before iterating
        for (ItemRegistry.ItemEntry e : List.copyOf(ItemRegistry.getInstance().all())) {
            ItemType type = ItemType.getByObjectId(e.objectId());
            if (type == null || type.entry().isEmpty()) continue;

            MTexture shared = MTextureRegistry.getForSboItem(type, null);
            Image img = shared == null ? null : shared.image();
            assertNotNull(img, e.objectId() + " has no slot sprite");
            sprites++;

            int w = img.getWidth();
            int h = img.getHeight();
            MasonPaint.Surface alone = draw(img, w, h, 0x00000000);
            MasonPaint.Surface onSlot = draw(img, w, h, BACKDROP);
            boolean any = false;
            scan:
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    if ((alone.colorAt(x, y) >>> 24) != 0) continue;
                    any = true;
                    if (onSlot.colorAt(x, y) != BACKDROP) {
                        failures.add(e.objectId() + " (" + x + "," + y + ") = "
                            + Integer.toHexString(onSlot.colorAt(x, y)));
                        break scan;
                    }
                }
            }
            if (any) withTransparency++;
            alone.close();
            onSlot.close();
        }
        assertTrue(sprites > 0, "no SBO item sprites registered");
        assertTrue(withTransparency > 0, "no shipped sprite has a transparent pixel, so the rule is untested");
        assertEquals(List.of(), failures, "transparent sprite pixels must show the slot behind them");
    }

    private static MasonPaint.Surface draw(Image img, int w, int h, int background) {
        MasonPaint.Surface surface = MasonPaint.Surface.raster(w, h);
        MPainter.drawImage(surface.canvas().clear(background), img, 0, 0, w, h);
        return surface;
    }
}
