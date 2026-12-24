package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.assets.AssetCaches;
import com.stonebreak.assets.GameAssets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Map;

/**
 * Registry of SBE-driven entity assets, indexed by SBE {@code objectId}.
 *
 * <p>Mirrors {@code SBOBlockRegistry}: drop a {@code .sbe} file into the
 * {@code sbe/Mobs/} resource folder and {@link #scanAndLoad()} discovers,
 * decodes (via {@link GameAssets}) and registers it under the object id
 * declared in its manifest — no per-entity loader class required.
 *
 * <p>Entities reference their asset by object id (see
 * {@code EntityType.getSbeObjectId()}); the renderer stays entity-blind.
 */
public final class SbeEntityRegistry {

    private static final Logger logger = LoggerFactory.getLogger(SbeEntityRegistry.class);

    /** Empty until {@link #scanAndLoad()}, then the catalog of {@link GameAssets}. */
    private static volatile Map<String, EntityAsset> byObjectId = Map.of();

    private SbeEntityRegistry() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Discover and load every {@code .sbe} file under {@code sbe/Mobs/} and {@code sbe/Vehicles/},
     * indexing each by its manifest object id. Failures on individual files are
     * logged and skipped. Safe to call again to rescan.
     *
     * @return the number of entities successfully registered
     */
    public static synchronized int scanAndLoad() {
        byObjectId = GameAssets.entities();
        AssetCaches.drop(AssetCaches.From.MODELS);
        logger.info("SBE entity registry: {} entit(ies) loaded", byObjectId.size());
        return byObjectId.size();
    }

    /**
     * Asset for an SBE object id (e.g. {@code stonebreak:cow}), or {@code null}
     * if none is registered.
     */
    public static EntityAsset get(String objectId) {
        return objectId == null ? null : byObjectId.get(objectId);
    }

    /** Whether an object id is registered. */
    public static boolean contains(String objectId) {
        return objectId != null && byObjectId.containsKey(objectId);
    }

    /** All registered entity assets. */
    public static Collection<EntityAsset> getAll() {
        return byObjectId.values();
    }

    /** Number of registered entities. */
    public static int size() {
        return byObjectId.size();
    }
}
