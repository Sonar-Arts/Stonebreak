package com.stonebreak.items;

import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.registry.ItemRegistry;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Defines non-placeable items in the game (tools, materials, consumables, etc.).
 *
 * <p><strong>Registry-backed.</strong> SBO-backed items pull their data from
 * {@link ItemRegistry} at class-init time. The SBO files under
 * {@code sbo/items/} are the source of truth for those.
 *
 * <p>The 3 remaining PNG-backed items (STICK, WOODEN_PICKAXE, WOODEN_AXE)
 * are hardcoded — they don't have SBOs yet, just flat PNG sprites under
 * {@code Items/Textures/}. Migrate them to SBO and they'll move to the
 * registry-backed list.
 *
 * <p>SBO files dropped into {@code sbo/items/} are auto-registered via the
 * promotion block at the end of class init.
 */
public final class ItemType implements Item {

    private static final Map<String, ItemType> BY_NAME = new LinkedHashMap<>();
    private static final Map<Integer, ItemType> BY_ID = new LinkedHashMap<>();
    /**
     * Stable lookup from SBO {@code objectId} (e.g. {@code "stonebreak:stick"})
     * to the corresponding {@link ItemType}. Used by callers that hold an
     * objectId rather than a numericId — e.g. recipe loading.
     */
    private static final Map<String, ItemType> BY_OBJECT_ID = new LinkedHashMap<>();
    /**
     * Maps an ItemType's enum name to the SBO objectId that backs it, when
     * the enum name doesn't match the default {@code "stonebreak:" + name}
     * convention.
     */
    private static final Map<String, String> OBJECT_ID_BY_ENUM_NAME = new LinkedHashMap<>();

    static {
        ItemRegistry.getInstance().scanAndLoad();
    }

    // ----- Hardcoded items (PNG-backed, no SBO yet). --------------------

    public static final ItemType STICK = createSentinel("STICK", 1001, "Stick", 1, 3, ItemCategory.MATERIALS, 64);
    public static final ItemType WOODEN_PICKAXE = createSentinel("WOODEN_PICKAXE", 1002, "Wooden Pickaxe", 3, 3, ItemCategory.TOOLS, 1);
    public static final ItemType WOODEN_AXE = createSentinel("WOODEN_AXE", 1003, "Wooden Axe", 8, 3, ItemCategory.TOOLS, 1);

    // PNG-backed sentinels still get an objectId mapping so recipe ingredients
    // and other objectId-keyed callers resolve consistently. The SBO files
    // exist under sbo/items/ but ItemType doesn't promote them since the enum
    // names already match.
    // The reverse mapping matters too: objectId-keyed SBO data (tool mining
    // stats, drop-table tool overrides) is looked up via objectIdFor().
    static {
        mapSentinel(STICK, "stonebreak:stick");
        mapSentinel(WOODEN_PICKAXE, "stonebreak:wooden_pickaxe");
        mapSentinel(WOODEN_AXE, "stonebreak:wooden_axe");
    }

    // ----- SBO-backed items. Data comes from sbo/items/ gameProperties. ---

    public static final ItemType PATTY_SMACKER = fromRegistry("stonebreak:patty_smacker", "PATTY_SMACKER");
    public static final ItemType SNOWBALL = fromRegistry("stonebreak:snowball", "SNOWBALL");
    public static final ItemType STONE_SHOVEL = fromRegistry("stonebreak:stone_shovel", "STONE_SHOVEL");
    public static final ItemType STONE_PICKAXE = fromRegistry("stonebreak:stone_pickaxe", "STONE_PICKAXE");
    public static final ItemType STONE_AXE = fromRegistry("stonebreak:stone_axe", "STONE_AXE");
    /** Hoes till soil (blocks.farming.Farmland); wheat seeds plant wheat on it, which gives wheat and more seeds. */
    public static final ItemType WOODEN_HOE = fromRegistry("stonebreak:wooden_hoe", "WOODEN_HOE");
    public static final ItemType STONE_HOE = fromRegistry("stonebreak:stone_hoe", "STONE_HOE");
    public static final ItemType WHEAT_SEEDS = fromRegistry("stonebreak:wheat_seeds", "WHEAT_SEEDS");
    public static final ItemType WHEAT = fromRegistry("stonebreak:wheat", "WHEAT");
    public static final ItemType SWORD = fromRegistry("stonebreak:sword", "SWORD");
    public static final ItemType WAR_AXE = fromRegistry("stonebreak:war_axe", "WAR_AXE");
    public static final ItemType WOODEN_SHOVEL = fromRegistry("stonebreak:wooden_shovel", "WOODEN_SHOVEL");
    public static final ItemType BANANA = fromRegistry("stonebreak:banana", "BANANA");
    /** Food (2 hearts); placed on grass it plants a blueberry bush (BlueberryBushPlanting). */
    public static final ItemType BLUEBERRY = fromRegistry("stonebreak:blueberry", "BLUEBERRY");

    /**
     * Wooden bucket (SBO 1.3, two states: "sb_wooden_bucket_empty" default
     * and "sb_wooden_bucket_water"). Replaces the legacy WOODEN_BUCKET +
     * WOODEN_BUCKET_WATER pair — water-vs-empty is now an ItemStack state
     * rather than a separate item type.
     */
    public static final ItemType WOODEN_BUCKET = fromRegistry("stonebreak:wooden_bucket", "WOODEN_BUCKET");
    public static final ItemType STAFF = fromRegistry("stonebreak:staff", "STAFF");
    public static final ItemType FISHING_ROD = fromRegistry("stonebreak:fishing_rod", "FISHING_ROD");
    public static final ItemType BASS = fromRegistry("stonebreak:bass", "BASS");
    public static final ItemType FEATHER = fromRegistry("stonebreak:feather", "FEATHER");
    public static final ItemType LEATHER = fromRegistry("stonebreak:leather", "LEATHER");
    public static final ItemType BOW = fromRegistry("stonebreak:bow", "BOW");
    public static final ItemType ARROW = fromRegistry("stonebreak:arrow", "ARROW");
    public static final ItemType CLAY_CHUNK = fromRegistry("stonebreak:clay_chunk", "CLAY_CHUNK");

    /**
     * Shears (SBO 1.8, texture-only). Right-clicking a sheep with these shears
     * it — see {@code SheepShearing.tryShear}. numericId 1034: the SBO shipped
     * with 1001, which collides with the hardcoded STICK sentinel and got the
     * registry promotion skipped.
     */
    public static final ItemType SHEARS = fromRegistry("stonebreak:shears", "SHEARS");
    /**
     * Dinghy (SBO 1.9, numericId 1037). Right-clicking places a
     * {@code vehicles.Dinghy} entity; the icon and held item draw the boat's
     * SBE model (see {@link ItemModels}) instead of the fallback sprite.
     */
    public static final ItemType DINGHY = fromRegistry("stonebreak:dinghy", "DINGHY");

    /** Worn in a trinket slot: helps a trained tinkerer craft by hand (crafting.CraftingRules). */
    public static final ItemType TINKERING_TOOLS = fromRegistry("stonebreak:tinkering_tools", "TINKERING_TOOLS");

    // ----- Meat (SBO, Food Items project). Animals drop the raw cut; a furnace or campfire cooks
    // it. Heal and goblin food values live in FoodRules. -------------------------------------

    public static final ItemType RAW_MUTTON = fromRegistry("stonebreak:raw_mutton", "RAW_MUTTON");
    public static final ItemType COOKED_MUTTON = fromRegistry("stonebreak:cooked_mutton", "COOKED_MUTTON");
    public static final ItemType RAW_BEEF = fromRegistry("stonebreak:raw_beef", "RAW_BEEF");
    public static final ItemType COOKED_BEEF = fromRegistry("stonebreak:cooked_beef", "COOKED_BEEF");
    public static final ItemType RAW_CHICKEN = fromRegistry("stonebreak:raw_chicken", "RAW_CHICKEN");
    public static final ItemType COOKED_CHICKEN = fromRegistry("stonebreak:cooked_chicken", "COOKED_CHICKEN");
    public static final ItemType RAW_GOOSE = fromRegistry("stonebreak:raw_goose", "RAW_GOOSE");
    public static final ItemType COOKED_GOOSE = fromRegistry("stonebreak:cooked_goose", "COOKED_GOOSE");

    public static final ItemType RAW_VULTURE = fromRegistry("stonebreak:raw_vulture", "RAW_VULTURE");
    public static final ItemType COOKED_VULTURE = fromRegistry("stonebreak:cooked_vulture", "COOKED_VULTURE");

    /** Off a Dire Vulture and out of its nest (mobs.vulture). */
    public static final ItemType VULTURE_FEATHER = fromRegistry("stonebreak:vulture_feather", "VULTURE_FEATHER");
    public static final ItemType BONE = fromRegistry("stonebreak:bone", "BONE");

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
        for (ItemRegistry.ItemEntry entry : ItemRegistry.getInstance().all()) {
            String enumName = ItemRegistry.sboNameToEnumName(entry.objectId());
            if (BY_NAME.containsKey(enumName) || BY_ID.containsKey(entry.numericId())) {
                continue;
            }
            SboGameplay.GameProperties gp = entry.properties();
            ItemCategory category = ItemRegistry.parseCategoryOrDefault(gp.categoryOrDefault());
            ItemType it = new ItemType(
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

    private ItemType(String enumName, int id, String name, int atlasX, int atlasY,
                     ItemCategory category, int maxStackSize) {
        this.enumName = enumName;
        this.id = id;
        this.name = name;
        this.atlasX = atlasX;
        this.atlasY = atlasY;
        this.category = category;
        this.maxStackSize = maxStackSize;
    }

    private static ItemType createSentinel(String enumName, int id, String name, int atlasX, int atlasY,
                                           ItemCategory category, int maxStackSize) {
        ItemType it = new ItemType(enumName, id, name, atlasX, atlasY, category, maxStackSize);
        registerInternal(it);
        return it;
    }

    private static void mapSentinel(ItemType sentinel, String objectId) {
        BY_OBJECT_ID.put(objectId, sentinel);
        OBJECT_ID_BY_ENUM_NAME.put(sentinel.enumName, objectId);
    }

    private static ItemType fromRegistry(String objectId, String enumName) {
        ItemRegistry.ItemEntry entry = ItemRegistry.getInstance().get(objectId)
                .orElseThrow(() -> new IllegalStateException(
                        "ItemType." + enumName + " requires SBO '" + objectId
                                + "' but none is registered. Check sbo/items/."));
        SboGameplay.GameProperties gp = entry.properties();
        ItemCategory category = ItemRegistry.parseCategoryOrDefault(gp.categoryOrDefault());
        ItemType it = new ItemType(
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
     * Returns the SBO objectId backing this ItemType, or {@code null} if
     * it isn't SBO-backed.
     */
    public static String objectIdFor(ItemType type) {
        return type == null ? null : OBJECT_ID_BY_ENUM_NAME.get(type.enumName);
    }

    /** The item's SBO in the registry: its sprite, its mesh, its game data. */
    public java.util.Optional<ItemRegistry.ItemEntry> entry() {
        return ItemRegistry.getInstance().get(objectIdFor(this));
    }

    private static void registerInternal(ItemType it) {
        BY_NAME.put(it.enumName, it);
        BY_ID.put(it.id, it);
    }

    // ----- Enum-compat static API -----

    public static ItemType[] values() {
        return BY_NAME.values().toArray(new ItemType[0]);
    }

    public static Collection<ItemType> all() {
        return Collections.unmodifiableCollection(BY_NAME.values());
    }

    public static ItemType valueOf(String name) {
        ItemType it = BY_NAME.get(name);
        if (it == null) {
            throw new IllegalArgumentException("No ItemType named " + name);
        }
        return it;
    }

    public static ItemType getById(int id) {
        return BY_ID.get(id);
    }

    /**
     * Look up an ItemType by its SBO {@code objectId}
     * (e.g. {@code "stonebreak:stick"}). Returns {@code null} if no item is
     * registered under that objectId.
     */
    public static ItemType getByObjectId(String objectId) {
        return objectId == null ? null : BY_OBJECT_ID.get(objectId);
    }

    public static ItemType getByName(String name) {
        if (name == null) return null;
        for (ItemType type : BY_NAME.values()) {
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
        return ItemRegistry.getInstance().get(objectId)
                .filter(ItemRegistry.ItemEntry::hasStates)
                .map(ItemRegistry.ItemEntry::defaultState)
                .orElse(null);
    }

    @Override
    public int getId() {
        return id;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public int getAtlasX() {
        return atlasX;
    }

    @Override
    public int getAtlasY() {
        return atlasY;
    }

    @Override
    public int getMaxStackSize() {
        return maxStackSize;
    }

    @Override
    public ItemCategory getCategory() {
        return category;
    }


    /** Health restored by eating this item; zero when it is not edible. See {@link FoodRules}. */
    public float getHealAmount() {
        return FoodRules.heal(this);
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
