package com.stonebreak.rendering.player.items;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.entity.model.EntityModelSource;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.registry.ItemRegistry;
import com.stonebreak.rendering.player.items.voxelization.SpriteVoxelizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The generated 3D meshes of sprite items (SBO 1.13 {@code mesh.omo}): one engine {@link EntityAsset}
 * per (item, state), built once from the item SBO's mesh OMO and drawn through the lit entity path
 * ({@code EntityRenderer#renderItemMesh}). The mesh sits in the sprite-voxel layout, so every frame the
 * voxelized sprite is drawn under ({@link com.stonebreak.rendering.models.entities.HeldItemFrames#SPRITE},
 * drops, sockets) places it identically.
 *
 * <p>An item, or a state, without a mesh answers null and keeps drawing as its voxelized sprite. A mesh
 * that fails to build (bad bytes, no Cenda lib) is logged once and treated as absent. The cached asset's
 * identity is what the entity renderer keys its GPU buffers on, so it is kept for the session.
 */
public final class ItemMeshes {

    private static final Logger logger = LoggerFactory.getLogger(ItemMeshes.class);

    private static final Map<SpriteVoxelizer.SpriteKey, Optional<EntityAsset>> CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, ItemMeshes::invalidate);
    }

    private ItemMeshes() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** The mesh asset {@code type} draws as in {@code state} (null = default), or null to draw the sprite. */
    public static EntityAsset get(ItemType type, String state) {
        if (type == null) return null;
        return CACHE.computeIfAbsent(SpriteVoxelizer.SpriteKey.of(type, state), ItemMeshes::load).orElse(null);
    }

    /** The mesh OMO bytes of {@code type} in {@code state} ({@code ItemEntry#meshBytesFor}), or null. */
    public static byte[] meshBytes(ItemType type, String state) {
        if (type == null) return null;
        String id = SpriteVoxelizer.sboItemId(type);
        return id == null ? null
                : ItemRegistry.getInstance().get(id).map(e -> e.meshBytesFor(state)).orElse(null);
    }

    /** Builds a render-ready asset from mesh OMO bytes (not cached; needs the Cenda lib). */
    public static EntityAsset build(String sourceId, byte[] omoBytes) throws IOException {
        return EntityModelLoader.build(EntityModelSource.modelOnly(sourceId, omoBytes));
    }

    /** Drops every cached asset (after the item registry reloads). */
    public static void invalidate() {
        CACHE.clear();
    }

    private static Optional<EntityAsset> load(SpriteVoxelizer.SpriteKey key) {
        byte[] bytes = meshBytes(key.itemType(), key.state());
        if (bytes == null || bytes.length == 0) {
            return Optional.empty();
        }
        String sourceId = SpriteVoxelizer.sboItemId(key.itemType())
                + (key.state() != null ? "#" + key.state() : "") + "/mesh.omo";
        try {
            return Optional.of(build(sourceId, bytes));
        } catch (IOException | RuntimeException | LinkageError e) {
            logger.warn("Item mesh {} failed to build; drawing the voxelized sprite instead", sourceId, e);
            return Optional.empty();
        }
    }
}
