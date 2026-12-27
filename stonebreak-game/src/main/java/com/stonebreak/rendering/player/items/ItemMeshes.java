package com.stonebreak.rendering.player.items;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.entity.model.EntityModelSource;
import com.openmason.engine.entity.model.MaterialImage;
import com.openmason.engine.rendering.sprite.SpriteMeshOmo;
import com.stonebreak.items.ItemType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The 3D meshes of sprite items (SBO 1.13 {@code mesh.omo}): one engine {@link EntityAsset} per (item, state), built once
 * from the item SBO's mesh OMO and drawn through the lit entity path ({@code EntityRenderer#renderItemMesh}), and one per
 * pair of items that cook into each other ({@link #cooking}). All share one layout, so every frame an item is drawn under
 * ({@link com.stonebreak.rendering.models.entities.HeldItemFrames#SPRITE}, drops, sockets) places them alike.
 *
 * <p>Every item has a mesh for every state (MCP {@code sbo_item_mesh} makes them); one that is missing or does not build
 * is logged once and not drawn. An asset's identity is what the entity renderer keys its GPU buffers on, so it is kept
 * until the items reload.
 */
public final class ItemMeshes {

    private static final Logger logger = LoggerFactory.getLogger(ItemMeshes.class);

    private record Key(ItemType item, String state) {
    }

    private record Pair(ItemType raw, ItemType cooked) {
    }

    private static final Map<Key, Optional<EntityAsset>> CACHE = new ConcurrentHashMap<>();
    private static final Map<Pair, Optional<EntityAsset>> COOKING = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, ItemMeshes::invalidate);
    }

    private ItemMeshes() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** The mesh {@code type} draws as in {@code state} (null = default), or null when it has none. */
    public static EntityAsset get(ItemType type, String state) {
        if (type == null) return null;
        return CACHE.computeIfAbsent(new Key(type, state == null || state.isBlank() ? null : state), ItemMeshes::load)
                .orElse(null);
    }

    /**
     * {@code raw} turning into {@code cooked}, drawn at any time between them ({@code EntityRenderer#renderCookingMesh});
     * null when either has no mesh.
     */
    public static EntityAsset cooking(ItemType raw, ItemType cooked) {
        return COOKING.computeIfAbsent(new Pair(raw, cooked), pair -> {
            MaterialImage from = sprite(raw), to = sprite(cooked);
            if (from == null || to == null) return Optional.empty();
            return built(ItemType.objectIdFor(raw) + "/cooking", () -> CookingSprite.omo(from, to));
        }).orElse(null);
    }

    /** The sprite {@code type}'s mesh shows, or null when it has no mesh. */
    public static MaterialImage sprite(ItemType type) {
        EntityAsset asset = get(type, null);
        return asset == null ? null
                : asset.geometryFor(EntityAsset.DEFAULT_VARIANT).materials().get(SpriteMeshOmo.MATERIAL_ID);
    }

    /** The mesh OMO bytes of {@code type} in {@code state} ({@code ItemEntry#meshBytesFor}), or null. */
    public static byte[] meshBytes(ItemType type, String state) {
        return type == null ? null : type.entry().map(e -> e.meshBytesFor(state)).orElse(null);
    }

    /** Builds a render-ready asset from mesh OMO bytes (not cached; needs the Cenda lib). */
    public static EntityAsset build(String sourceId, byte[] omoBytes) throws IOException {
        return EntityModelLoader.build(EntityModelSource.modelOnly(sourceId, omoBytes));
    }

    /** Drops every cached asset (after the item registry reloads). */
    public static void invalidate() {
        CACHE.clear();
        COOKING.clear();
    }

    private static Optional<EntityAsset> load(Key key) {
        String sourceId = ItemType.objectIdFor(key.item()) + (key.state() != null ? "#" + key.state() : "") + "/mesh.omo";
        return built(sourceId, () -> {
            byte[] bytes = meshBytes(key.item(), key.state());
            if (bytes == null || bytes.length == 0) throw new IOException("the item's SBO has no mesh (MCP sbo_item_mesh)");
            return bytes;
        });
    }

    private interface OmoBytes {
        byte[] get() throws IOException;
    }

    private static Optional<EntityAsset> built(String sourceId, OmoBytes omo) {
        try {
            return Optional.of(build(sourceId, omo.get()));
        } catch (IOException | RuntimeException | LinkageError e) {
            logger.error("Item mesh {} did not build; the item is not drawn", sourceId, e);
            return Optional.empty();
        }
    }
}
