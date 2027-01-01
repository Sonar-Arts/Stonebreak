package com.stonebreak.frozen.things;

import com.stonebreak.mobs.entities.*;

import java.util.random.RandomGenerator;
import static com.stonebreak.player.PlayerConstants.RUNE_PUSH_LIFT;
import static com.stonebreak.player.PlayerConstants.RUNE_SAVE_DC;

import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.runes.ElementEffects;
import com.stonebreak.mobs.entities.runes.RuneHit;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.List;

/**
 * How a runic spell hurts: arcane damage credited to the caster, then each element's effect (its
 * damage over time credited to the caster too). Fused elements share the hit: each effect scales
 * from its part of the damage.
 * Shared by the bolt, the zone and the channelled cones ({@link RuneConeSweep}: flame, spray) so all hit the same way.
 *
 * <p>Whatever strikes an area rolls its damage once for everyone in it, and each creature then rolls 1d20 plus its DEX
 * modifier to save: it takes half and none of the side effects. A bolt's own hit allows no save.
 *
 * <p>A player or ally a spell may not strike it passes by, except that Fire burns the rot off them ({@link #cleanse}).
 */
public final class FrozenRuneStrike {

    /** What a creature this many blocks from where an area hit goes off takes of it: 1 = the damage rolled. */
    @FunctionalInterface
    interface Reach {
        float at(double distance);
    }

    /**
     * One hit of a spell, whoever it strikes.
     *
     * @param elements  the elements it strikes with
     * @param average   average of the dice it rolls; its elements' effects scale from this, whatever was rolled
     * @param bonus     flat damage on top of the dice
     * @param saveDc    what a creature's saving throw must reach, or {@link #NO_SAVE}
     * @param repeating one of many hits in a row (a spray's sweep, an area's pulse): it never crits, and does nothing
     *                  at all to a creature still invulnerable from the last one
     */
    record Blow(List<RuneType> elements, float average, int bonus, int saveDc, boolean repeating) {

        static final int NO_SAVE = 0;

        /** What a bolt of {@code e} does to the creature it flies into. */
        static Blow direct(RuneEffect e) {
            return new Blow(e.elements(), e.damage(), e.intModifier(), NO_SAVE, false);
        }

        /** What {@code e} does to everything in its area when it goes off. */
        static Blow blast(RuneEffect e) {
            return new Blow(e.elements(), e.damage(), e.intModifier(), RUNE_SAVE_DC + e.intModifier(), false);
        }

        /** One pulse of the area {@code e} leaves or holds: dice only. */
        static Blow pulse(RuneEffect e) {
            return new Blow(e.elements(), e.pulseDamage(), 0, RUNE_SAVE_DC + e.intModifier(), true);
        }

        /** One sweep of a channelled cone. */
        static Blow sweep(List<RuneType> elements, float average, int intModifier) {
            return new Blow(elements, average, intModifier, RUNE_SAVE_DC + intModifier, true);
        }

        DamageRoll roll(RandomGenerator random) {
            return repeating ? CombatRolls.tick(random, average, bonus) : CombatRolls.spell(random, average, bonus);
        }
    }

    private FrozenRuneStrike() {
    }

    /** {@link #hit(World, int, LivingEntity, Blow, DamageRoll, float, Vector3dc)} from a spell entity. */
    static boolean hit(FrozenEntity source, LivingEntity target, Blow blow, DamageRoll roll, float reach, Vector3dc from) {
        return hit(source.getWorld(), source.getOwnerPlayerId(), target, blow, roll, reach, from);
    }

    /**
     * Strikes one creature for player {@code ownerPlayerId} (-1 = nobody), if it may be struck, with what {@code blow}
     * rolled: at least 1 damage.
     *
     * @param reach multiplies the roll for the way the hit came ({@link com.stonebreak.mobs.entities.runes.KineticReach})
     * @param from  where the hit comes from: pushes go away from it
     * @return whether its side effects took hold: false when it saved, or a repeating hit did not land
     */
    static boolean hit(World world, int ownerPlayerId, LivingEntity target, Blow blow, DamageRoll roll, float reach,
                       Vector3dc from) {
        if (!strikes(target) || blow.average() <= 0f) return false;
        DamageRoll taken = new DamageRoll(Math.max(1f, Math.round(roll.amount() * reach)), roll.crit());
        if (blow.saveDc() != Blow.NO_SAVE && CombatRolls.save(target.random(), blow.saveDc(), dexModifier(target))) {
            taken = taken.halved();
        }
        float dealt = FrozenProjectileDamage.deal(world, ownerPlayerId, target, taken, LivingEntity.DamageSource.ARCANE);
        if (taken.saved() || (blow.repeating() && dealt <= 0f)) return false;
        RuneHit hit = new RuneHit(world, ownerPlayerId, from);
        for (RuneType element : blow.elements()) {
            ElementEffects.of(element).apply(target, blow.average() * reach / blow.elements().size(), hit);
        }
        return true;
    }

    private static int dexModifier(LivingEntity target) {
        EntityAttributes attributes = target.getType().getAttributes();
        return attributes == null ? 0 : EntityAttributes.getModifier(attributes.dex());
    }

    /**
     * Strikes every creature whose model comes within {@code radius} of {@code center} with one roll of {@code blow},
     * throwing those that fail their save back by {@code knockback} - or, with Kinetic, pulling them in by as much.
     * Those it may not strike are {@link #cleanse cleansed}.
     */
    static void area(FrozenEntity source, FrozenEntityManager em, Vector3dc center, float radius, Blow blow, Reach reach,
                     float knockback) {
        if (em == null) return;
        DamageRoll roll = blow.roll(source.random());
        double outward = blow.elements().contains(RuneType.KINETIC) ? -1.0 : 1.0;
        for (LivingEntity le : em.getLivingEntities()) {
            double distance = le.getHitBox().distanceTo(center); // to the model, wherever on it the blast goes off
            if (distance > radius) continue;
            if (!strikes(le)) {
                cleanse(le, blow.elements());
                continue;
            }
            if (hit(source, le, blow, roll, reach.at(distance), center) && knockback > 0f) {
                le.applyKnockback(new Vector3f((float) (outward * (le.getPosition().x - center.x())), 0f,
                        (float) (outward * (le.getPosition().z - center.z()))), knockback, knockback * RUNE_PUSH_LIFT);
            }
        }
    }

    /** A spell touching someone it may not strike: its Fire burns their rot away, and nothing else happens. */
    static void cleanse(LivingEntity touched, List<RuneType> elements) {
        if (touched.isAlive() && elements.contains(RuneType.FIRE)) touched.removeStatusEffect(StatusEffectType.BLIGHTED);
    }

    /** Whether a spell may strike {@code target}. */
    public static boolean strikes(LivingEntity target) {
        return target != null && target.isAlive() && target.isPlayerAttackable();
    }
}
