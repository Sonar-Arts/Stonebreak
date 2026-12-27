package com.stonebreak.crafting;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.rpg.skills.SkillRegistry;
import com.stonebreak.world.NearbyBlocks;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

import java.util.Set;
import java.util.function.Function;

/**
 * Who is crafting, as far as {@link CraftingRules} cares.
 *
 * @param intelligence  the Intelligence modifier
 * @param tinkering     Tinkering level; 0 = untrained
 * @param toolsWorn     tinkering tools sit in a trinket slot
 * @param nearWorkbench inside a workbench's aura
 */
public record Crafter(int intelligence, int tinkering, boolean toolsWorn, boolean nearWorkbench) {

    /** Reads a player: the client passes its mirror, the server its own records. */
    public static Crafter of(CharacterStats stats, Function<EquipmentSlot, ItemStack> worn, World world,
                             Vector3dc position) {
        boolean tools = false;
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack s = worn.apply(slot);
            tools |= !s.isEmpty() && s.getItem() == ItemType.TINKERING_TOOLS;
        }
        return new Crafter(stats.getModifier(stats.getIntelligence()),
                stats.getSkillLevel(SkillRegistry.TINKERING), tools,
                NearbyBlocks.within(world, position, CraftingRules.WORKBENCH_RADIUS, Set.of(BlockType.WORKBENCH)));
    }

    /** Tools only help someone trained to use them. */
    public boolean usesTools() {
        return toolsWorn && tinkering > 0;
    }

    int toolBonus() {
        return usesTools() ? CraftingRules.TOOL_BONUS + tinkering : 0;
    }
}
