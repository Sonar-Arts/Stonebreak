package com.stonebreak.player;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_tally;
import com.stonebreak.mobs.entities.EntityType;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Accumulates per-world gameplay statistics for the player: libstonebreak's {@code sbg_tally} ({@code stonebreak/character.h}).
 * Lives on {@link Player}, snapshotted into PlayerData on save, restored on load.
 */
public class PlayerStats {

    private final MemorySegment tally = sbg_tally.allocate(Arena.ofAuto());

    public void incrementEntitiesKilled() { count(CharacterAbi.SBG_TALLY_KILLS, 1); }
    public void addDamageDealt(double amount) { add(CharacterAbi.SBG_TALLY_DAMAGE, amount); }
    public void addTotalDistance(double d) { add(CharacterAbi.SBG_TALLY_DISTANCE, d); }
    public void addDistanceWalked(double d) { add(CharacterAbi.SBG_TALLY_WALKED, d); }
    public void addDistanceSprinted(double d) { add(CharacterAbi.SBG_TALLY_SPRINTED, d); }
    public void addDistanceInAir(double d) { add(CharacterAbi.SBG_TALLY_IN_AIR, d); }
    public void addTimeInAir(double seconds) { add(CharacterAbi.SBG_TALLY_SECONDS_IN_AIR, seconds); }
    public void addTimeFishing(double seconds) { add(CharacterAbi.SBG_TALLY_SECONDS_FISHING, seconds); }
    public void addBassCaught(long count) { count(CharacterAbi.SBG_TALLY_BASS, count); }
    public void addItemsCrafted(long count) { count(CharacterAbi.SBG_TALLY_CRAFTED, count); }
    public void incrementKillsForType(EntityType type) {
        CharacterAbi.sbg_tally_kill(tally, type.ordinal(), 1);
    }

    private void count(int what, long more) { CharacterAbi.sbg_tally_count(tally, what, more); }
    private void add(int what, double more) { CharacterAbi.sbg_tally_add(tally, what, more); }

    public long getEntitiesKilled()    { return sbg_tally.get_counts(tally, CharacterAbi.SBG_TALLY_KILLS); }
    public double getDamageDealt()     { return sbg_tally.get_amounts(tally, CharacterAbi.SBG_TALLY_DAMAGE); }
    public double getTotalDistance()   { return sbg_tally.get_amounts(tally, CharacterAbi.SBG_TALLY_DISTANCE); }
    public double getDistanceWalked()  { return sbg_tally.get_amounts(tally, CharacterAbi.SBG_TALLY_WALKED); }
    public double getDistanceSprinted(){ return sbg_tally.get_amounts(tally, CharacterAbi.SBG_TALLY_SPRINTED); }
    public double getDistanceInAir()   { return sbg_tally.get_amounts(tally, CharacterAbi.SBG_TALLY_IN_AIR); }
    public double getTimeInAir()       { return sbg_tally.get_amounts(tally, CharacterAbi.SBG_TALLY_SECONDS_IN_AIR); }
    public double getTimeFishing()     { return sbg_tally.get_amounts(tally, CharacterAbi.SBG_TALLY_SECONDS_FISHING); }
    public long getBassCaught()        { return sbg_tally.get_counts(tally, CharacterAbi.SBG_TALLY_BASS); }
    public long getItemsCrafted()      { return sbg_tally.get_counts(tally, CharacterAbi.SBG_TALLY_CRAFTED); }

    /** As it is now: a type is in it once it was killed, or a save had it. */
    public Map<EntityType, Long> getKillsByType() {
        Map<EntityType, Long> kills = new EnumMap<>(EntityType.class);
        long known = sbg_tally.get_known(tally);
        for (EntityType type : EntityType.values()) {
            if ((known >> type.ordinal() & 1) != 0) kills.put(type, sbg_tally.get_kills(tally, type.ordinal()));
        }
        return Collections.unmodifiableMap(kills);
    }

    public void restore(long entitiesKilled, double damageDealt, double totalDistance,
                        double distanceWalked, double distanceSprinted,
                        double distanceInAir, double timeInAir) {
        sbg_tally.set_counts(tally, CharacterAbi.SBG_TALLY_KILLS, entitiesKilled);
        sbg_tally.set_amounts(tally, CharacterAbi.SBG_TALLY_DAMAGE, damageDealt);
        sbg_tally.set_amounts(tally, CharacterAbi.SBG_TALLY_DISTANCE, totalDistance);
        sbg_tally.set_amounts(tally, CharacterAbi.SBG_TALLY_WALKED, distanceWalked);
        sbg_tally.set_amounts(tally, CharacterAbi.SBG_TALLY_SPRINTED, distanceSprinted);
        sbg_tally.set_amounts(tally, CharacterAbi.SBG_TALLY_IN_AIR, distanceInAir);
        sbg_tally.set_amounts(tally, CharacterAbi.SBG_TALLY_SECONDS_IN_AIR, timeInAir);
    }

    /** Fishing and crafting counters; separate from {@link #restore} so saves predating them stay zero. */
    public void restoreActivity(double timeFishing, long bassCaught, long itemsCrafted) {
        sbg_tally.set_amounts(tally, CharacterAbi.SBG_TALLY_SECONDS_FISHING, timeFishing);
        sbg_tally.set_counts(tally, CharacterAbi.SBG_TALLY_BASS, bassCaught);
        sbg_tally.set_counts(tally, CharacterAbi.SBG_TALLY_CRAFTED, itemsCrafted);
    }

    public void restoreKillsByType(Map<EntityType, Long> map) {
        CharacterAbi.sbg_tally_kills_forget(tally);
        map.forEach((type, kills) -> CharacterAbi.sbg_tally_kill(tally, type.ordinal(), kills));
    }
}
