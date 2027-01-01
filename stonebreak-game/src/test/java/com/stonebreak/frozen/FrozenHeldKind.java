package com.stonebreak.frozen;



import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.rendering.sbo.SBOHandMeshRegistry;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public enum FrozenHeldKind {
    /** Nothing in hand (or nothing drawable). */
    NONE,
    /** A placeable block: its hand mesh (SBO display mesh or a textured cube), a unit cube on the origin. */
    BLOCK,
    /**
     * A one-handed weapon (its SBO carries {@code weapon} but no {@code tool} data: sword, dagger, war axe, staff)
     * drawn as its mesh: the handle-to-tip diagonal of the image (bottom-left to top-right) along +Y,
     * gripped like a handle.
     */
    TOOL,
    /** Any other sprite item (food, materials, a bucket): the image held upright, its front facing out. */
    ITEM,
    /** An item drawn as a 3D model ({@link FrozenItemModels}): the model at its origin. */
    MODEL,
    /**
     * A mining tool (its SBO carries {@code tool} data: pickaxes, shovels, axes; 2026-11-29): drawn and gripped like
     * {@link #TOOL} but larger, and held with both hands (the left hand on the handle below the right).
     */
    TWO_HANDED,
    /**
     * A sprite item held in the LEFT hand (its SBO {@code held} grip is on {@code grip_l}: the bow; 2026-11-29): the
     * left hand wraps the middle of its wood, the right hand draws the string.
     */
    BOW;

    private static final Map<Item, FrozenHeldKind> CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, CACHE::clear);
    }

    /** The graph parameter value. */
    public int graphValue() {
        return ordinal();
    }

    /** How {@code item} is drawn in a hand; {@link #NONE} when it is not drawable there. Cached per object. */
    public static FrozenHeldKind of(Item item) {
        return item == null ? NONE : CACHE.computeIfAbsent(item, FrozenHeldKind::resolve);
    }

    /** Was {@code Item.hasIcon}. */
    public static boolean hasIcon(Item item) {
        if (item.getAtlasX() != -1 && item.getAtlasY() != -1) return true;
        if (item instanceof ItemType itemType) return itemType.entry().isPresent();
        if (item instanceof BlockType blockType && blockType != BlockType.AIR) {
            return com.stonebreak.blocks.registry.BlockRegistry.getInstance().getById(blockType.getId()).map(entry -> entry.sboData() != null).orElse(false);
        }
        return false;
    }

    private static FrozenHeldKind resolve(Item item) {
        if (item instanceof BlockType block) {
            return (block != BlockType.AIR && hasIcon(block)) ? BLOCK : NONE;
        }
        if (FrozenItemModels.of(item) != null) return MODEL;
        if (item instanceof ItemType type
                && ((type.getAtlasX() >= 0 && type.getAtlasY() >= 0) || type.entry().isPresent())) {
            if (FrozenHeldGrips.isMiningTool(type)) return TWO_HANDED;
            if (FrozenHeldGrips.isHeldInTheLeftHand(type)) return BOW;
            return FrozenHeldGrips.isToolOrWeapon(type) ? TOOL : ITEM;
        }
        return NONE;
    }
}
