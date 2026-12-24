package com.stonebreak.items.registry;

import com.stonebreak.assets.GameAssets;
import com.stonebreak.assets.HotReload;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.items.ItemCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Authoritative auto-populated registry of game items, sourced from SBO files
 * under {@code sbo/items/} (texture-only SBOs, format 1.2+; since 1.13 they may also carry a
 * generated mesh of the sprite, see {@link ItemEntry#meshBytesFor}).
 *
 * <p>Mirrors {@link com.stonebreak.blocks.registry.BlockRegistry} for the item
 * domain. SBO files dropped into {@code sbo/items/} appear here on next
 * registry load with no enum edits required.
 *
 * <p>Indexed by both namespaced object ID (e.g. {@code "stonebreak:sword"})
 * and stable numeric ID. The numeric ID is sourced from the SBO's
 * {@link SboGameplay.GameProperties} and lives in the 1000+ range to avoid
 * collision with block IDs.
 */
public final class ItemRegistry {

    private static final Logger logger = LoggerFactory.getLogger(ItemRegistry.class);
    private static final ItemRegistry INSTANCE = new ItemRegistry();

    public static ItemRegistry getInstance() {
        return INSTANCE;
    }

    /** Replaced as a whole: other threads (the integrated server) read while a reload loads. */
    private volatile Map<String, ItemEntry> byObjectId = Map.of();
    private volatile Map<Integer, ItemEntry> byNumericId = Map.of();
    private volatile boolean loaded = false;

    private ItemRegistry() {}

    /**
     * Take the SBOs of {@code sbo/items/} from {@link GameAssets} and register
     * every texture-only SBO of {@code objectType=item} found. Idempotent —
     * subsequent calls clear and re-load.
     *
     * @return number of items registered
     */
    public synchronized int scanAndLoad() {
        return load(GameAssets.items());
    }

    /** Hot reload: the items as they are now, as far as a running game can take them. */
    public synchronized int reload() {
        if (!loaded) return scanAndLoad();
        return load(HotReload.replaceable(
                byObjectId.values().stream().map(ItemEntry::sboData).toList(), GameAssets.items()));
    }

    private int load(Collection<SBOParseResult> items) {
        Map<String, ItemEntry> byObjectId = new LinkedHashMap<>();
        Map<Integer, ItemEntry> byNumericId = new LinkedHashMap<>();

        int registered = 0;
        for (SBOParseResult result : items) {
            if (!"item".equalsIgnoreCase(result.getObjectType())) {
                logger.warn("Skipping non-item SBO in items folder: {} (type={})",
                        result.getObjectId(), result.getObjectType());
                continue;
            }
            if (!result.isTextureOnly()) {
                logger.warn("Skipping item SBO without texture payload: {}", result.getObjectId());
                continue;
            }

            SboGameplay.GameProperties gp = SboGameplay.of(result.manifest()).gameProperties();
            if (gp == null) {
                logger.warn("Skipping item SBO missing gameProperties: {}", result.getObjectId());
                continue;
            }

            // Note: we don't promote into ItemType here. ItemType's own
            // static initializer reads from this registry to create
            // instances for both hardcoded constants and SBO-only items.
            ItemEntry entry = new ItemEntry(result.getObjectId(), result.getObjectName(), gp, result);
            ItemEntry prev = byObjectId.put(entry.objectId(), entry);
            if (prev != null) {
                logger.warn("Duplicate item objectId '{}' — keeping last loaded", entry.objectId());
            }
            if (gp.numericId() >= 0) {
                ItemEntry prevById = byNumericId.put(gp.numericId(), entry);
                if (prevById != null && !prevById.objectId().equals(entry.objectId())) {
                    logger.error("Item numeric ID collision: {} and {} both claim id={}",
                            prevById.objectId(), entry.objectId(), gp.numericId());
                }
            }
            registered++;
        }

        this.byObjectId = byObjectId;
        this.byNumericId = byNumericId;
        loaded = true;
        logger.info("ItemRegistry: loaded {} items", registered);
        return registered;
    }

    /** Lazy-load if {@link #scanAndLoad()} hasn't been called yet. */
    private void ensureLoaded() {
        if (loaded) return;
        synchronized (this) {
            if (!loaded) scanAndLoad();
        }
    }

    public Optional<ItemEntry> get(String objectId) {
        ensureLoaded();
        return Optional.ofNullable(byObjectId.get(objectId));
    }

    public Optional<ItemEntry> getById(int numericId) {
        ensureLoaded();
        return Optional.ofNullable(byNumericId.get(numericId));
    }

    public Collection<ItemEntry> all() {
        ensureLoaded();
        return Collections.unmodifiableCollection(byObjectId.values());
    }

    public boolean contains(String objectId) {
        ensureLoaded();
        return byObjectId.containsKey(objectId);
    }

    public int size() {
        ensureLoaded();
        return byObjectId.size();
    }

    /**
     * Drop the namespace prefix and uppercase the local part:
     * {@code "stonebreak:sword"} → {@code "SWORD"}. Used by {@code ItemType}
     * to derive default names for SBO-only items.
     */
    public static String sboNameToEnumName(String objectId) {
        int colon = objectId.indexOf(':');
        String local = colon >= 0 ? objectId.substring(colon + 1) : objectId;
        return local.toUpperCase();
    }

    /**
     * Parse the SBO {@code gameProperties.category} string into the game's
     * {@link ItemCategory}. Falls back to {@code TOOLS} for unknown values.
     */
    public static ItemCategory parseCategoryOrDefault(String raw) {
        if (raw == null || raw.isBlank()) return ItemCategory.TOOLS;
        try {
            return ItemCategory.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return ItemCategory.TOOLS;
        }
    }

    /**
     * Immutable record of one registered item.
     */
    public record ItemEntry(
            String objectId,
            String displayName,
            SboGameplay.GameProperties properties,
            SBOParseResult sboData
    ) {
        public int numericId() { return properties.numericId(); }
        public int atlasX() { return properties.atlasX(); }
        public int atlasY() { return properties.atlasY(); }
        public int maxStackSize() { return properties.maxStackSize(); }
        public String category() { return properties.categoryOrDefault(); }

        /** Raw OMT bytes for the item's default texture (decode with OMTReader). */
        public byte[] omtBytes() { return sboData.embeddedOmtBytes(); }

        /** True when this item declares one or more named states (1.3+). */
        public boolean hasStates() { return sboData.hasStates(); }

        /** Default state name (1.3+); null when {@link #hasStates()} is false. */
        public String defaultState() { return sboData.defaultStateName(); }

        /** All declared state names in author-defined order; empty when no states. */
        public java.util.Set<String> stateNames() {
            return java.util.Collections.unmodifiableSet(sboData.stateOmtBytes().keySet());
        }

        /**
         * OMT bytes for a specific state, or the default OMT when {@code state}
         * is null/blank/unknown. Falls back to the legacy texture for items
         * without states.
         */
        public byte[] omtBytesFor(String state) {
            if (!hasStates() || state == null || state.isBlank()) return omtBytes();
            byte[] specific = sboData.stateOmtBytes().get(state);
            return specific != null ? specific : omtBytes();
        }

        /** True when the item's sprite (or any state's) carries a generated 3D mesh (SBO 1.13+). */
        public boolean hasMesh() { return sboData.hasMesh(); }

        /**
         * The generated mesh OMO drawn for {@code state}, or null when that picture has none (then it
         * draws as its voxelized sprite). Follows {@link #omtBytesFor}: a null/blank/unknown state, or an
         * item without states, gets the default mesh; a declared state gets only its own - never the
         * default mesh, which is a different picture.
         */
        public byte[] meshBytesFor(String state) { return sboData.meshBytesFor(state); }
    }
}
