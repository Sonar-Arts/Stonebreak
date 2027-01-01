package com.stonebreak.items;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ContentAbi;
import com.stonebreak.abi.ContentAbi.sbg_item;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import com.stonebreak.items.registry.ItemRegistry;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The game's items that are no blocks, with what is asked of them all the time. Which there are and their values are libstonebreak's
 * ({@code sbg_item}, {@code stonebreak/content.h}, #479), out of the SBOs in {@code sbo/items/}; this class gives each a Java object.
 *
 * <p>Stick, wooden pickaxe and wooden axe are older than their SBOs, which count for everything but the values here. An SBO without a constant
 * is an item all the same.
 */
public final class ItemType implements Item {

    // Filled before the constants, which take their objects from here.
    private static final Map<String, ItemType> BY_NAME = new LinkedHashMap<>();
    private static final Map<Integer, ItemType> BY_ID = new LinkedHashMap<>();
    private static final Map<String, ItemType> BY_OBJECT_ID = new LinkedHashMap<>();

    static {
        MemorySegment content = GameContent.handle();
        try (Arena once = Arena.ofConfined()) {
            MemorySegment pointer = once.allocate(ValueLayout.ADDRESS);
            int count = GameLibrary.check(ContentAbi.sbg_content_items(content, pointer));
            MemorySegment rows = pointer.get(ValueLayout.ADDRESS, 0).reinterpret(sbg_item.BYTES * count);
            for (int i = 0; i < count; i++) {
                ItemType type = new ItemType(rows, sbg_item.BYTES * i);
                BY_NAME.put(type.enumName, type);
                BY_ID.put(type.id, type);
                BY_OBJECT_ID.put(type.objectId, type);
            }
        }
    }

    private static ItemType named(String name) {
        ItemType type = BY_NAME.get(name);
        if (type == null) throw new IllegalStateException("libstonebreak knows no item " + name + ": it is older or newer than these classes");
        return type;
    }

    // The lists in names.hpp, in their order (BlockTableParityTest).

    public static final ItemType STICK = named("STICK");
    public static final ItemType WOODEN_PICKAXE = named("WOODEN_PICKAXE");
    public static final ItemType WOODEN_AXE = named("WOODEN_AXE");

    public static final ItemType PATTY_SMACKER = named("PATTY_SMACKER");
    public static final ItemType SNOWBALL = named("SNOWBALL");
    public static final ItemType STONE_SHOVEL = named("STONE_SHOVEL");
    public static final ItemType STONE_PICKAXE = named("STONE_PICKAXE");
    public static final ItemType STONE_AXE = named("STONE_AXE");
    /** Hoes till soil (blocks.farming.Farmland); wheat seeds plant wheat on it, which gives wheat and more seeds. */
    public static final ItemType WOODEN_HOE = named("WOODEN_HOE");
    public static final ItemType STONE_HOE = named("STONE_HOE");
    public static final ItemType WHEAT_SEEDS = named("WHEAT_SEEDS");
    public static final ItemType WHEAT = named("WHEAT");
    public static final ItemType SWORD = named("SWORD");
    public static final ItemType WAR_AXE = named("WAR_AXE");
    public static final ItemType WOODEN_SHOVEL = named("WOODEN_SHOVEL");
    public static final ItemType BANANA = named("BANANA");
    /** Food (2 hearts); placed on grass it plants a blueberry bush (BlueberryBushPlanting). */
    public static final ItemType BLUEBERRY = named("BLUEBERRY");

    /**
     * Wooden bucket (SBO 1.3, two states: "sb_wooden_bucket_empty" default
     * and "sb_wooden_bucket_water"). Replaces the legacy WOODEN_BUCKET +
     * WOODEN_BUCKET_WATER pair — water-vs-empty is now an ItemStack state
     * rather than a separate item type.
     */
    public static final ItemType WOODEN_BUCKET = named("WOODEN_BUCKET");
    public static final ItemType STAFF = named("STAFF");
    public static final ItemType FISHING_ROD = named("FISHING_ROD");
    public static final ItemType BASS = named("BASS");
    public static final ItemType FEATHER = named("FEATHER");
    public static final ItemType LEATHER = named("LEATHER");
    public static final ItemType BOW = named("BOW");
    public static final ItemType ARROW = named("ARROW");
    public static final ItemType CLAY_CHUNK = named("CLAY_CHUNK");

    /**
     * Shears (SBO 1.8, texture-only). Right-clicking a sheep with these shears
     * it — see {@code SheepShearing.tryShear}. numericId 1034: the SBO shipped
     * with 1001, which collides with the hardcoded STICK sentinel and got the
     * registry promotion skipped.
     */
    public static final ItemType SHEARS = named("SHEARS");
    /**
     * Dinghy (SBO 1.9, numericId 1037). Right-clicking places a
     * {@code vehicles.Dinghy} entity; the icon and held item draw the boat's
     * SBE model (see {@link ItemModels}) instead of the fallback sprite.
     */
    public static final ItemType DINGHY = named("DINGHY");

    /** Worn in a trinket slot: helps a trained tinkerer craft by hand (crafting.CraftingRules). */
    public static final ItemType TINKERING_TOOLS = named("TINKERING_TOOLS");

    // ----- Meat (SBO, Food Items project). Animals drop the raw cut; a furnace or campfire cooks
    // it. Heal and goblin food values live in FoodRules. -------------------------------------

    public static final ItemType RAW_MUTTON = named("RAW_MUTTON");
    public static final ItemType COOKED_MUTTON = named("COOKED_MUTTON");
    public static final ItemType RAW_BEEF = named("RAW_BEEF");
    public static final ItemType COOKED_BEEF = named("COOKED_BEEF");
    public static final ItemType RAW_CHICKEN = named("RAW_CHICKEN");
    public static final ItemType COOKED_CHICKEN = named("COOKED_CHICKEN");
    public static final ItemType RAW_GOOSE = named("RAW_GOOSE");
    public static final ItemType COOKED_GOOSE = named("COOKED_GOOSE");

    public static final ItemType RAW_VULTURE = named("RAW_VULTURE");
    public static final ItemType COOKED_VULTURE = named("COOKED_VULTURE");

    /** Off a Dire Vulture and out of its nest (mobs.vulture). */
    public static final ItemType VULTURE_FEATHER = named("VULTURE_FEATHER");
    public static final ItemType BONE = named("BONE");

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

    private final String enumName;
    private final int id;
    private final String name;
    private final String objectId;
    private final int atlasX;
    private final int atlasY;
    private final ItemCategory category;
    private final int maxStackSize;

    private ItemType(MemorySegment row, long at) {
        enumName = NativeApi.text(sbg_item.get_name(row, at));
        id = sbg_item.get_number(row, at);
        name = NativeApi.text(sbg_item.get_title(row, at));
        objectId = NativeApi.text(sbg_item.get_object(row, at));
        atlasX = sbg_item.get_atlas_x(row, at);
        atlasY = sbg_item.get_atlas_y(row, at);
        category = ItemCategory.values()[sbg_item.get_category(row, at)];
        maxStackSize = sbg_item.get_max_stack(row, at);
    }

    /** The object id of its SBO, e.g. {@code "stonebreak:sword"}; null for null. */
    public static String objectIdFor(ItemType type) {
        return type == null ? null : type.objectId;
    }

    /** The item's SBO in the registry: its sprite, its mesh, its game data. */
    public java.util.Optional<ItemRegistry.ItemEntry> entry() {
        return ItemRegistry.getInstance().get(objectIdFor(this));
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
        return NativeApi.text(ContentAbi.sbg_content_default_state(GameContent.handle(), id));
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
