package com.stonebreak.network.server.recording;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonebreak.items.StartingItems;
import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.rpg.backgrounds.BackgroundDefinition;
import com.stonebreak.rpg.backgrounds.BackgroundRegistry;
import com.stonebreak.rpg.classes.ClassRegistry;
import com.stonebreak.rpg.classes.PlayerClassDefinition;
import com.stonebreak.rpg.classes.TalentNode;
import com.stonebreak.rpg.classes.TalentPath;
import com.stonebreak.rpg.feats.FeatDefinition;
import com.stonebreak.rpg.feats.FeatRegistry;
import com.stonebreak.rpg.proficiency.ProficiencyRank;
import com.stonebreak.rpg.proficiency.WeaponProficiency;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.TreeMap;

/**
 * What a server holds characters to, out of the registries in {@code rpg}, as one file for a server that has no Java: {@code sbg_rules_data} of
 * {@code stonebreak/character.h} and the backgrounds of {@code stonebreak/rules.h}. {@code RuleTables [file]} writes it; the C++ side reads it with
 * {@code native/tests/game/rule_tables.hpp}.
 */
public final class RuleTables {

    /** From the game's module. */
    static final Path FILE = Path.of("src/test/resources/network/rules.json");

    private RuleTables() {
    }

    public static void main(String[] args) throws IOException {
        Path file = args.length > 0 ? Path.of(args[0]) : FILE;
        Files.writeString(file, new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(tables()).replace("\r\n", "\n") + "\n");
        System.out.println("wrote " + file.toAbsolutePath());
        System.exit(0);
    }

    static JsonNode tables() {
        ObjectNode all = new ObjectMapper().createObjectNode();
        ArrayNode classes = all.putArray("classes");
        for (PlayerClassDefinition c : ClassRegistry.ALL) {
            ObjectNode to = classes.addObject().put("id", c.id()).put("name", c.name()).put("abilities", c.abilities().size());
            ArrayNode paths = to.putArray("paths");
            for (TalentPath p : c.paths()) {
                ArrayNode talents = paths.addObject().put("name", p.name()).put("ability", p.ability()).putArray("talents");
                p.nodes().stream().sorted(Comparator.comparingInt(TalentNode::tier)).forEach(n -> talents.addObject().put("name", n.name()).put("most", n.maxRank()));
            }
        }
        ArrayNode feats = all.putArray("feats");
        for (FeatDefinition f : FeatRegistry.ALL) feats.addObject().put("id", f.id()).put("name", f.name()).put("level", f.level());
        ArrayNode weapons = all.putArray("weapons");
        for (WeaponGroup g : WeaponGroup.values()) weapons.add(WeaponProficiency.skillId(g));
        ArrayNode gates = all.putArray("gates");
        for (int ranks : PlayerConstants.CLASS_TREE_TIER_GATES) gates.add(ranks);
        ArrayNode levels = all.putArray("weaponLevels");
        for (ProficiencyRank rank : ProficiencyRank.values()) levels.add(rank.minCharacterLevel());
        all.put("extraClassPrice", PlayerConstants.MULTICLASS_PENALTY);
        all.put("trainingAtStart", PlayerConstants.WTP_STARTING_GRANT);
        all.put("trainingRanks", PlayerConstants.WTP_CLASS_RANKS_PER_POINT);
        all.put("trainingMost", PlayerConstants.WTP_MAX_PER_CLASS);
        ArrayNode backgrounds = all.putArray("backgrounds");
        for (BackgroundDefinition b : BackgroundRegistry.ALL) {
            ObjectNode to = backgrounds.addObject().put("id", b.id());
            ArrayNode scores = to.putArray("scores");
            for (int bonus : b.abilityScoreBonuses()) scores.add(bonus);
            ObjectNode skills = to.putObject("skills");
            new TreeMap<>(b.startingSkills()).forEach(skills::put);
            ArrayNode items = to.putArray("items");
            for (StartingItems.Entry e : StartingItems.backgroundEntries(b.id())) items.addObject().put("item", e.itemId()).put("count", e.count());
        }
        return all;
    }
}
