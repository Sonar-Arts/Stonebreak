package com.stonebreak.player;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityType;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Tracks per-player discovery data for the Entity Glossary screen: libstonebreak's {@code sbg_discoveries} ({@code stonebreak/character.h}).
 * Lives on {@link Player}, snapshotted into PlayerData on save, restored on load.
 *
 * <p>Discovery is gated on gameplay events:
 * <ul>
 *   <li><b>Variants seen</b> — player is within ~16 blocks and roughly in view of an entity</li>
 *   <li><b>Weakness discovered</b> — Ranger fully Studies the entity as Quarry (isMarkedPrey)</li>
 * </ul>
 */
public class EntityDiscoveries {

    private final MemorySegment discoveries;

    public EntityDiscoveries() {
        MemorySegment made = CharacterAbi.sbg_discoveries_create();
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        discoveries = made.reinterpret(Arena.ofAuto(), CharacterAbi::sbg_discoveries_destroy);
    }

    /** Records that the player has seen the given texture variant for an entity type. Upper and lower case are the same. */
    public void recordVariantSeen(EntityType type, String variant) {
        if (type == null || variant == null) return;
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(CharacterAbi.sbg_discoveries_see(discoveries, type.ordinal(), s.of(variant)));
        }
    }

    /**
     * Records that the player has discovered the weakness of the given entity type.
     * Idempotent — calling multiple times has no additional effect.
     */
    public void recordWeaknessDiscovered(EntityType type) {
        if (type != null) GameLibrary.check(CharacterAbi.sbg_discoveries_find_weakness(discoveries, type.ordinal()));
    }

    /** True if the player has seen the given variant for this entity type. */
    public boolean hasSeenVariant(EntityType type, String variant) {
        if (type == null || variant == null) return false;
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(CharacterAbi.sbg_discoveries_seen(discoveries, type.ordinal(), s.of(variant))) == 1;
        }
    }

    /** True if the player has discovered the weakness of this entity type. */
    public boolean isWeaknessDiscovered(EntityType type) {
        return type != null && GameLibrary.check(CharacterAbi.sbg_discoveries_weakness(discoveries, type.ordinal())) == 1;
    }

    /** All variants seen per entity type, as they are now. */
    public Map<EntityType, Set<String>> getVariantsSeen() {
        Map<EntityType, Set<String>> seen = new EnumMap<>(EntityType.class);
        try (Scratch s = Scratch.open()) {
            MemorySegment rows = s.bytes(8);
            for (EntityType type : EntityType.values()) {
                int count = GameLibrary.check(CharacterAbi.sbg_discoveries_variants(discoveries, type.ordinal(), rows));
                if (count < 0) continue;
                MemorySegment row = rows.get(ValueLayout.ADDRESS, 0).reinterpret(count * ValueLayout.ADDRESS.byteSize());
                Set<String> variants = new LinkedHashSet<>();
                for (int i = 0; i < count; i++) variants.add(NativeApi.text(row.getAtIndex(ValueLayout.ADDRESS, i)));
                seen.put(type, variants);
            }
        }
        return seen;
    }

    /** The entity types whose weakness has been discovered, as they are now. */
    public Set<EntityType> getWeaknessesDiscovered() {
        Set<EntityType> known = EnumSet.noneOf(EntityType.class);
        for (EntityType type : EntityType.values()) {
            if (isWeaknessDiscovered(type)) known.add(type);
        }
        return Collections.unmodifiableSet(known);
    }

    /**
     * Restores discovery state from saved data. Called during world load.
     */
    public void restore(Map<EntityType, Set<String>> variants, Set<EntityType> weaknesses) {
        GameLibrary.check(CharacterAbi.sbg_discoveries_clear(discoveries));
        if (variants != null) {
            variants.forEach((type, names) -> {
                try (Scratch s = Scratch.open()) {
                    GameLibrary.check(CharacterAbi.sbg_discoveries_put(discoveries, type.ordinal(), CharacterRules.texts(s, names), names.size()));
                }
            });
        }
        if (weaknesses != null) weaknesses.forEach(this::recordWeaknessDiscovered);
    }
}
