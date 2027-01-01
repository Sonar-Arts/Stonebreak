package com.stonebreak.player;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.cow.Cow;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * Throttled sighter that records texture variants for nearby entities within the
 * player's FOV. Drives the "variants seen" dimension of the Entity Glossary.
 *
 * <p>Checks every 0.5s. For each glossary-type entity within 16 blocks and roughly
 * in front of the camera (dot ≥ 0.6, ~53° cone), records the variant. No raycast
 * occlusion — cheapest reasonable approximation. Who is near and in view is libstonebreak's
 * ({@code sbg_sight}); which kinds count and what their variant is called stays here.
 *
 * <p>Deliberately lives outside EntityManager.update() — that method also runs in
 * the server world (ServerLevel) and must not record sightings.
 */
public class EntitySightingTracker {

    private final MemorySegment timer = Arena.ofAuto().allocate(ValueLayout.JAVA_FLOAT);

    public void update(float deltaTime) {
        if (CharacterAbi.sbg_sight_due(timer, deltaTime) == 0) return;

        Player player = Game.getPlayer();
        EntityManager entityManager = Game.getEntityManager();
        if (player == null || entityManager == null) return;

        List<LivingEntity> there = new ArrayList<>();
        for (LivingEntity entity : entityManager.getLivingEntities()) {
            // A veiled vestige is a pair of eyes in the fog, not a sighting.
            if (isInGlossary(entity.getType()) && !entity.hasStatusEffect(StatusEffectType.VEILED)) there.add(entity);
        }
        if (there.isEmpty()) return;

        Vector3d feet = player.getPosition();
        Vector3f front = player.getCamera().getFront();
        try (Scratch s = Scratch.open()) {
            MemorySegment eye = s.bytes(3 * 8), at = s.bytes(there.size() * 24L), seen = s.bytes(there.size());
            put(eye, 0, feet.x, feet.y + PlayerCharacter.get().eyeHeight(), feet.z);
            for (int i = 0; i < there.size(); i++) {
                Vector3d pos = there.get(i).getPosition();
                put(at, i, pos.x, pos.y, pos.z);
            }
            CharacterAbi.sbg_sight(eye, s.floats(front.x, front.y, front.z), at, there.size(), seen);
            for (int i = 0; i < there.size(); i++) {
                if (seen.get(ValueLayout.JAVA_BYTE, i) == 0) continue;
                LivingEntity entity = there.get(i);
                player.getEntityDiscoveries().recordVariantSeen(entity.getType(), resolveVariant(entity, entity.getType()));
            }
        }
    }

    private static void put(MemorySegment to, int index, double x, double y, double z) {
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 3L * index, x);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 3L * index + 1, y);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 3L * index + 2, z);
    }

    private static boolean isInGlossary(EntityType type) {
        return switch (type) {
            case COW, SHEEP, CHICKEN, GOBLIN, VESTIGE, DIRE_VULTURE, DIRE_VULTURE_CHICK, BASS -> true;
            default -> false;
        };
    }

    private static String resolveVariant(LivingEntity entity, EntityType type) {
        return switch (type) {
            case COW -> entity instanceof Cow cow ? cow.getTextureVariant() : "default";
            case SHEEP -> entity instanceof com.stonebreak.mobs.sheep.Sheep sheep
                ? sheep.getTextureVariant() : "default";
            case CHICKEN, GOBLIN, VESTIGE, DIRE_VULTURE, DIRE_VULTURE_CHICK, BASS -> "default";
            default -> null;
        };
    }
}
