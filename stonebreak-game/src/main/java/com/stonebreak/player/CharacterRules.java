package com.stonebreak.player;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_class;
import com.stonebreak.abi.CharacterAbi.sbg_feat;
import com.stonebreak.abi.CharacterAbi.sbg_named_count;
import com.stonebreak.abi.CharacterAbi.sbg_rules_data;
import com.stonebreak.abi.CharacterAbi.sbg_talent;
import com.stonebreak.abi.CharacterAbi.sbg_talent_path;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.rpg.classes.ClassRegistry;
import com.stonebreak.rpg.classes.PlayerClassDefinition;
import com.stonebreak.rpg.classes.TalentNode;
import com.stonebreak.rpg.classes.TalentPath;
import com.stonebreak.rpg.feats.FeatDefinition;
import com.stonebreak.rpg.feats.FeatRegistry;
import com.stonebreak.rpg.proficiency.ProficiencyRank;
import com.stonebreak.rpg.proficiency.WeaponProficiency;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Tells libstonebreak what a character is held to ({@code sbg_rules}, {@code stonebreak/character.h}): the classes with their talents, the feats and the
 * weapon groups of the registries in {@code rpg}, which are content and stay on this side.
 */
final class CharacterRules {

    private static final MemorySegment RULES = create();

    private CharacterRules() {
    }

    /** {@code sbg_rules*}, for as long as the game runs. */
    static MemorySegment handle() {
        return RULES;
    }

    private static MemorySegment create() {
        try (Arena arena = Arena.ofConfined()) {
            List<PlayerClassDefinition> classes = ClassRegistry.ALL;
            MemorySegment classRows = sbg_class.allocate(arena, classes.size());
            for (int i = 0; i < classes.size(); i++) {
                PlayerClassDefinition c = classes.get(i);
                long at = i * sbg_class.BYTES;
                sbg_class.set_id(classRows, at, arena.allocateFrom(c.id()));
                sbg_class.set_name(classRows, at, arena.allocateFrom(c.name()));
                sbg_class.set_paths(classRows, at, paths(arena, c.paths()));
                sbg_class.set_path_count(classRows, at, c.paths().size());
                sbg_class.set_abilities(classRows, at, c.abilities().size());
            }
            List<FeatDefinition> feats = FeatRegistry.ALL;
            MemorySegment featRows = sbg_feat.allocate(arena, feats.size());
            for (int i = 0; i < feats.size(); i++) {
                long at = i * sbg_feat.BYTES;
                sbg_feat.set_id(featRows, at, arena.allocateFrom(feats.get(i).id()));
                sbg_feat.set_name(featRows, at, arena.allocateFrom(feats.get(i).name()));
                sbg_feat.set_level(featRows, at, feats.get(i).level());
            }
            WeaponGroup[] groups = WeaponGroup.values();
            MemorySegment weapons = arena.allocate(ValueLayout.ADDRESS, groups.length);
            for (int i = 0; i < groups.length; i++) {
                weapons.setAtIndex(ValueLayout.ADDRESS, i, arena.allocateFrom(WeaponProficiency.skillId(groups[i])));
            }
            MemorySegment data = sbg_rules_data.allocate(arena);
            sbg_rules_data.set_classes(data, classRows);
            sbg_rules_data.set_class_count(data, classes.size());
            sbg_rules_data.set_feats(data, featRows);
            sbg_rules_data.set_feat_count(data, feats.size());
            sbg_rules_data.set_weapons(data, weapons);
            sbg_rules_data.set_weapon_count(data, groups.length);
            for (int tier = 0; tier < CharacterAbi.SBG_TIERS; tier++) {
                sbg_rules_data.set_gates(data, tier, PlayerConstants.CLASS_TREE_TIER_GATES[tier]);
            }
            for (ProficiencyRank rank : ProficiencyRank.values()) {
                sbg_rules_data.set_weapon_levels(data, rank.ordinal(), rank.minCharacterLevel());
            }
            sbg_rules_data.set_extra_class_price(data, PlayerConstants.MULTICLASS_PENALTY);
            sbg_rules_data.set_training_at_start(data, PlayerConstants.WTP_STARTING_GRANT);
            sbg_rules_data.set_training_ranks(data, PlayerConstants.WTP_CLASS_RANKS_PER_POINT);
            sbg_rules_data.set_training_most(data, PlayerConstants.WTP_MAX_PER_CLASS);
            MemorySegment rules = CharacterAbi.sbg_rules_create(data);
            if (rules.address() == 0) throw new IllegalStateException(GameLibrary.error());
            return rules;
        }
    }

    private static MemorySegment paths(Arena arena, List<TalentPath> paths) {
        MemorySegment rows = sbg_talent_path.allocate(arena, paths.size());
        for (int i = 0; i < paths.size(); i++) {
            long at = i * sbg_talent_path.BYTES;
            sbg_talent_path.set_name(rows, at, arena.allocateFrom(paths.get(i).name()));
            sbg_talent_path.set_ability(rows, at, paths.get(i).ability());
            for (TalentNode node : paths.get(i).nodes()) {
                MemorySegment talent = sbg_talent_path.slice_talents(rows, at, node.tier());
                sbg_talent.set_name(talent, arena.allocateFrom(node.name()));
                sbg_talent.set_most(talent, node.maxRank());
            }
        }
        return rows;
    }

    /** {@code sbg_named_count}s in the order of {@code counts}. */
    static MemorySegment counts(Scratch s, Map<String, Integer> counts) {
        MemorySegment rows = s.bytes(Math.max(1, counts.size()) * sbg_named_count.BYTES);
        long at = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            sbg_named_count.set_name(rows, at, s.of(e.getKey()));
            sbg_named_count.set_count(rows, at, e.getValue() == null ? 0 : e.getValue());
            at += sbg_named_count.BYTES;
        }
        return rows;
    }

    /** {@code const char*}s in the order of {@code texts}. */
    static MemorySegment texts(Scratch s, Collection<String> texts) {
        MemorySegment rows = s.bytes(Math.max(1, texts.size()) * ValueLayout.ADDRESS.byteSize());
        int i = 0;
        for (String text : texts) rows.setAtIndex(ValueLayout.ADDRESS, i++, s.of(text));
        return rows;
    }
}
