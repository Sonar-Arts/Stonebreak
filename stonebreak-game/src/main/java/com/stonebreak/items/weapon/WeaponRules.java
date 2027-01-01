package com.stonebreak.items.weapon;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_weapon_stats;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.ItemType;

import java.lang.foreign.MemorySegment;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves the melee {@link WeaponStats} of an item.
 *
 * <p>Data-driven (SBO 1.10, authored in Open Mason's SBO editor): a weapon's
 * item SBO carries a {@code weapon} section ({@link SboGameplay.WeaponData}:
 * group, damage type, damage dice and swing seconds). Any item without one —
 * blocks, materials, food — strikes like a bare fist ({@link WeaponStats#UNARMED}),
 * as does a section naming a group or damage type the game does not know.
 */
public final class WeaponRules {

    /** Per-item cache; {@link WeaponStats#UNARMED} = item is not a weapon. */
    private static final Map<ItemType, WeaponStats> CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, CACHE::clear);
    }

    private WeaponRules() {
    }

    /** Stats for striking with {@code item}; {@link WeaponStats#UNARMED} for {@code null} or non-weapons. */
    public static WeaponStats statsFor(ItemType item) {
        if (item == null) return WeaponStats.UNARMED;
        return CACHE.computeIfAbsent(item, WeaponRules::lookup);
    }

    private static WeaponStats lookup(ItemType item) {
        try (Scratch s = Scratch.open()) {
            MemorySegment stats = s.bytes(sbg_weapon_stats.BYTES);
            if (GameLibrary.check(ItemsAbi.sbg_item_weapon(GameContent.handle(), item.getId(), stats)) == 0) return WeaponStats.UNARMED;
            return WeaponStats.of(stats);
        }
    }
}
