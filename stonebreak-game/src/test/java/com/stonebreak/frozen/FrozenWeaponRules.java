package com.stonebreak.frozen;

import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.items.weapon.DamageType;


import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.registry.ItemRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenWeaponRules {

    private static final Logger logger = LoggerFactory.getLogger(FrozenWeaponRules.class);

    /** Per-item cache; {@code Optional.empty()} = item is not a weapon. */
    private static final Map<ItemType, Optional<FrozenWeaponStats>> CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, CACHE::clear);
    }

    private FrozenWeaponRules() {
    }

    /** Stats for striking with {@code item}; {@link FrozenWeaponStats#UNARMED} for {@code null} or non-weapons. */
    public static FrozenWeaponStats statsFor(ItemType item) {
        if (item == null) return FrozenWeaponStats.UNARMED;
        return CACHE.computeIfAbsent(item, FrozenWeaponRules::lookup).orElse(FrozenWeaponStats.UNARMED);
    }

    private static Optional<FrozenWeaponStats> lookup(ItemType item) {
        String objectId = ItemType.objectIdFor(item);
        if (objectId == null) return Optional.empty();
        try {
            return ItemRegistry.getInstance().get(objectId)
                    .map(e -> e.sboData() != null
                            ? SboGameplay.of(e.sboData()).weapon() : null)
                    .flatMap(w -> toStats(objectId, w));
        } catch (RuntimeException ex) {
            logger.warn("Failed to read weapon data for {}: {}", item, ex.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<FrozenWeaponStats> toStats(String objectId, SboGameplay.WeaponData w) {
        try {
            return Optional.of(new FrozenWeaponStats(
                    WeaponGroup.valueOf(w.group().toUpperCase(Locale.ROOT)),
                    DamageType.valueOf(w.damageType().toUpperCase(Locale.ROOT)),
                    new FrozenDamageDice(w.dice().count(), w.dice().sides(), w.dice().bonus()),
                    w.swingSeconds()));
        } catch (IllegalArgumentException ex) {
            logger.warn("Ignoring weapon data for {} (group '{}', damage type '{}'): {}",
                    objectId, w.group(), w.damageType(), ex.getMessage());
            return Optional.empty();
        }
    }
}
