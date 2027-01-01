package com.stonebreak.mobs.entities;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.runes.KineticReach;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * One tick of a channelled cone ({@link RuneCone}: the Ember's flame, the Splash's spray, a spell slot's stream): strikes every
 * creature in the cone off the caster's palm that it can reach (no solid block between), each struck as a rune hit is
 * ({@link RuneStrike}: arcane damage, then the element's effect - the flame burns, the spray slows). No entity: the
 * cone is drawn on every client from the caster's replicated gesture, and the server runs one sweep per
 * {@code KIND_RUNE_CONE} spawn.
 */
public final class RuneConeSweep {

    /** How far along the line to a creature each sight check steps, blocks (as a bolt's collision sub-step). */
    private static final double SIGHT_STEP = 0.25;
    /** Extra reach sideways, blocks: the flame's tongues and the spray's sheet are wider than a cone at the root. */
    private static final double ROOT_WIDTH = 0.35;

    private RuneConeSweep() {
    }

    /**
     * Strikes what {@code cone} from {@code origin} along {@code direction} reaches, with one roll of dice
     * averaging {@code damage} plus {@code intModifier}, credited to player {@code ownerPlayerId} (-1 = nobody).
     * Returns how many creatures it reached.
     */
    public static int sweep(World world, EntityManager em, int ownerPlayerId, RuneCone cone, Vector3dc origin,
                            Vector3fc direction, float damage, int intModifier) {
        return cone == null ? 0 : sweep(world, em, ownerPlayerId, cone, java.util.List.of(cone.element()), origin,
                direction, damage, intModifier);
    }

    /** As {@link #sweep(World, EntityManager, int, RuneCone, Vector3dc, Vector3fc, float, int)}, with {@code elements}. */
    public static int sweep(World world, EntityManager em, int ownerPlayerId, RuneCone cone,
                            java.util.List<com.stonebreak.player.combat.magic.runes.RuneType> elements,
                            Vector3dc origin, Vector3fc direction, float damage, int intModifier) {
        if (world == null || em == null || cone == null || damage <= 0f || direction.lengthSquared() < 1e-6f) return 0;
        Vector3f dir = new Vector3f(direction).normalize();
        double tan = Math.tan(Math.toRadians(cone.halfAngle()));
        int struck = 0;
        RuneStrike.Blow blow = RuneStrike.Blow.sweep(elements, damage, intModifier);
        DamageRoll roll = blow.roll(com.stonebreak.world.WorldRandom.of(world).stream("spells"));
        Vector3d centre = new Vector3d();
        for (LivingEntity le : em.getLivingEntities()) {
            if (!le.isAlive()) continue;
            Entity.BoundingBox model = le.getHitBox(); // the model, as bolts and arrows see it
            centre.set(model.minX + model.maxX, model.minY + model.maxY, model.minZ + model.maxZ).mul(0.5);
            float width = (float) Math.max(model.maxX - model.minX, model.maxZ - model.minZ);
            if (!inCone(origin, dir, tan, cone.range(), centre, width, (float) (model.maxY - model.minY))) continue;
            if (!clearLine(world, origin, centre)) continue;
            if (!RuneStrike.strikes(le)) {
                RuneStrike.cleanse(le, elements);
                continue;
            }
            RuneStrike.hit(world, ownerPlayerId, le, blow, roll,
                    KineticReach.multiplier(elements, origin.distance(centre), cone.range()), origin);
            struck++;
        }
        return struck;
    }

    /**
     * Whether a creature centred at {@code centre} ({@code width} x {@code height}) lies in the cone: ahead of the
     * palm within {@code range} and within the cone's width there (its own half-size counts, so a big creature at the
     * edge is still reached).
     */
    static boolean inCone(Vector3dc origin, Vector3fc dir, double tanHalfAngle, double range, Vector3dc centre,
                          float width, float height) {
        double dx = centre.x() - origin.x(), dy = centre.y() - origin.y(), dz = centre.z() - origin.z();
        double along = dx * dir.x() + dy * dir.y() + dz * dir.z();
        double size = Math.max(width, height) * 0.5;
        if (along < -size || along > range + size) return false;
        double px = dx - along * dir.x(), py = dy - along * dir.y(), pz = dz - along * dir.z();
        double perp = Math.sqrt(px * px + py * py + pz * pz);
        return perp <= Math.max(0.0, along) * tanHalfAngle + ROOT_WIDTH + size;
    }

    /** True when no solid block (grass and flowers let the cone by, as they do bolts) stands between the two points. */
    static boolean clearLine(World world, Vector3dc from, Vector3dc to) {
        double dx = to.x() - from.x(), dy = to.y() - from.y(), dz = to.z() - from.z();
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int steps = (int) Math.ceil(len / SIGHT_STEP);
        for (int i = 1; i < steps; i++) {
            double f = (double) i / steps;
            BlockType block = world.getBlockAt((int) Math.floor(from.x() + dx * f), (int) Math.floor(from.y() + dy * f),
                    (int) Math.floor(from.z() + dz * f));
            if (block != null && block != BlockType.AIR && !block.passesProjectiles()) return false;
        }
        return true;
    }
}
