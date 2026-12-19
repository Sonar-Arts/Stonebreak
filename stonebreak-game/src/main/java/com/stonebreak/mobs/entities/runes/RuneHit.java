package com.stonebreak.mobs.entities.runes;

import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

import java.util.List;

/**
 * The circumstances of a rune hit, for the effects of its elements ({@link ElementEffect}).
 *
 * @param world          the world the spell is simulated in; may be null (no creatures near then)
 * @param creditPlayerId the caster, credited with whatever the effects deal (negative: nobody)
 * @param from           where the hit comes from (pushes go away from it); may be null
 */
public record RuneHit(World world, int creditPlayerId, Vector3dc from) {

    /** Every living creature of the world the spell is simulated in. */
    public List<LivingEntity> creatures() {
        EntityManager em = world == null ? null : world.getEntityManager();
        return em == null ? List.of() : em.getLivingEntities();
    }
}
