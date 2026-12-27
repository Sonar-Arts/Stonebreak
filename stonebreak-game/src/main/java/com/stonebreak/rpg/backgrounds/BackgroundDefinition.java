package com.stonebreak.rpg.backgrounds;

import java.util.Map;

/**
 * Where a character comes from.
 *
 * @param abilityScoreBonuses STR DEX CON INT WIS CHA, added on top of point-buy
 * @param extraItemNames      items added to the starting inventory
 * @param startingSkills      skill levels the character starts with, free of skill points
 */
public record BackgroundDefinition(
        String id,
        String name,
        String description,
        int[] abilityScoreBonuses,
        String[] extraItemNames,
        Map<String, Integer> startingSkills
) {
    public BackgroundDefinition(String id, String name, String description, int[] abilityScoreBonuses,
                                String[] extraItemNames) {
        this(id, name, description, abilityScoreBonuses, extraItemNames, Map.of());
    }
}
