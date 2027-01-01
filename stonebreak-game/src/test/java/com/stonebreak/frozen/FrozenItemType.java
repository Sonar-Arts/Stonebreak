package com.stonebreak.frozen;

import com.stonebreak.blocks.RenderLayer;
import com.stonebreak.items.ItemCategory;


import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenItemType {

    private static final Map<String, FrozenItemType> BY_NAME = new LinkedHashMap<>();
    private static final Map<Integer, FrozenItemType> BY_ID = new LinkedHashMap<>();
    /**
     * Stable lookup from SBO {@code objectId} (e.g. {@code "stonebreak:stick"})
     * to the corresponding {@link FrozenItemType}. Used by callers that hold an
     * objectId rather than a numericId — e.g. recipe loading.
     */
    private static final Map<String, FrozenItemType> BY_OBJECT_ID = new LinkedHashMap<>();
    /**
     * Maps an FrozenItemType's enum name to the SBO objectId that backs it, when
     * the enum name doesn't match the default {@code "stonebreak:" + name}
     * convention.
     */
    private static final Map<String, String> OBJECT_ID_BY_ENUM_NAME = new LinkedHashMap<>();

    static {
        
    }

    // ----- Hardcoded items (PNG-backed, no SBO yet). --------------------

    public static final FrozenItemType STICK = createSentinel("STICK", 1001, "Stick", 1, 3, ItemCategory.MATERIALS, 64);
    public static final FrozenItemType WOODEN_PICKAXE = createSentinel("WOODEN_PICKAXE", 1002, "Wooden Pickaxe", 3, 3, ItemCategory.TOOLS, 1);
    public static final FrozenItemType WOODEN_AXE = createSentinel("WOODEN_AXE", 1003, "Wooden Axe", 8, 3, ItemCategory.TOOLS, 1);

    // PNG-backed sentinels still get an objectId mapping so recipe ingredients
    // and other objectId-keyed callers resolve consistently. The SBO files
    // exist under sbo/items/ but FrozenItemType doesn't promote them since the enum
    // names already match.
    // The reverse mapping matters too: objectId-keyed SBO data (tool mining
    // stats, drop-table tool overrides) is looked up via objectIdFor().
    static {
        mapSentinel(STICK, "stonebreak:stick");
        mapSentinel(WOODEN_PICKAXE, "stonebreak:wooden_pickaxe");
        mapSentinel(WOODEN_AXE, "stonebreak:wooden_axe");
    }

    // ----- SBO-backed items. Data comes from sbo/items/ gameProperties. ---

    public static final FrozenItemType PATTY_SMACKER = fromRegistry("stonebreak:patty_smacker", "PATTY_SMACKER");
    public static final FrozenItemType SNOWBALL = fromRegistry("stonebreak:snowball", "SNOWBALL");
    public static final FrozenItemType STONE_SHOVEL = fromRegistry("stonebreak:stone_shovel", "STONE_SHOVEL");
    public static final FrozenItemType STONE_PICKAXE = fromRegistry("stonebreak:stone_pickaxe", "STONE_PICKAXE");
    public static final FrozenItemType STONE_AXE = fromRegistry("stonebreak:stone_axe", "STONE_AXE");
    /** Hoes till soil (blocks.farming.Farmland); wheat seeds plant wheat on it, which gives wheat and more seeds. */
    public static final FrozenItemType WOODEN_HOE = fromRegistry("stonebreak:wooden_hoe", "WOODEN_HOE");
    public static final FrozenItemType STONE_HOE = fromRegistry("stonebreak:stone_hoe", "STONE_HOE");
    public static final FrozenItemType WHEAT_SEEDS = fromRegistry("stonebreak:wheat_seeds", "WHEAT_SEEDS");
    public static final FrozenItemType WHEAT = fromRegistry("stonebreak:wheat", "WHEAT");
    public static final FrozenItemType SWORD = fromRegistry("stonebreak:sword", "SWORD");
    public static final FrozenItemType WAR_AXE = fromRegistry("stonebreak:war_axe", "WAR_AXE");
    public static final FrozenItemType WOODEN_SHOVEL = fromRegistry("stonebreak:wooden_shovel", "WOODEN_SHOVEL");
    public static final FrozenItemType BANANA = fromRegistry("stonebreak:banana", "BANANA");
    /** Food (2 hearts); placed on grass it plants a blueberry bush (BlueberryBushPlanting). */
    public static final FrozenItemType BLUEBERRY = fromRegistry("stonebreak:blueberry", "BLUEBERRY");

    /**
     * Wooden bucket (SBO 1.3, two states: "sb_wooden_bucket_empty" default
     * and "sb_wooden_bucket_water"). Replaces the legacy WOODEN_BUCKET +
     * WOODEN_BUCKET_WATER pair — water-vs-empty is now an ItemStack state
     * rather than a separate item type.
     */
    public static final FrozenItemType WOODEN_BUCKET = fromRegistry("stonebreak:wooden_bucket", "WOODEN_BUCKET");
    public static final FrozenItemType STAFF = fromRegistry("stonebreak:staff", "STAFF");
    public static final FrozenItemType FISHING_ROD = fromRegistry("stonebreak:fishing_rod", "FISHING_ROD");
    public static final FrozenItemType BASS = fromRegistry("stonebreak:bass", "BASS");
    public static final FrozenItemType FEATHER = fromRegistry("stonebreak:feather", "FEATHER");
    public static final FrozenItemType LEATHER = fromRegistry("stonebreak:leather", "LEATHER");
    public static final FrozenItemType BOW = fromRegistry("stonebreak:bow", "BOW");
    public static final FrozenItemType ARROW = fromRegistry("stonebreak:arrow", "ARROW");
    public static final FrozenItemType CLAY_CHUNK = fromRegistry("stonebreak:clay_chunk", "CLAY_CHUNK");

    /**
     * Shears (SBO 1.8, texture-only). Right-clicking a sheep with these shears
     * it — see {@code SheepShearing.tryShear}. numericId 1034: the SBO shipped
     * with 1001, which collides with the hardcoded STICK sentinel and got the
     * registry promotion skipped.
     */
    public static final FrozenItemType SHEARS = fromRegistry("stonebreak:shears", "SHEARS");
    /**
     * Dinghy (SBO 1.9, numericId 1037). Right-clicking places a
     * {@code vehicles.Dinghy} entity; the icon and held item draw the boat's
     * SBE model (see {@link FrozenItemModels}) instead of the fallback sprite.
     */
    public static final FrozenItemType DINGHY = fromRegistry("stonebreak:dinghy", "DINGHY");

    /** Worn in a trinket slot: helps a trained tinkerer craft by hand (crafting.CraftingRules). */
    public static final FrozenItemType TINKERING_TOOLS = fromRegistry("stonebreak:tinkering_tools", "TINKERING_TOOLS");

    // ----- Meat (SBO, Food Items project). Animals drop the raw cut; a furnace or campfire cooks
    // it. Heal and goblin food values live in FoodRules. -------------------------------------

    public static final FrozenItemType RAW_MUTTON = fromRegistry("stonebreak:raw_mutton", "RAW_MUTTON");
    public static final FrozenItemType COOKED_MUTTON = fromRegistry("stonebreak:cooked_mutton", "COOKED_MUTTON");
    public static final FrozenItemType RAW_BEEF = fromRegistry("stonebreak:raw_beef", "RAW_BEEF");
    public static final FrozenItemType COOKED_BEEF = fromRegistry("stonebreak:cooked_beef", "COOKED_BEEF");
    public static final FrozenItemType RAW_CHICKEN = fromRegistry("stonebreak:raw_chicken", "RAW_CHICKEN");
    public static final FrozenItemType COOKED_CHICKEN = fromRegistry("stonebreak:cooked_chicken", "COOKED_CHICKEN");
    public static final FrozenItemType RAW_GOOSE = fromRegistry("stonebreak:raw_goose", "RAW_GOOSE");
    public static final FrozenItemType COOKED_GOOSE = fromRegistry("stonebreak:cooked_goose", "COOKED_GOOSE");

    public static final FrozenItemType RAW_VULTURE = fromRegistry("stonebreak:raw_vulture", "RAW_VULTURE");
    public static final FrozenItemType COOKED_VULTURE = fromRegistry("stonebreak:cooked_vulture", "COOKED_VULTURE");

    /** Off a Dire Vulture and out of its nest (mobs.vulture). */
    public static final FrozenItemType VULTURE_FEATHER = fromRegistry("stonebreak:vulture_feather", "VULTURE_FEATHER");
    public static final FrozenItemType BONE = fromRegistry("stonebreak:bone", "BONE");

    // ----- SBO state name constants for the wooden bucket. ----------------

    public static final String BUCKET_STATE_EMPTY = "sb_wooden_bucket_empty";
    public static final String BUCKET_STATE_WATER = "sb_wooden_bucket_water";

    // ----- SBO state name constants for the fishing rod. ------------------

    public static final String FISHING_ROD_STATE_CAST = "Cast";
    public static final String FISHING_ROD_STATE_REELED_IN = "Reeled in";

    // ----- SBO state name constants for the bow. --------------------------

    public static final String BOW_STATE_DRAW1 = "bow1";
    public static final String BOW_STATE_DRAW2 = "bow2";
    public static final String BOW_STATE_DRAW3 = "bow3";
    public static final String BOW_STATE_DRAW4 = "bow4";

    // ----- Promote SBO entries that don't match a static-final field above.

    static {
        for (FrozenFiles.Entry entry : FrozenFiles.ITEMS.all()) {
            String enumName = FrozenFiles.sboNameToEnumName(entry.objectId());
            if (BY_NAME.containsKey(enumName) || BY_ID.containsKey(entry.numericId())) {
                continue;
            }
            FrozenGameplay.GameProperties gp = entry.properties();
            ItemCategory category = FrozenFiles.parseCategoryOrDefault(gp.categoryOrDefault());
            FrozenItemType it = new FrozenItemType(
                    enumName, gp.numericId(), entry.displayName(),
                    gp.atlasX(), gp.atlasY(), category, gp.maxStackSize());
            registerInternal(it);
            OBJECT_ID_BY_ENUM_NAME.put(enumName, entry.objectId());
            BY_OBJECT_ID.put(entry.objectId(), it);
        }
    }

    // ----- Instance fields (immutable) -----

    private final String enumName;
    private final int id;
    private final String name;
    private final int atlasX;
    private final int atlasY;
    private final ItemCategory category;
    private final int maxStackSize;

    private FrozenItemType(String enumName, int id, String name, int atlasX, int atlasY,
                     ItemCategory category, int maxStackSize) {
        this.enumName = enumName;
        this.id = id;
        this.name = name;
        this.atlasX = atlasX;
        this.atlasY = atlasY;
        this.category = category;
        this.maxStackSize = maxStackSize;
    }

    private static FrozenItemType createSentinel(String enumName, int id, String name, int atlasX, int atlasY,
                                           ItemCategory category, int maxStackSize) {
        FrozenItemType it = new FrozenItemType(enumName, id, name, atlasX, atlasY, category, maxStackSize);
        registerInternal(it);
        return it;
    }

    private static void mapSentinel(FrozenItemType sentinel, String objectId) {
        BY_OBJECT_ID.put(objectId, sentinel);
        OBJECT_ID_BY_ENUM_NAME.put(sentinel.enumName, objectId);
    }

    private static FrozenItemType fromRegistry(String objectId, String enumName) {
        FrozenFiles.Entry entry = FrozenFiles.ITEMS.get(objectId)
                .orElseThrow(() -> new IllegalStateException(
                        "FrozenItemType." + enumName + " requires SBO '" + objectId
                                + "' but none is registered. Check sbo/items/."));
        FrozenGameplay.GameProperties gp = entry.properties();
        ItemCategory category = FrozenFiles.parseCategoryOrDefault(gp.categoryOrDefault());
        FrozenItemType it = new FrozenItemType(
                enumName, gp.numericId(), entry.displayName(),
                gp.atlasX(), gp.atlasY(), category, gp.maxStackSize());
        registerInternal(it);
        // Remember the explicit objectId so it can be resolved later even
        // when it doesn't match the default "stonebreak:<enum>" convention.
        OBJECT_ID_BY_ENUM_NAME.put(enumName, objectId);
        BY_OBJECT_ID.put(objectId, it);
        return it;
    }

    /**
     * Returns the SBO objectId backing this FrozenItemType, or {@code null} if
     * it isn't SBO-backed.
     */
    public static String objectIdFor(FrozenItemType type) {
        return type == null ? null : OBJECT_ID_BY_ENUM_NAME.get(type.enumName);
    }

    private static void registerInternal(FrozenItemType it) {
        BY_NAME.put(it.enumName, it);
        BY_ID.put(it.id, it);
    }

    // ----- Enum-compat static API -----

    public static FrozenItemType[] values() {
        return BY_NAME.values().toArray(new FrozenItemType[0]);
    }

    public static Collection<FrozenItemType> all() {
        return Collections.unmodifiableCollection(BY_NAME.values());
    }

    public static FrozenItemType valueOf(String name) {
        FrozenItemType it = BY_NAME.get(name);
        if (it == null) {
            throw new IllegalArgumentException("No FrozenItemType named " + name);
        }
        return it;
    }

    public static FrozenItemType getById(int id) {
        return BY_ID.get(id);
    }

    /**
     * Look up an FrozenItemType by its SBO {@code objectId}
     * (e.g. {@code "stonebreak:stick"}). Returns {@code null} if no item is
     * registered under that objectId.
     */
    public static FrozenItemType getByObjectId(String objectId) {
        return objectId == null ? null : BY_OBJECT_ID.get(objectId);
    }

    public static FrozenItemType getByName(String name) {
        if (name == null) return null;
        for (FrozenItemType type : BY_NAME.values()) {
            if (type.name.equalsIgnoreCase(name)) {
                return type;
            }
        }
        return null;
    }

    // ----- Instance accessors -----

    public String name() {
        return enumName;
    }

    /**
     * The SBO default state (1.3+) a stack with no state shows, or {@code null}
     * when the item declares no states.
     */
    public String getDefaultState() {
        String objectId = OBJECT_ID_BY_ENUM_NAME.get(enumName);
        if (objectId == null) {
            return null;
        }
        return FrozenFiles.ITEMS.get(objectId)
                .filter(e -> e.sboData().hasStates())
                .map(e -> e.sboData().defaultStateName())
                .orElse(null);
    }

    public int getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getAtlasX() {
        return atlasX;
    }

    public int getAtlasY() {
        return atlasY;
    }

    public int getMaxStackSize() {
        return maxStackSize;
    }

    public ItemCategory getCategory() {
        return category;
    }


    /**
     * Checks if this item is a tool.
     * @return True if this item is in the TOOLS category
     */
    public boolean isTool() {
        return category == ItemCategory.TOOLS;
    }

    public boolean isFood() {
        return category == ItemCategory.FOOD;
    }

    @Override
    public String toString() {
        return enumName;
    }
}
