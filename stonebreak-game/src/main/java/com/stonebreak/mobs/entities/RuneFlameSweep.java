package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_HALF_ANGLE;
import static com.stonebreak.player.PlayerConstants.RUNE_EMBER_FLAME_RANGE;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * One tick of the Ember cantrip's flame (Fire, a held flamethrower): burns every creature in a short cone off the
 * caster's palm that the flame can reach (no solid block between), each struck as a rune hit is
 * ({@link RuneStrike}: arcane damage, then the burn). No entity: the flame is drawn on every client from the caster's
 * replicated gesture, and the server runs one sweep per {@code KIND_RUNE_FLAME} spawn.
 */
public final class RuneFlameSweep {

    /** How far along the line to a creature each sight check steps, blocks (as a bolt's collision sub-step). */
    private static final double SIGHT_STEP = 0.25;
    /** Extra reach sideways, blocks: the flame's tongues are wider than a geometric cone at the root. */
    private static final double ROOT_WIDTH = 0.35;

    private RuneFlameSweep() {
    }

    /**
     * Burns what the flame from {@code origin} along {@code direction} reaches, for {@code damage} each, credited to
     * player {@code ownerPlayerId} (-1 = nobody). Returns how many creatures it struck.
     */
    public static int sweep(World world, EntityManager em, int ownerPlayerId, Vector3dc origin, Vector3fc direction,
                            float damage) {
        if (world == null || em == null || damage <= 0f || direction.lengthSquared() < 1e-6f) return 0;
        Vector3f dir = new Vector3f(direction).normalize();
        double tan = Math.tan(Math.toRadians(RUNE_EMBER_FLAME_HALF_ANGLE));
        int struck = 0;
        Vector3d centre = new Vector3d();
        for (LivingEntity le : em.getLivingEntities()) {
            if (!le.isAlive() || !le.isPlayerAttackable()) continue;
            Vector3d p = le.getPosition();
            centre.set(p.x, p.y + le.getHeight() * 0.5, p.z);
            if (!inFlame(origin, dir, tan, centre, le.getWidth(), le.getHeight())) continue;
            if (!clearLine(world, origin, centre)) continue;
            RuneStrike.hit(world, ownerPlayerId, le, RuneType.FIRE, damage);
            struck++;
        }
        return struck;
    }

    /**
     * Whether a creature centred at {@code centre} ({@code width} x {@code height}) lies in the flame: ahead of the
     * palm within {@link com.stonebreak.player.PlayerConstants#RUNE_EMBER_FLAME_RANGE} and within the cone's width
     * there (its own half-size counts, so a big creature at the edge is still licked).
     */
    static boolean inFlame(Vector3dc origin, Vector3fc dir, double tanHalfAngle, Vector3dc centre, float width,
                           float height) {
        double dx = centre.x() - origin.x(), dy = centre.y() - origin.y(), dz = centre.z() - origin.z();
        double along = dx * dir.x() + dy * dir.y() + dz * dir.z();
        double size = Math.max(width, height) * 0.5;
        if (along < -size || along > RUNE_EMBER_FLAME_RANGE + size) return false;
        double px = dx - along * dir.x(), py = dy - along * dir.y(), pz = dz - along * dir.z();
        double perp = Math.sqrt(px * px + py * py + pz * pz);
        return perp <= Math.max(0.0, along) * tanHalfAngle + ROOT_WIDTH + size;
    }

    /** True when no solid block (grass and flowers let fire by, as they do bolts) stands between the two points. */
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
