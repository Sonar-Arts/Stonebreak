package com.stonebreak.world.save.serialization;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.SavesAbi.sbg_saved_count;
import com.stonebreak.abi.SavesAbi.sbg_saved_names;
import com.stonebreak.abi.SavesAbi.sbg_saved_player;
import com.stonebreak.abi.SavesAbi.sbg_saved_spell;
import com.stonebreak.abi.SavesAbi.sbg_saved_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.items.ItemStack;
import com.stonebreak.player.PlayerStats;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneOrigin;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellSlot;
import com.stonebreak.world.save.model.PlayerData;
import org.joml.Vector2f;
import org.joml.Vector3d;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ObjLongConsumer;

import static com.stonebreak.world.save.serialization.SavedMemory.text;
import static com.stonebreak.world.save.serialization.SavedMemory.time;

/**
 * A player's record ({@code player.json}, {@code players/*.json}, the packets that carry one) as {@link PlayerData}. What is in it and how it is read
 * is libstonebreak's ({@code stonebreak/saves.h}); this only moves the values.
 */
public class JsonPlayerSerializer {

    public byte[] serialize(PlayerData player) {
        try (Scratch s = Scratch.open()) {
            MemorySegment record = record(s, player);
            return SavedMemory.result(s, (out, cap) -> SavesAbi.sbg_saved_player_text(record, out, cap));
        }
    }

    /** @throws RuntimeException when the items in it cannot be read: writing the rest again would lose them */
    public PlayerData deserialize(byte[] data) {
        try (Scratch s = Scratch.open()) {
            MemorySegment bytes = SavedMemory.bytes(s, data), now = SavedMemory.now(s);
            PlayerData player = SavedMemory.read(() -> SavesAbi.sbg_saved_player_read(bytes, data.length, now), sbg_saved_player.BYTES,
                JsonPlayerSerializer::of, SavesAbi::sbg_saved_player_drop);
            if (player == null) throw new RuntimeException(GameLibrary.error());
            return player;
        }
    }

    /** The {@code appearance} object of a player file or creation blob as JSON text; null when absent or malformed. */
    public static String appearanceOf(byte[] json) {
        if (json == null) return null;
        try (Scratch s = Scratch.open()) {
            MemorySegment bytes = SavedMemory.bytes(s, json);
            return s.text((out, cap) -> SavesAbi.sbg_saved_look(bytes, json.length, out, cap));
        }
    }

    /** A {@code sbg_saved_player}. */
    public static MemorySegment record(Scratch s, PlayerData p) {
        MemorySegment to = SavedMemory.struct(s, sbg_saved_player.BYTES);
        Vector3d position = p.getPosition(), vehicle = p.getVehiclePosition();
        for (int i = 0; i < 3; i++) sbg_saved_player.set_position(to, i, position.get(i));
        sbg_saved_player.set_rotation(to, 0, p.getRotation().x);
        sbg_saved_player.set_rotation(to, 1, p.getRotation().y);
        sbg_saved_player.set_health(to, p.getHealth());
        sbg_saved_player.set_flight(to, p.isFlightEnabled() ? 1 : 0);
        sbg_saved_player.set_flying(to, p.isFlying() ? 1 : 0);
        sbg_saved_player.set_spectator(to, p.isSpectator() ? 1 : 0);
        sbg_saved_player.set_game_mode(to, p.getGameMode());
        sbg_saved_player.set_hotbar(to, p.getSelectedHotbarSlot());
        if (vehicle != null) {
            sbg_saved_player.set_seated(to, 1);
            for (int i = 0; i < 3; i++) sbg_saved_player.set_vehicle(to, i, vehicle.get(i));
        }
        time(sbg_saved_player.slice_saved(to, 0), p.getLastSaved());
        text(s, sbg_saved_player.slice_world(to, 0), p.getWorldName());
        text(s, sbg_saved_player.slice_secret(to, 0), p.getClientSecret());
        text(s, sbg_saved_player.slice_look(to, 0), p.getAppearance());
        sbg_saved_player.set_slots(to, stacks(s, p.getInventory()));
        sbg_saved_player.set_slot_count(to, p.getInventory().length);
        sbg_saved_player.set_worn(to, stacks(s, p.getEquipment()));
        sbg_saved_player.set_worn_count(to, p.getEquipment().length);

        text(s, sbg_saved_player.slice_character(to, 0), p.getSelectedClassId());
        List<String> order = p.getClassInvestmentOrder();
        sbg_saved_player.set_class_order_count(to, order == null ? GameAbi.SBG_NONE : order.size());
        if (order != null) sbg_saved_player.set_class_order(to, SavedMemory.texts(s, order));
        sbg_saved_player.set_cp(to, p.getRemainingCp());
        sbg_saved_player.set_sp(to, p.getRemainingSkillPoints());
        sbg_saved_player.set_fp(to, p.getRemainingFeatPoints());
        sbg_saved_player.set_ap(to, p.getRemainingAp());
        sbg_saved_player.set_level(to, p.getLevel());
        sbg_saved_player.set_xp(to, p.getXp());
        int[] scores = p.getAbilityScores();
        for (int i = 0; i < scores.length; i++) sbg_saved_player.set_scores(to, i, scores[i]);
        sbg_saved_player.set_ability_cp(to, counts(s, p.getSpentAbilityCp()));
        sbg_saved_player.set_ability_cp_count(to, p.getSpentAbilityCp().size());
        sbg_saved_player.set_skills(to, counts(s, p.getSkillLevels()));
        sbg_saved_player.set_skill_count(to, p.getSkillLevels().size());
        sbg_saved_player.set_feats(to, SavedMemory.texts(s, p.getAcquiredFeatIds()));
        sbg_saved_player.set_feat_count(to, p.getAcquiredFeatIds().size());

        sbg_saved_player.set_entities_killed(to, p.getStatEntitiesKilled());
        sbg_saved_player.set_damage_dealt(to, p.getStatDamageDealt());
        sbg_saved_player.set_distance(to, p.getStatTotalDistance());
        sbg_saved_player.set_walked(to, p.getStatDistanceWalked());
        sbg_saved_player.set_sprinted(to, p.getStatDistanceSprinted());
        sbg_saved_player.set_in_air(to, p.getStatDistanceInAir());
        sbg_saved_player.set_seconds_in_air(to, p.getStatTimeInAir());
        sbg_saved_player.set_seconds_fishing(to, p.getStatTimeFishing());
        sbg_saved_player.set_bass_caught(to, p.getStatBassCaught());
        sbg_saved_player.set_items_crafted(to, p.getStatItemsCrafted());
        sbg_saved_player.set_kills(to, counts(s, p.getStatKillsByEntityType()));
        sbg_saved_player.set_kill_count(to, p.getStatKillsByEntityType().size());

        Map<String, Set<String>> variants = p.getDiscoveredVariantsByEntityType();
        MemorySegment seen = SavedMemory.struct(s, sbg_saved_names.BYTES * variants.size());
        long at = 0;
        for (Map.Entry<String, Set<String>> e : variants.entrySet()) {
            MemorySegment names = seen.asSlice(at, sbg_saved_names.BYTES);
            text(s, sbg_saved_names.slice_of(names, 0), e.getKey());
            sbg_saved_names.set_names(names, SavedMemory.texts(s, e.getValue()));
            sbg_saved_names.set_count(names, e.getValue().size());
            at += sbg_saved_names.BYTES;
        }
        sbg_saved_player.set_variants(to, seen);
        sbg_saved_player.set_variant_count(to, variants.size());
        sbg_saved_player.set_weaknesses(to, SavedMemory.texts(s, p.getDiscoveredWeaknessEntityTypes()));
        sbg_saved_player.set_weakness_count(to, p.getDiscoveredWeaknessEntityTypes().size());
        runes(s, to, p.getRunes());
        text(s, sbg_saved_player.slice_blobs(to, 0), p.getScriptData());
        return to;
    }

    private static void runes(Scratch s, MemorySegment to, RunePouchSnapshot runes) {
        runes.fresh().asMap().forEach((type, n) -> sbg_saved_player.set_fresh(to, type.ordinal(), n));
        runes.stable().asMap().forEach((type, n) -> sbg_saved_player.set_stable(to, type.ordinal(), n));
        List<SpellSlot> slots = runes.slots();
        MemorySegment spells = SavedMemory.struct(s, sbg_saved_spell.BYTES * slots.size());
        for (int i = 0; i < slots.size(); i++) {
            SpellPattern pattern = slots.get(i).pattern();
            if (pattern == null) continue;
            MemorySegment spell = spells.asSlice(sbg_saved_spell.BYTES * i, sbg_saved_spell.BYTES);
            sbg_saved_spell.set_size(spell, pattern.size());
            for (int k = 0; k < pattern.size(); k++) {
                RuneOrigin origin = slots.get(i).fills().get(k);
                sbg_saved_spell.set_runes(spell, k, pattern.get(k).ordinal());
                sbg_saved_spell.set_origins(spell, k, origin == null ? GameAbi.SBG_NONE : origin.ordinal());
            }
        }
        sbg_saved_player.set_spells(to, spells);
        sbg_saved_player.set_spell_count(to, slots.size());
        sbg_saved_player.set_cantrip(to, runes.cantrip().ordinal());
        sbg_saved_player.set_last_rest(to, runes.lastRestDay());
    }

    private static MemorySegment stacks(Scratch s, ItemStack[] stacks) {
        MemorySegment to = SavedMemory.struct(s, sbg_saved_stack.BYTES * stacks.length);
        for (int i = 0; i < stacks.length; i++) {
            if (stacks[i] == null) continue;
            long at = sbg_saved_stack.BYTES * i;
            sbg_saved_stack.set_item(to, at, stacks[i].getBlockTypeId());
            sbg_saved_stack.set_count(to, at, stacks[i].getCount());
            text(s, sbg_saved_stack.slice_state(to, at), stacks[i].getState());
        }
        return to;
    }

    private static MemorySegment counts(Scratch s, Map<String, ? extends Number> counts) {
        MemorySegment to = SavedMemory.struct(s, sbg_saved_count.BYTES * counts.size());
        long at = 0;
        for (Map.Entry<String, ? extends Number> e : counts.entrySet()) {
            text(s, sbg_saved_count.slice_name(to, at), e.getKey());
            sbg_saved_count.set_count(to, at, e.getValue().longValue());
            at += sbg_saved_count.BYTES;
        }
        return to;
    }

    /** Of a {@code sbg_saved_player}. */
    public static PlayerData of(MemorySegment p) {
        PlayerStats stats = new PlayerStats();
        stats.restore(sbg_saved_player.get_entities_killed(p), sbg_saved_player.get_damage_dealt(p), sbg_saved_player.get_distance(p),
            sbg_saved_player.get_walked(p), sbg_saved_player.get_sprinted(p), sbg_saved_player.get_in_air(p), sbg_saved_player.get_seconds_in_air(p));
        stats.restoreActivity(sbg_saved_player.get_seconds_fishing(p), sbg_saved_player.get_bass_caught(p), sbg_saved_player.get_items_crafted(p));
        PlayerData.Builder b = PlayerData.builder()
            .position(sbg_saved_player.get_position(p, 0), sbg_saved_player.get_position(p, 1), sbg_saved_player.get_position(p, 2))
            .rotation(new Vector2f(sbg_saved_player.get_rotation(p, 0), sbg_saved_player.get_rotation(p, 1)))
            .health(sbg_saved_player.get_health(p))
            .flightEnabled(sbg_saved_player.get_flight(p) != 0)
            .flying(sbg_saved_player.get_flying(p) != 0)
            .spectator(sbg_saved_player.get_spectator(p) != 0)
            .gameMode(sbg_saved_player.get_game_mode(p))
            .selectedHotbarSlot(sbg_saved_player.get_hotbar(p))
            .lastSaved(time(sbg_saved_player.slice_saved(p, 0)))
            .worldName(text(sbg_saved_player.slice_world(p, 0)))
            .clientSecret(text(sbg_saved_player.slice_secret(p, 0)))
            .appearance(text(sbg_saved_player.slice_look(p, 0)))
            .inventory(stacks(sbg_saved_player.get_slots(p), sbg_saved_player.get_slot_count(p)))
            .equipment(stacks(sbg_saved_player.get_worn(p), sbg_saved_player.get_worn_count(p)))
            .selectedClassId(text(sbg_saved_player.slice_character(p, 0)))
            .remainingCp(sbg_saved_player.get_cp(p))
            .remainingSp(sbg_saved_player.get_sp(p))
            .remainingFp(sbg_saved_player.get_fp(p))
            .remainingAp(sbg_saved_player.get_ap(p))
            .level(sbg_saved_player.get_level(p))
            .xp(sbg_saved_player.get_xp(p))
            .stats(stats)
            .runes(runes(p))
            .scriptData(text(sbg_saved_player.slice_blobs(p, 0)));
        if (sbg_saved_player.get_seated(p) != 0) {
            b.vehiclePosition(new Vector3d(sbg_saved_player.get_vehicle(p, 0), sbg_saved_player.get_vehicle(p, 1), sbg_saved_player.get_vehicle(p, 2)));
        }
        int classes = sbg_saved_player.get_class_order_count(p);
        if (classes >= 0) {
            List<String> order = new ArrayList<>(classes);
            SavedMemory.eachText(sbg_saved_player.get_class_order(p), classes, order::add);
            b.classInvestmentOrder(order);
        }
        int[] scores = new int[6];
        for (int i = 0; i < scores.length; i++) scores[i] = sbg_saved_player.get_scores(p, i);
        b.abilityScores(scores);

        Map<String, Integer> abilities = new HashMap<>(), skills = new HashMap<>();
        eachCount(sbg_saved_player.get_ability_cp(p), sbg_saved_player.get_ability_cp_count(p), (name, n) -> abilities.put(name, (int) n));
        eachCount(sbg_saved_player.get_skills(p), sbg_saved_player.get_skill_count(p), (name, n) -> skills.put(name, (int) n));
        Map<String, Long> kills = new HashMap<>();
        eachCount(sbg_saved_player.get_kills(p), sbg_saved_player.get_kill_count(p), kills::put);
        b.spentAbilityCp(abilities).skillLevels(skills).statKillsByEntityType(kills);

        b.acquiredFeatIds(names(sbg_saved_player.get_feats(p), sbg_saved_player.get_feat_count(p)));
        int types = sbg_saved_player.get_variant_count(p);
        MemorySegment row = SavedMemory.row(sbg_saved_player.get_variants(p), types, sbg_saved_names.BYTES);
        Map<String, Set<String>> variants = new HashMap<>();
        for (int i = 0; i < types; i++) {
            MemorySegment seen = row.asSlice(sbg_saved_names.BYTES * i, sbg_saved_names.BYTES);
            variants.put(text(sbg_saved_names.slice_of(seen, 0)), names(sbg_saved_names.get_names(seen), sbg_saved_names.get_count(seen)));
        }
        return b.discoveredVariantsByEntityType(variants)
            .discoveredWeaknessEntityTypes(names(sbg_saved_player.get_weaknesses(p), sbg_saved_player.get_weakness_count(p)))
            .build();
    }

    private static Set<String> names(MemorySegment row, int count) {
        Set<String> names = new HashSet<>();
        SavedMemory.eachText(row, count, names::add);
        return names;
    }

    private static void eachCount(MemorySegment pointer, int count, ObjLongConsumer<String> take) {
        MemorySegment row = SavedMemory.row(pointer, count, sbg_saved_count.BYTES);
        for (int i = 0; i < count; i++) {
            long at = sbg_saved_count.BYTES * i;
            take.accept(text(sbg_saved_count.slice_name(row, at)), sbg_saved_count.get_count(row, at));
        }
    }

    private static ItemStack[] stacks(MemorySegment pointer, int count) {
        MemorySegment row = SavedMemory.row(pointer, count, sbg_saved_stack.BYTES);
        ItemStack[] stacks = new ItemStack[count];
        for (int i = 0; i < count; i++) {
            long at = sbg_saved_stack.BYTES * i;
            stacks[i] = new ItemStack(sbg_saved_stack.get_item(row, at), sbg_saved_stack.get_count(row, at));
            String state = text(sbg_saved_stack.slice_state(row, at));
            if (state != null) stacks[i].setState(state);
        }
        return stacks;
    }

    private static RunePouchSnapshot runes(MemorySegment p) {
        RuneType[] types = RuneType.values();
        Map<RuneType, Integer> fresh = new EnumMap<>(RuneType.class), stable = new EnumMap<>(RuneType.class);
        for (RuneType type : types) {
            fresh.put(type, sbg_saved_player.get_fresh(p, type.ordinal()));
            stable.put(type, sbg_saved_player.get_stable(p, type.ordinal()));
        }
        int count = sbg_saved_player.get_spell_count(p);
        MemorySegment row = SavedMemory.row(sbg_saved_player.get_spells(p), count, sbg_saved_spell.BYTES);
        List<SpellSlot> slots = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            MemorySegment spell = row.asSlice(sbg_saved_spell.BYTES * i, sbg_saved_spell.BYTES);
            int size = sbg_saved_spell.get_size(spell);
            List<RuneType> runes = new ArrayList<>(size);
            List<RuneOrigin> origins = new ArrayList<>(size);
            for (int k = 0; k < size; k++) {
                int origin = sbg_saved_spell.get_origins(spell, k);
                runes.add(types[sbg_saved_spell.get_runes(spell, k)]);
                origins.add(origin < 0 ? null : RuneOrigin.values()[origin]);
            }
            slots.add(size == 0 ? SpellSlot.EMPTY : new SpellSlot(new SpellPattern(runes), origins));
        }
        return new RunePouchSnapshot(RuneCounts.of(fresh), RuneCounts.of(stable), slots, sbg_saved_player.get_last_rest(p),
            types[sbg_saved_player.get_cantrip(p)]);
    }
}
