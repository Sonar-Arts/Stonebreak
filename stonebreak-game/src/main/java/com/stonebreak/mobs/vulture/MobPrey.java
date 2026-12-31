package com.stonebreak.mobs.vulture;

import com.stonebreak.audio.EntitySounds;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.EntityAttributes;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.mobs.entities.ai.perception.SightLine;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.EnumSet;
import java.util.Set;

/** A goblin or an animal as prey. */
final class MobPrey implements Prey {

    /** The mobs the birds eat. */
    static final Set<EntityType> KINDS = EnumSet.of(EntityType.GOBLIN, EntityType.COW, EntityType.SHEEP,
            EntityType.CHICKEN, EntityType.GOOSE);

    private final LivingEntity mob;
    private final SightLine sight;
    /** Whether it was in an entity manager when it was found, so that losing its handle means it left the world. */
    private final boolean tracked;

    MobPrey(LivingEntity mob, SightLine sight) {
        this.mob = mob;
        this.sight = sight;
        this.tracked = mob.getEntityHandle() != 0L;
    }

    private boolean gone() {
        return !mob.isAlive() || (tracked && mob.getEntityHandle() == 0L);
    }

    @Override
    public EntityType kind() {
        return mob.getType();
    }

    @Override
    public Vector3d feet(Vector3d out) {
        return gone() ? null : out.set(mob.getX(), mob.getY() - mob.getLegHeight(), mob.getZ());
    }

    @Override
    public float height() {
        return mob.getLegHeight() + mob.getHeight();
    }

    /** A bird already on the wing is no prey: it would only fly out of the nest again. */
    @Override
    public boolean seizable() {
        return !gone() && !mob.isRiding() && !mob.isSelfPropelled();
    }

    @Override
    public boolean visibleFrom(Vector3dc eye) {
        return sight.clear(mob.getWorld(), eye, mob.getPosition().add(0, mob.getHeight() * 0.5, 0), false);
    }

    @Override
    public boolean saves(int dc) {
        return CombatRolls.save(mob.random(), dc, EntityAttributes.getModifier(mob.getType().getAttributes().dex()));
    }

    @Override
    public void strike(float amount, Vector3dc from) {
        mob.damage(amount, DamageSource.MOB, from, false);
    }

    /**
     * No attacker position, so no knockback out of the nest. The peck that would kill it takes it out
     * of the world instead of through its death, which is where drops come from.
     */
    @Override
    public void peck(float amount, Vector3dc from) {
        float taken = amount * mob.getIncomingDamageMultiplier(DamageSource.MOB)
                * mob.getType().resistance(DamageType.UNTYPED);
        if (taken < mob.getHealth()) {
            mob.damage(amount, DamageSource.MOB, null, false);
            return;
        }
        EntitySounds.emit(mob, EntitySounds.EVENT_DEATH);
        if (mob.getAI() != null) {
            mob.getAI().cleanup();
        }
        mob.setHealth(0f);
        mob.setAlive(false); // the entity manager takes the dead away, and tells the clients
    }

    @Override
    public boolean seize(DireVulture vulture) {
        if (!seizable()) {
            return false;
        }
        vulture.holdEntity(mob);
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MobPrey prey && prey.mob == mob;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(mob);
    }
}
