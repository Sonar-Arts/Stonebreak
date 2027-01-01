package com.stonebreak.items;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenCombatRolls;
import com.stonebreak.frozen.FrozenDamageDice;
import com.stonebreak.frozen.FrozenDamageRoll;
import com.stonebreak.frozen.FrozenFoodRules;
import com.stonebreak.frozen.FrozenHeldGrip;
import com.stonebreak.frozen.FrozenHeldGrips;
import com.stonebreak.frozen.FrozenHeldKind;
import com.stonebreak.frozen.FrozenItemLookup;
import com.stonebreak.frozen.FrozenItemModels;
import com.stonebreak.frozen.FrozenItemStack;
import com.stonebreak.frozen.FrozenStartingItems;
import com.stonebreak.frozen.FrozenToolMiningRules;
import com.stonebreak.frozen.FrozenWeaponRules;
import com.stonebreak.frozen.FrozenWeaponTooltip;
import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.held.HeldGrip;
import com.stonebreak.items.held.HeldGrips;
import com.stonebreak.items.held.HeldKind;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.WeaponRules;
import com.stonebreak.items.weapon.WeaponTooltip;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** What every item is good for: libstonebreak against the Java before it (#479), to the last bit. */
class ItemRulesParityTest {

    private static final List<Item> ALL = new ArrayList<>();

    static {
        ALL.addAll(Arrays.asList(BlockType.values()));
        ALL.addAll(ItemType.all());
    }

    private static String plain(Object frozen) {
        return String.valueOf(frozen).replace("Frozen", "");
    }

    @Test
    void everyItemsRules() {
        for (Item item : ALL) {
            assertEquals(plain(FrozenFoodRules.valueOf(item)), FoodRules.valueOf(item).toString(), item.getName());
            assertEquals(FrozenFoodRules.cookedOf(item), FoodRules.cookedOf(item), item.getName());
            assertEquals(FrozenFoodRules.isMeat(item) + "" + FrozenFoodRules.goblinEdible(item) + FrozenFoodRules.isRawMeat(item) + FrozenFoodRules.heal(item),
                FoodRules.isMeat(item) + "" + FoodRules.goblinEdible(item) + FoodRules.isRawMeat(item) + FoodRules.heal(item));
            assertEquals(FrozenHeldKind.hasIcon(item), item.hasIcon(), item.getName());
            assertEquals(FrozenHeldKind.of(item).name(), HeldKind.of(item).name(), item.getName());
            assertEquals(plain(FrozenItemModels.of(item)), String.valueOf(ItemModels.of(item)));
            FrozenHeldGrip was = FrozenHeldGrips.of(item);
            HeldGrip is = HeldGrips.of(item);
            assertEquals(was == null ? null : was.socket() + was.local() + was.points(), is == null ? null : is.socket() + is.local() + is.points(), item.getName());
            assertEquals(FrozenWeaponTooltip.text(item), WeaponTooltip.text(item));
            if (item instanceof ItemType type) {
                assertEquals(plain(FrozenWeaponRules.statsFor(type)), WeaponRules.statsFor(type).toString(), item.getName());
                assertEquals(FrozenToolMiningRules.toolDataFor(type), ToolMiningRules.toolDataFor(type));
            }
        }
        assertEquals(plain(FrozenWeaponRules.statsFor(null)), WeaponRules.statsFor(null).toString());
        assertEquals(Arrays.stream(FrozenStartingItems.ENTRIES).map(ItemRulesParityTest::plain).toList(), Arrays.stream(StartingItems.ENTRIES).map(String::valueOf).toList());
    }

    @Test
    void everyBlockIsMinedAsFastWithEverything() {
        List<Item> held = new ArrayList<>(ItemType.all());
        held.add(BlockType.STONE);
        held.add(BlockType.AIR);
        for (BlockType block : BlockType.values()) {
            for (Item item : held) {
                assertEquals(FrozenToolMiningRules.breakSeconds(new FrozenItemStack(item, 1), block), ToolMiningRules.breakSeconds(new ItemStack(item, 1), block), item + " on " + block);
                if (!(item instanceof ItemType tool)) continue;
                assertEquals(FrozenToolMiningRules.hardnessMultiplier(tool, block), ToolMiningRules.hardnessMultiplier(tool, block));
                assertEquals(FrozenToolMiningRules.effectiveHardness(tool, block, 0.3f), ToolMiningRules.effectiveHardness(tool, block, 0.3f));
            }
            assertEquals(FrozenToolMiningRules.breakSeconds(null, block), ToolMiningRules.breakSeconds(null, block));
        }
        Random r = new Random(1);
        String[] materials = {"stone", " Stone", "wood", "", " ", null, "ore"};
        for (int i = 0; i < 3000; i++) {
            SboGameplay.ToolData tool = r.nextInt(6) == 0 ? null : new SboGameplay.ToolData("axe", r.nextInt(4), 0.1f + r.nextFloat() * 1.5f, List.of("stone", "ore").subList(0, r.nextInt(3)), null, null);
            String m = materials[r.nextInt(materials.length)];
            int tier = r.nextInt(5) - 1;
            float hardness = r.nextInt(10) == 0 ? Float.POSITIVE_INFINITY : r.nextFloat() * 5;
            assertEquals(FrozenToolMiningRules.hardnessMultiplier(tool, m, tier), ToolMiningRules.hardnessMultiplier(tool, m, tier));
            assertEquals(FrozenToolMiningRules.effectiveHardness(tool, m, tier, hardness), ToolMiningRules.effectiveHardness(tool, m, tier, hardness));
        }
        for (String t : new String[]{null, "", "wood", "WOODEN", " iron ", "7", "+2", "-1", "x", "2.5"}) assertEquals(FrozenToolMiningRules.parseTier(t), ToolMiningRules.parseTier(t), t);
        for (int t = -2; t < 7; t++) assertEquals(FrozenToolMiningRules.tierName(t), ToolMiningRules.tierName(t));
    }

    private static String asked(java.util.function.Supplier<Object> dice) {
        try {
            return plain(dice.get());
        } catch (IllegalArgumentException e) {
            return "refused";
        }
    }

    @Test
    void theDice() {
        Random r = new Random(5);
        String[] pieces = {"1", "2", "12", "123", "1234", "0", "d", "D", "+", "-", " ", ".", "5", "\t", "x", "99999"};
        for (int i = 0; i < 20000; i++) {
            StringBuilder any = new StringBuilder(r.nextInt(3) == 0 ? "" : (1 + r.nextInt(3)) + "d" + (2 + r.nextInt(12)));
            for (int k = r.nextInt(6); k > 0; k--) any.append(pieces[r.nextInt(pieces.length)]);
            String text = any.toString();
            assertEquals(asked(() -> FrozenDamageDice.parse(text)), asked(() -> DamageDice.parse(text)), text);

            int count = r.nextInt(5) - 1, sides = r.nextInt(14) - 1;
            float bonus = r.nextInt(3) == 0 ? r.nextInt(9) - 4 : (r.nextFloat() - 0.4f) * (r.nextInt(8) == 0 ? 1e8f : 10);
            assertEquals(asked(() -> new FrozenDamageDice(count, sides, bonus)), asked(() -> new DamageDice(count, sides, bonus)));
            float average = r.nextInt(20) == 0 ? -1 : r.nextFloat() * 90;
            assertEquals(plain(FrozenDamageDice.near(average)), DamageDice.near(average).toString(), "" + average);
            if (count < 0 || (count > 0 && sides < 1) || (count == 0 && bonus < 0)) continue;
            FrozenDamageDice was = new FrozenDamageDice(count, sides, bonus);
            DamageDice is = new DamageDice(count, sides, bonus);
            long seed = r.nextLong();
            Random a = new Random(seed), b = new Random(seed);
            boolean crit = r.nextBoolean();
            assertEquals(was.roll(crit, a), is.roll(crit, b));
            assertEquals(was.max(crit) + " " + was.average(), is.max(crit) + " " + is.average());
            FrozenDamageRoll hit = FrozenCombatRolls.attack(a, was, r.nextFloat() - 0.3f * 0);
            assertEquals(a.nextInt(), nextAfter(b, is, hit), "as many dice");
        }
    }

    private static int nextAfter(Random b, DamageDice is, FrozenDamageRoll hit) {
        // the same bonus cannot be known here, so the crit is what it was: 0 never adds one, 1 always does
        DamageRoll now = CombatRolls.attack(b, is, hit.crit() ? 1f : -1f);
        assertEquals(plain(hit), now.toString());
        assertEquals(plain(hit.halved()), now.halved().toString());
        return b.nextInt();
    }

    @Test
    void combatRolls() {
        Random r = new Random(6);
        for (int i = 0; i < 20000; i++) {
            long seed = r.nextLong();
            Random a = new Random(seed), b = new Random(seed);
            float average = r.nextFloat() * 40, bonusCrit = r.nextInt(3) == 0 ? 0 : r.nextFloat();
            int bonus = r.nextInt(12) - 3, dc = r.nextInt(30);
            FrozenDamageDice was = new FrozenDamageDice(1 + r.nextInt(3), 4 + r.nextInt(9), bonus);
            DamageDice is = new DamageDice(was.count(), was.sides(), was.bonus());
            assertEquals(plain(FrozenCombatRolls.attack(a, was, bonusCrit)), CombatRolls.attack(b, is, bonusCrit).toString());
            assertEquals(asked(() -> FrozenCombatRolls.spell(a, average, bonus)), asked(() -> CombatRolls.spell(b, average, bonus)));
            assertEquals(asked(() -> FrozenCombatRolls.tick(a, average, bonus)), asked(() -> CombatRolls.tick(b, average, bonus)));
            assertEquals(FrozenCombatRolls.save(a, dc, bonus), CombatRolls.save(b, dc, bonus));
            assertEquals(a.nextLong(), b.nextLong(), "as many dice");
        }
    }

    @Test
    void namesAsAPlayerTypesThem() {
        List<String> names = new ArrayList<>(List.of("", "stone", "STONE", "Stonebreak:stone", "stonebreak:", "wooden_pickaxe", "_wooden_pickaxe_", "wooden__pickaxe", "Wooden Pickaxe", "nothing", "_", "wood planks",
            "oak_slab", "  stone", "raw_beef"));
        for (Item item : ALL) names.addAll(List.of(item.getName(), item.getName().toLowerCase(), item.getName().replace(' ', '_'), item.toString(), item.toString().toLowerCase()));
        for (String name : names) {
            assertEquals(FrozenItemLookup.parseName(name), ItemLookup.parseName(name));
            assertEquals(FrozenItemLookup.find(name), ItemLookup.find(name), name);
        }
        assertNull(ItemLookup.find(null));
        assertNull(ItemLookup.parseName(null));
    }
}
