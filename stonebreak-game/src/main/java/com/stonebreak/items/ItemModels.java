package com.stonebreak.items;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_item_model;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import org.joml.Matrix4f;

import java.lang.foreign.MemorySegment;

/**
 * Items drawn as a 3D entity model (an SBE) instead of their sprite: the inventory icon and the
 * first-person hand show the model itself, shrunk to fit. Each entry says which model and how to
 * pose it in each place.
 */
public final class ItemModels {

    /**
     * @param sbeObjectId  the SBE asset (entity registry object id)
     * @param iconCenterY  model height the icon camera aims at
     * @param iconRadius   half the icon camera's ortho span, in model units (the model's reach)
     * @param handScale    model scale in the hand's item space
     * @param handYawDeg   model yaw in the hand
     */
    public record ItemModel(String sbeObjectId, float iconCenterY, float iconRadius,
                            float handScale, float handYawDeg) {

        /** Model transform in the first-person hand's item space (centred, shrunk, turned). */
        public Matrix4f handTransform(Matrix4f dest) {
            return dest.identity()
                    .rotateY((float) Math.toRadians(handYawDeg))
                    .scale(handScale)
                    .translate(0f, -iconCenterY, 0f);
        }
    }

    private ItemModels() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** The model {@code item} is drawn as, or null when it draws its sprite. */
    public static ItemModel of(Item item) {
        if (item == null) return null;
        try (Scratch s = Scratch.open()) {
            MemorySegment model = s.bytes(sbg_item_model.BYTES);
            if (ItemsAbi.sbg_item_model_of(GameContent.handle(), item.getId(), model) == 0) return null;
            return new ItemModel(NativeApi.text(sbg_item_model.get_model(model)), sbg_item_model.get_icon_center_y(model),
                    sbg_item_model.get_icon_radius(model), sbg_item_model.get_hand_scale(model), sbg_item_model.get_hand_yaw(model));
        }
    }
}
