package com.stonebreak.openmason.item;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rendering.model.draw.ModelLighting;
import com.openmason.engine.rendering.model.draw.ModelRenderer;
import com.openmason.engine.rendering.model.draw.UploadedModel;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.items.ItemType;
import com.stonebreak.rendering.player.items.ItemMeshes;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Draws Stonebreak items in the editor as the game does: their mesh ({@link ItemMeshes}) through the engine's model pass,
 * under its preview light. Puts back the GL state it changes. GL thread only; starts on the first draw.
 */
final class ItemRenderer implements AutoCloseable {

    private final ModelRenderer models = new ModelRenderer();
    private final Map<EntityAsset, UploadedModel> uploaded = new IdentityHashMap<>();
    private final JointPalette rest = JointPalette.single(new Matrix4f());

    /** @param model the space of the item's mesh to the world */
    void render(ItemType item, Matrix4fc model, Matrix4fc view, Matrix4fc projection) {
        EntityAsset asset = ItemMeshes.get(item, null);
        if (asset == null) return;
        models.initialize();
        UploadedModel mesh = uploaded.computeIfAbsent(asset,
                a -> UploadedModel.upload(a.geometryFor(EntityAsset.DEFAULT_VARIANT)));
        Matrix4f camera = new Matrix4f(view);
        models.drawLit(mesh.mesh(), mesh.plan(), mesh, rest, camera, new Matrix4f(projection), ModelLighting.preview(camera),
                null, new ModelRenderer.Extras(model, null, null, false));
    }

    @Override
    public void close() {
        uploaded.values().forEach(UploadedModel::close);
        uploaded.clear();
        models.cleanup();
    }
}
