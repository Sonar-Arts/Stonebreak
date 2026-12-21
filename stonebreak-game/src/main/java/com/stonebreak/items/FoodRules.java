package com.stonebreak.items;

import java.util.Map;

/**
 * What every edible item is worth, in one table: the health a player gets back from eating it, and
 * how many goblins one of it feeds (camp food accounting). Items not listed are not food.
 *
 * <p>Heal is in health points ({@code PlayerConstants.HEALTH_PER_HEART} = 2 per heart). Cooked meat
 * always heals more than the raw cut it came from. Goblin food is per item: a sheep's mutton feeds
 * two goblins, a cow's beef three, a chicken or goose leg one — and cooking does not change it.
 * Goblins only ever EAT cooked meat: a raw cut counts toward the meals a camp has put by (it will be
 * cooked), but nobody eats it until a cook has had it on the fire ({@link #goblinEdible}).
 */
public final class FoodRules {

    /**
     * @param heal       health restored when a player eats it
     * @param goblinFood goblins one item feeds
     * @param cooked     whether it has been cooked (goblins eat only cooked meat)
     */
    public record FoodValue(float heal, int goblinFood, boolean cooked) {
        static final FoodValue NONE = new FoodValue(0.0f, 0, false);
    }

    /** Built on first use: the meat constants are only valid once ItemType has initialised. */
    private static volatile Map<ItemType, FoodValue> table;

    private FoodRules() {
    }

    private static Map<ItemType, FoodValue> table() {
        Map<ItemType, FoodValue> t = table;
        if (t == null) {
            t = Map.ofEntries(
                    Map.entry(ItemType.BANANA, new FoodValue(4.0f, 0, false)),
                    Map.entry(ItemType.BLUEBERRY, new FoodValue(4.0f, 0, false)),
                    Map.entry(ItemType.RAW_MUTTON, new FoodValue(2.0f, 2, false)),
                    Map.entry(ItemType.COOKED_MUTTON, new FoodValue(6.0f, 2, true)),
                    Map.entry(ItemType.RAW_BEEF, new FoodValue(3.0f, 3, false)),
                    Map.entry(ItemType.COOKED_BEEF, new FoodValue(8.0f, 3, true)),
                    Map.entry(ItemType.RAW_CHICKEN, new FoodValue(2.0f, 1, false)),
                    Map.entry(ItemType.COOKED_CHICKEN, new FoodValue(5.0f, 1, true)),
                    Map.entry(ItemType.RAW_GOOSE, new FoodValue(2.0f, 1, false)),
                    Map.entry(ItemType.COOKED_GOOSE, new FoodValue(5.0f, 1, true)),
                    Map.entry(ItemType.RAW_VULTURE, new FoodValue(2.0f, 2, false)),
                    Map.entry(ItemType.COOKED_VULTURE, new FoodValue(6.0f, 2, true)));
            table = t;
        }
        return t;
    }

    public static FoodValue valueOf(Item item) {
        return item instanceof ItemType type ? table().getOrDefault(type, FoodValue.NONE) : FoodValue.NONE;
    }

    /** Health a player gets back from eating {@code item}; zero when it is not edible. */
    public static float heal(Item item) {
        return valueOf(item).heal();
    }

    /** How many goblins one {@code item} feeds; zero for anything that is not meat. */
    public static int goblinFood(Item item) {
        return valueOf(item).goblinFood();
    }

    /** Meat — what goblins hunt for, carry home and eat. */
    public static boolean isMeat(Item item) {
        return goblinFood(item) > 0;
    }

    /** Meat a goblin may eat: cooked. Raw meat must go on a fire first. */
    public static boolean goblinEdible(Item item) {
        FoodValue v = valueOf(item);
        return v.goblinFood() > 0 && v.cooked();
    }

    /** Raw meat: worth a meal once cooked, eaten by nobody before. */
    public static boolean isRawMeat(Item item) {
        FoodValue v = valueOf(item);
        return v.goblinFood() > 0 && !v.cooked();
    }

    /** Built on first use (see {@link #table}). */
    private static volatile Map<ItemType, ItemType> cookedTable;

    /**
     * What a raw cut becomes on the fire ({@code null} for anything that is not raw meat). The same
     * pairs the furnace and campfire smelt (FoodRulesTest pins it to the smelting recipes); used when
     * a frozen camp's cook works through its time away without a fire in the world to use.
     */
    public static ItemType cookedOf(Item item) {
        Map<ItemType, ItemType> m = cookedTable;
        if (m == null) {
            m = Map.of(
                    ItemType.RAW_MUTTON, ItemType.COOKED_MUTTON,
                    ItemType.RAW_BEEF, ItemType.COOKED_BEEF,
                    ItemType.RAW_CHICKEN, ItemType.COOKED_CHICKEN,
                    ItemType.RAW_GOOSE, ItemType.COOKED_GOOSE,
                    ItemType.RAW_VULTURE, ItemType.COOKED_VULTURE);
            cookedTable = m;
        }
        return item instanceof ItemType type ? m.get(type) : null;
    }
}
