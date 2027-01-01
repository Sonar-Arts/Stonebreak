package com.stonebreak.player;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_character_state;
import com.stonebreak.abi.CharacterAbi.sbg_character_view;
import com.stonebreak.abi.CharacterAbi.sbg_named_count;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.rpg.backgrounds.BackgroundDefinition;
import com.stonebreak.rpg.proficiency.ProficiencyRank;

import com.openmason.engine.cenda.NativeApi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A character's classes, talents, skills, feats, ability scores, level and points: libstonebreak's {@code sbg_character}
 * ({@code stonebreak/character.h}). What its talents and feats do is elsewhere; health, stamina and mana are the {@link Player}'s.
 *
 * <p>For one thread at a time. The maps and lists it gives are snapshots, in the order the game has always had them.
 */
public class CharacterStats {

  private final Player player;
  private final MemorySegment character;
  /** {@code sbg_character_view}: its numbers as they are now. */
  private final MemorySegment view;
  /** {@code view.derived} when the player last took over what follows from the scores. */
  private int derived;
  private Lists lists;

  /** What the view's pointers showed at {@code changes}. */
  private record Lists(int changes, List<String> classes, Map<String, Integer> ranks, Map<String, Integer> skills,
                       Set<String> feats, List<String> featNames) {}

  /** @param player whose health, stamina and mana follow the scores, or null */
  public CharacterStats(Player player) {
    this.player = player;
    MemorySegment made = CharacterAbi.sbg_character_create(CharacterRules.handle());
    if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
    Arena mine = Arena.ofAuto();
    character = made.reinterpret(mine, CharacterAbi::sbg_character_destroy);
    // The view keeps the character: its memory is the character's own.
    view = CharacterAbi.sbg_character_get(character).reinterpret(sbg_character_view.BYTES, mine, null);
    derived = sbg_character_view.get_derived(view);
  }

  // ─────────────────────────────────────────────── Calls

  @FunctionalInterface
  private interface Call {
    int run(Scratch s);
  }

  /** What a call returns. The player takes over its new limits when they may have changed. */
  private int change(Call call) {
    int result;
    try (Scratch s = Scratch.open()) {
      result = GameLibrary.check(call.run(s));
    }
    int now = sbg_character_view.get_derived(view);
    if (now != derived) {
      derived = now;
      if (player != null) player.updateDerivedStats();
    }
    return result;
  }

  private int ask(Call call) {
    try (Scratch s = Scratch.open()) {
      return GameLibrary.check(call.run(s));
    }
  }

  /** A number that may be anything, so no {@code SBG_ERROR}. */
  private int count(Call call) {
    try (Scratch s = Scratch.open()) {
      return call.run(s);
    }
  }

  /** The number a call wrote. */
  private static int written(Scratch s, java.util.function.ToIntFunction<MemorySegment> call) {
    MemorySegment out = s.bytes(4);
    GameLibrary.check(call.applyAsInt(out));
    return out.get(ValueLayout.JAVA_INT, 0);
  }

  private Lists lists() {
    int changes = sbg_character_view.get_changes(view);
    Lists l = lists;
    if (l == null || l.changes() != changes) {
      int feats = sbg_character_state.get_feat_count(view);
      lists = l = new Lists(changes,
          List.copyOf(texts(sbg_character_state.get_classes(view), sbg_character_state.get_class_count(view))),
          counts(sbg_character_state.get_ranks(view), sbg_character_state.get_rank_count(view)),
          counts(sbg_character_state.get_skills(view), sbg_character_state.get_skill_count(view)),
          Collections.unmodifiableSet(new LinkedHashSet<>(texts(sbg_character_state.get_feats(view), feats))),
          texts(sbg_character_view.get_feat_names(view), feats));
    }
    return l;
  }

  private static List<String> texts(MemorySegment rows, int count) {
    List<String> out = new ArrayList<>(count);
    MemorySegment row = rows.reinterpret(count * ValueLayout.ADDRESS.byteSize());
    for (int i = 0; i < count; i++) out.add(NativeApi.text(row.getAtIndex(ValueLayout.ADDRESS, i)));
    return out;
  }

  private static Map<String, Integer> counts(MemorySegment rows, int count) {
    Map<String, Integer> out = new LinkedHashMap<>();
    MemorySegment row = rows.reinterpret(count * sbg_named_count.BYTES);
    for (int i = 0; i < count; i++) {
      long at = i * sbg_named_count.BYTES;
      out.put(NativeApi.text(sbg_named_count.get_name(row, at)), sbg_named_count.get_count(row, at));
    }
    return Collections.unmodifiableMap(out);
  }

  private static MemorySegment state(Scratch s, String classId, List<String> classOrder, Map<String, Integer> ranks,
                                     Map<String, Integer> skills, Set<String> feats, int[] scores,
                                     int ap, int cp, int sp, int fp, int level, int xp) {
    MemorySegment to = s.bytes(sbg_character_state.BYTES);
    sbg_character_state.set_character(to, s.of(classId));
    sbg_character_state.set_classes(to, classOrder == null ? MemorySegment.NULL : CharacterRules.texts(s, classOrder));
    sbg_character_state.set_class_count(to, classOrder == null ? 0 : classOrder.size());
    sbg_character_state.set_ranks(to, CharacterRules.counts(s, ranks));
    sbg_character_state.set_rank_count(to, ranks.size());
    sbg_character_state.set_skills(to, CharacterRules.counts(s, skills));
    sbg_character_state.set_skill_count(to, skills.size());
    sbg_character_state.set_feats(to, CharacterRules.texts(s, feats));
    sbg_character_state.set_feat_count(to, feats.size());
    sbg_character_state.set_scores(to, scores == null || scores.length != 6 ? MemorySegment.NULL : s.ints(scores));
    sbg_character_state.set_score_points(to, ap);
    sbg_character_state.set_talent_points(to, cp);
    sbg_character_state.set_skill_points(to, sp);
    sbg_character_state.set_feat_points(to, fp);
    sbg_character_state.set_level(to, level);
    sbg_character_state.set_xp(to, xp);
    return to;
  }

  // ─────────────────────────────────────────────── Background

  public String getSelectedBackground() { return NativeApi.text(sbg_character_view.get_background(view)); }

  public void setSelectedBackground(String id) {
    change(s -> CharacterAbi.sbg_character_set_background(character, s.of(id)));
  }

  /** Applies a background's ability bonuses and starting skills. Called once at first spawn. */
  public void applyBackground(BackgroundDefinition background) {
    int[] bonuses = background.abilityScoreBonuses();
    Map<String, Integer> skills = background.startingSkills();
    change(s -> CharacterAbi.sbg_character_background(character,
        bonuses == null || bonuses.length != 6 ? MemorySegment.NULL : s.ints(bonuses),
        CharacterRules.counts(s, skills), skills.size()));
  }

  /**
   * The one background-bonus rule, shared by the client's first spawn and the server's
   * fresh-character record (issue #334) so both sides land on the same scores: each bonus is
   * added and the result floored at 1. A null/short bonus array leaves the scores unchanged.
   */
  public static int[] withBackgroundBonuses(int[] scores, int[] bonuses) {
    int[] own = Arrays.copyOf(scores, 6);
    if (bonuses == null || bonuses.length != 6) return own;
    try (Scratch s = Scratch.open()) {
      MemorySegment out = s.bytes(6 * 4);
      CharacterAbi.sbg_background_scores(s.ints(own), s.ints(bonuses), out);
      return out.toArray(ValueLayout.JAVA_INT);
    }
  }

  /**
   * Skill levels with a background's starting skills added, for no skill points. Shared by both
   * sides like {@link #withBackgroundBonuses}. A null background changes nothing.
   */
  public static Map<String, Integer> withBackgroundSkills(Map<String, Integer> skills, BackgroundDefinition background) {
    Map<String, Integer> out = new HashMap<>(skills);
    if (background == null) return out;
    Map<String, Integer> more = background.startingSkills();
    try (Scratch s = Scratch.open()) {
      MemorySegment rows = s.bytes((skills.size() + more.size() + 1) * sbg_named_count.BYTES);
      int count = GameLibrary.check(CharacterAbi.sbg_background_skills(CharacterRules.counts(s, skills), skills.size(),
          CharacterRules.counts(s, more), more.size(), rows));
      // Put in as it was added: the map's order goes on the wire.
      Map<String, Integer> both = counts(rows, count);
      more.keySet().forEach(id -> out.merge(id, both.get(id), (had, now) -> now));
    }
    return out;
  }

  // ─────────────────────────────────────────────── Level / XP

  public int getLevel() { return sbg_character_state.get_level(view); }
  public int getXp()    { return sbg_character_state.get_xp(view); }

  /** XP required to advance from current level to level+1. */
  public int getXpForNextLevel() { return sbg_character_view.get_xp_to_next(view); }

  /** Adds XP and handles level-up chain. */
  public void addXp(int amount) {
    change(s -> CharacterAbi.sbg_character_xp(character, amount));
  }

  /**
   * Sets the level directly (cheat command), resetting progress into it. The point pools move by
   * the difference in granted points; lowering never takes back points already spent, so a pool
   * that would go negative stops at 0.
   */
  public void setLevel(int newLevel) {
    change(s -> CharacterAbi.sbg_character_level(character, newLevel));
  }

  /** Total CP granted across levels 1..level. */
  public static int grantedCp(int level) { return granted(level, 0); }
  /** Total SP granted across levels 1..level. */
  public static int grantedSp(int level) { return granted(level, 1); }
  /** Total FP granted across levels 1..level. */
  public static int grantedFp(int level) { return granted(level, 2); }

  private static int granted(int level, int which) {
    try (Scratch s = Scratch.open()) {
      MemorySegment out = s.bytes(3 * 4);
      CharacterAbi.sbg_points_granted(level, out);
      return out.getAtIndex(ValueLayout.JAVA_INT, which);
    }
  }

  /**
   * Applies server-authoritative progression (issue #334): the server owns level/xp and
   * the four point pools — they advance only through server-granted play — while the
   * spend ledger (abilities, skills, feats, scores) was validated server-side and is
   * carried by the client's own state.
   */
  public void applyServerProgression(int level, int xp, int cp, int sp, int fp, int ap) {
    change(s -> CharacterAbi.sbg_character_progress(character, level, xp, cp, sp, fp, ap));
  }

  // ─────────────────────────────────────────────── Undo history

  /**
   * Bumped by every change to the spend ledger (class, ability CP, skills, feats, scores)
   * and by every bulk restore. The client stamps each PlayerPrefsC2S with it so a
   * server progression echo can tell whether the pools it carries were computed from the
   * ledger the client still holds (issue #334).
   */
  public int getLedgerVersion() { return sbg_character_view.get_ledger(view); }

  /**
   * Reverses the most recent point allocation (CP/SP/FP/AP). Returns false when
   * there is nothing to undo. Used by character creation so a player can back
   * out an allocation before the world is created.
   */
  public boolean undoLastAllocation() {
    return change(s -> CharacterAbi.sbg_character_undo(character)) == 1;
  }

  /** True when at least one allocation can be undone. */
  public boolean canUndo() { return sbg_character_view.get_undos(view) > 0; }

  /** Drops all recorded allocations (fresh creation session / world creation). */
  public void clearUndoHistory() {
    change(s -> CharacterAbi.sbg_character_undo_forget(character));
  }

  // ─────────────────────────────────────────────── Ability scores

  private int score(int index) {
    return sbg_character_state.get_scores(view).reinterpret(6 * 4).getAtIndex(ValueLayout.JAVA_INT, index);
  }

  public int getStrength()     { return score(CharacterAbi.SBG_STRENGTH); }
  public int getDexterity()    { return score(CharacterAbi.SBG_DEXTERITY); }
  public int getConstitution() { return score(CharacterAbi.SBG_CONSTITUTION); }
  public int getIntelligence() { return score(CharacterAbi.SBG_INTELLIGENCE); }
  public int getWisdom()       { return score(CharacterAbi.SBG_WISDOM); }

  /** STR, DEX, CON, INT, WIS, CHA. */
  public int[] getAbilityScores() {
    return sbg_character_state.get_scores(view).reinterpret(6 * 4).toArray(ValueLayout.JAVA_INT);
  }

  public int getRemainingAp() { return sbg_character_state.get_score_points(view); }

  /** Spends 1 AP to raise the ability at the given index (0–5). No-op if AP is 0. */
  public void incrementAbilityScore(int index) {
    change(s -> CharacterAbi.sbg_character_score_raise(character, index));
  }

  /** Refunds 1 AP by lowering the ability at the given index. No-op if score is already 1. */
  public void decrementAbilityScore(int index) {
    change(s -> CharacterAbi.sbg_character_score_lower(character, index));
  }

  /** Standard modifier: floor((score - 10) / 2). */
  public int getModifier(int score) { return CharacterAbi.sbg_score_modifier(score); }

  // ─────────────────────────────────────────────── Vitals and their caps

  /** Live health from player. */
  public float getHealth()     { return player != null ? player.getHealth()     : 0f; }
  public float getMaxHealth()  { return player != null ? player.getMaxHealth()  : 20f; }
  public float getMana()       { return player != null ? player.getMana()       : 0f; }
  public float getMaxMana()    { return player != null ? player.getMaxMana()    : 0f; }
  public float getStamina()    { return player != null ? player.getStamina()    : 0f; }
  public float getMaxStamina() { return player != null ? player.getMaxStamina() : 0f; }

  /** From CON; 10 gives 20 HP. */
  public float computeMaxHealth()  { return sbg_character_view.get_max_health(view); }
  /** From DEX; 10 gives 100. */
  public float computeMaxStamina() { return sbg_character_view.get_max_stamina(view); }
  /** From WIS; 10 gives 50. */
  public float computeMaxMana()    { return sbg_character_view.get_max_mana(view); }
  /** From WIS; 10 gives 2 a second. */
  public float computeManaRegen()  { return sbg_character_view.get_mana_regen(view); }

  // ─────────────────────────────────────────────── Class talent trees

  /** The name of the primary class, or "Adventurer". */
  public String getCharacterClass() { return NativeApi.text(sbg_character_view.get_title(view)); }

  /** Selects the given class. Does not cost any points. */
  public void selectClass(String classId) {
    change(s -> CharacterAbi.sbg_character_pick(character, s.of(classId)));
  }

  public String getSelectedClassId() { return NativeApi.text(sbg_character_state.get_character(view)); }

  /**
   * Adds one rank to the talent-tree node {@code key}, unless {@link #lockReason} has something against it. A class gains
   * its multiclass slot on its first rank.
   *
   * @return true if the rank was added
   */
  public boolean addRank(String key) {
    return change(s -> CharacterAbi.sbg_character_rank_add(character, s.of(key))) == 1;
  }

  /** Former name of {@link #addRank}: buys one rank of a tree node (core abilities take none). */
  public void spendCpOnAbility(String key) {
    addRank(key);
  }

  /**
   * True when core ability {@code abilityKey} ({@code "<classId>:<index>"}) is unlocked: some path that grants it
   * holds a rank. Abilities are never bought; the paths a player invests in decide which they have.
   */
  public boolean hasAbility(String abilityKey) {
    return ask(s -> CharacterAbi.sbg_character_has_ability(character, s.of(abilityKey))) == 1;
  }

  public boolean canAddRank(String key) {
    return lockReason(key) == null;
  }

  /**
   * Why {@code key} can't take another rank right now, or null when it can. For the tree UI,
   * e.g. "Needs 15 ranks in Tiers I–II", "Needs Open Veins", "Not enough CP (costs 2)".
   */
  public String lockReason(String key) {
    try (Scratch s = Scratch.open()) {
      MemorySegment of = s.of(key);
      return s.text((out, cap) -> CharacterAbi.sbg_character_rank_lock(character, of, out, cap));
    }
  }

  /**
   * True if one rank of {@code key} could be removed without breaking the tree: every remaining
   * rank still meets its tier gate and parent rule, and earned WTP still covers spent WTP.
   * For a future respec; LIFO undo never needs it.
   */
  public boolean canRemoveRank(String key) {
    return ask(s -> CharacterAbi.sbg_character_rank_removable(character, s.of(key))) == 1;
  }

  /**
   * Removes one rank of {@code key} when {@link #canRemoveRank} allows it, refunding CP at the
   * re-derived slot prices: a class that empties leaves the investment order and every class
   * after it moves to a cheaper slot. Records no undo. The primitive for a future respec.
   *
   * @return true if a rank was removed
   */
  public boolean removeRank(String key) {
    return change(s -> CharacterAbi.sbg_character_rank_remove(character, s.of(key))) == 1;
  }

  /** Rank of the given talent-tree node (0 if never ranked). */
  public int getRank(String key) {
    return count(s -> CharacterAbi.sbg_character_rank(character, s.of(key)));
  }

  /** Total ranks across the class's paths. */
  public int getClassRanks(String classId) {
    return count(s -> CharacterAbi.sbg_character_class_ranks(character, s.of(classId)));
  }

  /** True when the class has at least one rank (multiclass-aware replacement for primary-class checks). */
  public boolean hasClass(String classId) {
    return getClassRanks(classId) > 0;
  }

  /** Class ids in investment order; index 0 is the primary class. */
  public List<String> getClassInvestmentOrder() {
    return lists().classes();
  }

  /**
   * CP per rank in the class: it costs more with every class taken before it beyond the first, at its place in the
   * investment order — or, if not invested yet, the place it would take next.
   */
  public int getCpCostPerRank(String classId) {
    return ask(s -> CharacterAbi.sbg_character_class_price(character, s.of(classId)));
  }

  /** CP per rank for a class at investment slot {@code slot} (0 = primary). */
  public static int cpCostForSlot(int slot) {
    return GameLibrary.check(CharacterAbi.sbg_rank_price(CharacterRules.handle(), slot));
  }

  /** CP the current ranks cost at today's slot prices. */
  public int derivedSpentCp() { return sbg_character_view.get_talent_points_spent(view); }

  /**
   * CP a rank ledger costs at the slot prices of {@code order} — the one pricing rule, shared
   * with the server's prefs validation. Ranks in classes missing from {@code order} cost nothing
   * here; callers that accept outside ledgers check the order covers every ranked class.
   */
  public static int cpCostOf(Map<String, Integer> ranks, List<String> order) {
    try (Scratch s = Scratch.open()) {
      return written(s, out -> CharacterAbi.sbg_ranks_price(CharacterRules.handle(), CharacterRules.counts(s, ranks),
          ranks.size(), CharacterRules.texts(s, order), order.size(), out));
    }
  }

  /** Total ranks a ledger holds in the class's paths. */
  public static int classRanksIn(Map<String, Integer> ranks, String classId) {
    try (Scratch s = Scratch.open()) {
      return written(s, out -> CharacterAbi.sbg_ranks_in(CharacterRules.counts(s, ranks), ranks.size(), s.of(classId), out));
    }
  }

  public int getRemainingCp() { return sbg_character_state.get_talent_points(view); }

  // ─────────────────────────────────────────────── Weapon training (WTP)

  /** WTP earned: one to begin with and one for every few ranks in a class, counted per class, not pooled. */
  public int earnedWtp() { return sbg_character_view.get_training_earned(view); }

  /** {@link #earnedWtp()} for any rank ledger and investment order. */
  public static int earnedWtp(Map<String, Integer> ranks, List<String> order) {
    try (Scratch s = Scratch.open()) {
      return written(s, out -> CharacterAbi.sbg_ranks_training(CharacterRules.handle(), CharacterRules.counts(s, ranks),
          ranks.size(), CharacterRules.texts(s, order), order.size(), out));
    }
  }

  /** WTP spent: one per proficiency rank above Untrained, across all weapon groups. */
  public int spentWtp() { return sbg_character_view.get_training_spent(view); }

  /** {@link #spentWtp()} for any skill ledger. */
  public static int spentWtp(Map<String, Integer> skills) {
    try (Scratch s = Scratch.open()) {
      return GameLibrary.check(CharacterAbi.sbg_skills_training(CharacterRules.handle(), CharacterRules.counts(s, skills),
          skills.size()));
    }
  }

  /** Unspent WTP, clamped to 0 (a legacy SP-bought proficiency can overdraw it). */
  public int getRemainingWtp() { return Math.max(0, earnedWtp() - spentWtp()); }

  /** True with WTP to spend and the next rank's character-level gate met. */
  public boolean canTrainWeapon(WeaponGroup group) {
    return ask(s -> CharacterAbi.sbg_character_weapon_open(character, group.ordinal())) == 1;
  }

  /** Spends 1 WTP to raise the group one proficiency rank. */
  public boolean trainWeapon(WeaponGroup group) {
    return change(s -> CharacterAbi.sbg_character_weapon_train(character, group.ordinal())) == 1;
  }

  /** Rank in the given weapon group, derived from its proficiency skill level. */
  public ProficiencyRank getProficiency(WeaponGroup group) {
    return ProficiencyRank.fromLevel(ask(s -> CharacterAbi.sbg_character_weapon(character, group.ordinal())));
  }

  /**
   * Sets a weapon proficiency rank directly, spending no WTP and recording no undo
   * (debug / future class grants).
   */
  public void setProficiency(WeaponGroup group, ProficiencyRank rank) {
    change(s -> CharacterAbi.sbg_character_weapon_set(character, group.ordinal(), rank.ordinal()));
  }

  // ─────────────────────────────────────────────── Skills and feats

  /**
   * Invests 1 SP into the given skill, incrementing its level by 1.
   * Does nothing if SP is already exhausted. Weapon proficiency is not an SP skill: it is
   * bought with WTP through {@link #trainWeapon}.
   */
  public void investSkillPoint(String skillId) {
    change(s -> CharacterAbi.sbg_character_skill_add(character, s.of(skillId)));
  }

  /** Returns the current level of the given skill (0 if never invested). */
  public int getSkillLevel(String skillId) {
    return count(s -> CharacterAbi.sbg_character_skill(character, s.of(skillId)));
  }

  public int getRemainingSkillPoints() { return sbg_character_state.get_skill_points(view); }

  /**
   * Acquires the feat with the given id, deducting 1 FP.
   * Does nothing unless {@link #canAcquireFeat} allows it.
   */
  public void acquireFeat(String featId) {
    change(s -> CharacterAbi.sbg_character_feat_add(character, s.of(featId)));
  }

  /**
   * True when {@link #acquireFeat} would take the feat: an FP is left, the feat is not held yet
   * and its required level is not above this character's (issue #421 — the server refuses it too).
   */
  public boolean canAcquireFeat(String featId) {
    return ask(s -> CharacterAbi.sbg_character_feat_open(character, s.of(featId))) == 1;
  }

  /** Returns true if the player has acquired the given feat. */
  public boolean hasFeat(String featId) {
    return ask(s -> CharacterAbi.sbg_character_has_feat(character, s.of(featId))) == 1;
  }

  /** The names of all acquired feats, as {@link #getAcquiredFeatIds}. */
  public List<String> getFeats() { return new ArrayList<>(lists().featNames()); }

  public int getRemainingFeatPoints() { return sbg_character_state.get_feat_points(view); }

  // ─────────────────────────────────────────────── For saves and packets

  /** Ranks by talent key. */
  public Map<String, Integer> getSpentAbilityCp() { return lists().ranks(); }

  public Map<String, Integer> getSkillLevels() { return lists().skills(); }

  public Set<String> getAcquiredFeatIds() { return lists().feats(); }

  /** Immutable capture of the spendable RPG state, for save-or-discard on inventory exit. */
  public record RpgSnapshot(
      String classId,
      List<String> classInvestmentOrder,
      Map<String, Integer> spentAbilityCp,
      Map<String, Integer> skillLevels,
      Set<String> acquiredFeatIds,
      int[] abilityScores,
      int remainingAp,
      int remainingCp,
      int remainingSp,
      int remainingFp,
      int level,
      int xp) {

    private MemorySegment memory(Scratch s) {
      return state(s, classId, classInvestmentOrder, spentAbilityCp, skillLevels, acquiredFeatIds, abilityScores,
          remainingAp, remainingCp, remainingSp, remainingFp, level, xp);
    }
  }

  /** Captures the current RPG state (deep copies) so it can be restored later. */
  public RpgSnapshot snapshotRpgState() {
    Lists l = lists();
    return new RpgSnapshot(getSelectedClassId(), l.classes(), new HashMap<>(l.ranks()), new HashMap<>(l.skills()),
        new HashSet<>(l.feats()), getAbilityScores(), getRemainingAp(), getRemainingCp(), getRemainingSkillPoints(),
        getRemainingFeatPoints(), getLevel(), getXp());
  }

  /** Restores a previously captured RPG state ("discard changes"). */
  public void restoreRpgState(RpgSnapshot snapshot) {
    if (snapshot == null) return;
    change(s -> CharacterAbi.sbg_character_restore(character, snapshot.memory(s)));
  }

  /** True when the spendable RPG state differs from the given snapshot. */
  public boolean hasChangedSince(RpgSnapshot snapshot) {
    return snapshot == null || ask(s -> CharacterAbi.sbg_character_differs(character, snapshot.memory(s))) == 1;
  }

  // ─────────────────────────────────────────────── Session refunds (right-click undo)
  //
  // A right press takes back one point bought since a baseline: in game the panel session's (the state
  // the inventory / character sheet opened with), in character creation the blank character. A point the
  // baseline holds is saved and never refunded here. Each refund also drops its allocation from the undo
  // history, so creation's Undo never replays a point that is already gone.

  private boolean refund(int kind, String key, int index, RpgSnapshot baseline) {
    return baseline != null
        && change(s -> CharacterAbi.sbg_character_refund(character, kind, s.of(key), index, baseline.memory(s))) == 1;
  }

  /**
   * Removes one rank of {@code key} bought since {@code baseline}, refunding its CP at the re-derived
   * slot prices. Session ranks that stood on it go too: a node whose parent empties, and every ranked
   * node of a tier whose gate is no longer met. Refused when that cascade would take a rank the
   * baseline holds, or leave spent WTP above earned.
   *
   * @return true if ranks were removed
   */
  public boolean refundSessionRank(String key, RpgSnapshot baseline) {
    return refund(CharacterAbi.SBG_SPENT_RANK, key, -1, baseline);
  }

  /** Takes back one SP put into {@code skillId} since {@code baseline}. */
  public boolean refundSessionSkillPoint(String skillId, RpgSnapshot baseline) {
    return refund(CharacterAbi.SBG_SPENT_SKILL, skillId, -1, baseline);
  }

  /** Lowers {@code group} one proficiency rank trained since {@code baseline} (its WTP is free again). */
  public boolean refundSessionWeaponRank(WeaponGroup group, RpgSnapshot baseline) {
    return group != null && refund(CharacterAbi.SBG_SPENT_TRAINING, null, group.ordinal(), baseline);
  }

  /** Gives back feat {@code featId} when it was acquired since {@code baseline}, refunding its FP. */
  public boolean refundSessionFeat(String featId, RpgSnapshot baseline) {
    return refund(CharacterAbi.SBG_SPENT_FEAT, featId, -1, baseline);
  }

  /** Lowers ability {@code index} one point raised since {@code baseline}, refunding its AP. */
  public boolean refundSessionAbilityPoint(int index, RpgSnapshot baseline) {
    return refund(CharacterAbi.SBG_SPENT_SCORE, null, index, baseline);
  }

  // ─────────────────────────────────────────────── Bulk restore (used by save system)

  /**
   * Restores all RPG state from saved data. Called during world load.
   *
   * @param classOrder the class investment order, or null for data that predates it (old
   *                   saves): the order is then rebuilt from the ranks and CP re-derived from
   *                   the level
   */
  public void restore(String classId,
                      List<String> classOrder,
                      Map<String, Integer> abilityCp,
                      Map<String, Integer> skills,
                      Set<String> feats,
                      int cp, int sp, int fp,
                      int[] scores, int ap,
                      int level, int xp) {
    change(s -> CharacterAbi.sbg_character_load(character,
        state(s, classId, classOrder, abilityCp, skills, feats, scores, ap, cp, sp, fp, level, xp)));
  }

  // ─────────────────────────────────────────────── Network serialization

  /**
   * Serializes all character creation data to JSON for transmission to the server
   * on late-join character creation. Covers: background, class, ability scores,
   * CP spending, skill levels, feats, and point budgets.
   */
  public byte[] toCreationJson() {
    try (Scratch s = Scratch.open()) {
      return s.text((out, cap) -> CharacterAbi.sbg_character_creation(character, out, cap)).getBytes(StandardCharsets.UTF_8);
    }
  }

  /**
   * Applies character creation data received from the server on late join.
   * This is a subset of {@link #restore} — it does NOT touch level/xp.
   */
  public void applyFromJoinData(byte[] json) {
    if (json == null || json.length == 0) return;
    change(s -> {
      MemorySegment bytes = s.bytes(json.length);
      MemorySegment.copy(json, 0, bytes, ValueLayout.JAVA_BYTE, 0, json.length);
      return CharacterAbi.sbg_character_join(character, bytes, json.length);
    });
  }
}
