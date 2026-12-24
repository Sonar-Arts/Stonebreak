package com.stonebreak.rendering.sbo;

import com.stonebreak.assets.GameAssets;
import com.stonebreak.assets.HotReload;
import com.stonebreak.format.sbo.SBOParseResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Registry for SBO-based block definitions.
 * Takes the parsed {@code .sbo} files of the {@code sbo/blocks/} resource folder from
 * {@link GameAssets} and indexes them by object ID.
 *
 * <p>SBO files are treated like lego bricks — drop them into the
 * {@code sbo/blocks/} resource folder and they're automatically loaded.
 */
public class SBOBlockRegistry {

    private static final Logger logger = LoggerFactory.getLogger(SBOBlockRegistry.class);

    private final Map<String, SBOParseResult> registryById = new LinkedHashMap<>();

    /**
     * Fill the registry with every SBO block that loads (failures are logged and left out).
     *
     * @return number of successfully loaded SBO blocks
     */
    public int scanAndLoad() {
        load(GameAssets.blocks());
        logger.info("SBO block registry: {} blocks", registryById.size());
        return registryById.size();
    }

    /** Hot reload: the blocks as they are now, as far as a running game can take them. */
    public void reload() {
        load(HotReload.replaceable(List.copyOf(registryById.values()), GameAssets.blocks()));
    }

    private void load(Collection<SBOParseResult> blocks) {
        registryById.clear();
        for (SBOParseResult result : blocks) {
            registryById.put(result.getObjectId(), result);
        }
    }

    /**
     * Get a parsed SBO block by its object ID (e.g., "stonebreak:dirt").
     *
     * @param objectId the SBO object ID
     * @return the parse result, or null if not found
     */
    public SBOParseResult getByObjectId(String objectId) {
        return registryById.get(objectId);
    }

    /**
     * Get all loaded SBO block definitions.
     *
     * @return unmodifiable collection of all parse results
     */
    public Collection<SBOParseResult> getAll() {
        return Collections.unmodifiableCollection(registryById.values());
    }

    /**
     * Check if an object ID is registered.
     */
    public boolean contains(String objectId) {
        return registryById.containsKey(objectId);
    }

    /**
     * Get the count of registered SBO blocks.
     */
    public int size() {
        return registryById.size();
    }
}
