package com.stonebreak.items;

import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_food;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import java.lang.foreign.MemorySegment;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What every edible item is worth, as libstonebreak has it ({@code items.cpp}): the health a player gets back from eating it, and
 * how many goblins one of it feeds (camp food accounting). 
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

    private FoodRules() {
    }

    private static final Map<Item, Food> KNOWN = new ConcurrentHashMap<>();

    /** With what it becomes on a fire. */
    private record Food(FoodValue value, int becomes) {
        static final Food NONE = new Food(FoodValue.NONE, 0);

        static Food of(Item item) {
            try (Scratch s = Scratch.open()) {
                MemorySegment food = s.bytes(sbg_food.BYTES);
                if (ItemsAbi.sbg_item_food(GameContent.handle(), item.getId(), food) == 0) return NONE;
                return new Food(new FoodValue(sbg_food.get_heal(food), sbg_food.get_goblins(food), sbg_food.get_cooked(food) != 0),
                        sbg_food.get_becomes(food));
            }
        }
    }

    private static Food food(Item item) {
        return item instanceof ItemType ? KNOWN.computeIfAbsent(item, Food::of) : Food.NONE;
    }

    public static FoodValue valueOf(Item item) {
        return food(item).value();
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

    /**
     * What a raw cut becomes on the fire ({@code null} for anything that is not raw meat). The same
     * pairs the furnace and campfire smelt (FoodRulesTest pins it to the smelting recipes); used when
     * a frozen camp's cook works through its time away without a fire in the world to use.
     */
    public static ItemType cookedOf(Item item) {
        return ItemType.getById(food(item).becomes());
    }
}
