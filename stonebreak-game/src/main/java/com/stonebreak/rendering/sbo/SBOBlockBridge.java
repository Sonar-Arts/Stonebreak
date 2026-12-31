package com.stonebreak.rendering.sbo;

import com.openmason.engine.rig.RigClip;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.blocks.BlockType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bridges SBO object IDs to BlockType instances.
 * When an SBO block is registered, its texture data overrides
 * the legacy atlas coordinates for that BlockType.
 *
 * <p>Mapping is resolved dynamically via {@link BlockType#getByObjectId(String)} —
 * any SBO whose objectId resolves to a registered BlockType is bridged
 * automatically. Drop a new {@code .sbo} into {@code sbo/blocks/} and it
 * will be picked up here without code changes.
 */
public class SBOBlockBridge {

    private static final Logger logger = LoggerFactory.getLogger(SBOBlockBridge.class);

    /** Replaced as a whole: sound and FX lookups may come from other threads. */
    private volatile Map<BlockType, SBOParseResult> sboByBlockType = Map.of();

    /**
     * Lazily-parsed animation clips (1.6+), keyed "{blockTypeName}/{stateName}".
     * Raw {@code .omanim} bytes live in the parse result; decoding to a
     * {@link RigClip} happens once on first request. A parse failure is
     * cached as absent so a corrupt clip doesn't re-log every frame.
     */
    private final Map<String, java.util.Optional<RigClip>> clipCache = new ConcurrentHashMap<>();


    /**
     * Initialize the bridge from a populated registry.
     * Maps each SBO's objectId to the corresponding BlockType via
     * {@link BlockType#getByObjectId(String)}.
     *
     * @param registry the loaded SBO block registry
     */
    public void initialize(SBOBlockRegistry registry) {
        Map<BlockType, SBOParseResult> sboByBlockType = new HashMap<>();
        for (SBOParseResult result : registry.getAll()) {
            String objectId = result.getObjectId();
            BlockType blockType = BlockType.getByObjectId(objectId);
            if (blockType != null) {
                sboByBlockType.put(blockType, result);
                logger.info("Bridged SBO {} -> BlockType.{}", objectId, blockType.name());
            } else {
                logger.debug("No BlockType registered for SBO objectId: {}", objectId);
            }
        }

        this.sboByBlockType = sboByBlockType;
        clipCache.clear();
        com.stonebreak.audio.BlockSounds.invalidate();
        com.stonebreak.fx.bindings.BlockFx.invalidate();
        logger.info("SBO bridge: {} blocks mapped", sboByBlockType.size());
    }

    /**
     * Check if a BlockType has an SBO override.
     *
     * @param blockType the block type to check
     * @return true if an SBO definition exists for this block type
     */
    public boolean isSBOBlock(BlockType blockType) {
        return sboByBlockType.containsKey(blockType);
    }

    /**
     * Get the SBO parse result for a BlockType.
     *
     * @param blockType the block type
     * @return the SBO data, or null if not an SBO block
     */
    public SBOParseResult getSBODefinition(BlockType blockType) {
        return sboByBlockType.get(blockType);
    }

    /**
     * The animation clip of a BlockType's state, or {@code null} when the state
     * has none or it fails to decode (1.6+). Decoded from the embedded
     * {@code .omanim} bytes when it is first asked for, and cached.
     *
     * <p>Note: the clip's own {@code loop()} flag is superseded by the SBO
     * state's animation ref, which carries the authored loop/play-once choice
     * from the export.
     */
    public RigClip getStateClip(BlockType blockType, String stateName) {
        SBOParseResult result = sboByBlockType.get(blockType);
        if (result == null || stateName == null) return null;
        byte[] bytes = result.clipBytesFor(stateName);
        if (bytes == null) return null;

        String key = blockType.name() + "/" + stateName;
        return clipCache.computeIfAbsent(key, k -> {
            try {
                return java.util.Optional.of(RigClip.read(bytes));
            } catch (IOException e) {
                logger.error("Failed to decode animation clip for {} state '{}'",
                        blockType.name(), stateName, e);
                return java.util.Optional.empty();
            }
        }).orElse(null);
    }

    /**
     * Get the number of bridged SBO blocks.
     */
    public int size() {
        return sboByBlockType.size();
    }

    // Render layer / transparency resolution lives in
    // com.stonebreak.blocks.BlockRenderTraits (read via BlockType) — the
    // SBO manifest plus authored face materials, resolved once at registry load.
}
