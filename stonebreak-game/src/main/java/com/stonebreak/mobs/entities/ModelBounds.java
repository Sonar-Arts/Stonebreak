package com.stonebreak.mobs.entities;

import com.openmason.engine.entity.EntityWorld;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The extent of a mob's rendered model in its rest pose, in model space (unscaled, origin as
 * authored) — what a hitbox must cover for a hit to land wherever the player sees the mob.
 *
 * <p>Measured from the same SBE geometry the renderer draws, so a model change moves the hitbox
 * with it. Only indexed vertices count, as for {@link EntityGeometry#restMinY()}.
 */
public record ModelBounds(float minX, float maxX, float minY, float maxY, float minZ, float maxZ) {

    /** Measured once per model variant; an absent value means no model is registered. */
    private static final Map<String, Optional<ModelBounds>> CACHE = new ConcurrentHashMap<>();

    private static volatile int version;

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.MODELS, ModelBounds::invalidate);
    }

    /** Forgets every measured model: the registry reloaded, and one that was missing may be there now. */
    public static synchronized void invalidate() {
        CACHE.clear();
        version++;
    }

    /** Moves on whenever {@link #of(String, String)} may answer differently than before. */
    static int version() {
        return version;
    }

    /** The bounds of the registered SBE model {@code objectId} in {@code variant}, or null without one. */
    public static ModelBounds of(String objectId, String variant) {
        if (objectId == null) {
            return null;
        }
        return CACHE.computeIfAbsent(objectId + '#' + variant, key -> {
            EntityAsset asset = SbeEntityRegistry.get(objectId);
            EntityGeometry geometry = asset == null ? null : asset.geometryFor(variant);
            return Optional.ofNullable(geometry == null ? null : of(geometry));
        }).orElse(null);
    }

    /** The bounds of {@code geometry}'s rest pose, or null when it draws nothing. */
    public static ModelBounds of(EntityGeometry geometry) {
        float[] v = geometry.vertices();
        int[] indices = geometry.indices();
        if (indices.length == 0) {
            return null;
        }
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int index : indices) {
            float x = v[index * 3], y = v[index * 3 + 1], z = v[index * 3 + 2];
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        return new ModelBounds(minX, maxX, minY, maxY, minZ, maxZ);
    }

    /**
     * The world box around the model as the renderer places it: scaled, turned by
     * {@code yawDegrees} about Y (as {@code SbePoseSolver} turns it), and with its feet on the
     * ground plane {@code feetY} (the ground-anchoring contract of {@code SbeRenderSupport}).
     * Turning a box makes it no longer axis-aligned, so this is the tightest axis-aligned box
     * around the turned one: exact at the four cardinal headings, a little loose between them.
     * The engine places it, by the rule its ray queries use ({@code ce_hit_box}).
     */
    public Entity.BoundingBox placed(double x, double feetY, double z, float yawDegrees,
                                     float scaleX, float scaleY, float scaleZ) {
        double[] box = EntityWorld.modelHitBox(x, feetY, z, minX, minY, minZ, maxX, maxY, maxZ,
                scaleX, scaleY, scaleZ, yawDegrees);
        return new Entity.BoundingBox(box[0], box[1], box[2], box[3], box[4], box[5]);
    }
}
