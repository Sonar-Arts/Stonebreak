package com.stonebreak.mobs.goblin.camp;

import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Objects;

/**
 * One camp goblin out of the world: on its camp's roster, frozen with the camp, or away in a chunk
 * that unloaded. It keeps what the goblin is (its loadout) and how it left (where it stood, which
 * way it faced, how hurt it was), so the goblin that comes back is the one that left.
 *
 * <p>Immutable. A record with no spot ({@code x} is NaN) comes back at the fire: a new goblin, one
 * brought home (WayHome), or one from an old save. A NaN {@code health} means unhurt.
 *
 * @param x      where it stood, or NaN for "at the fire"
 * @param yaw    which way it faced, in degrees (only kept with a spot)
 * @param health its health when it left, or NaN for full health
 */
public record GoblinRecord(GoblinLoadout loadout, double x, double y, double z, float yaw, float health) {

    public GoblinRecord {
        Objects.requireNonNull(loadout, "loadout");
        if (Double.isNaN(x) || Double.isNaN(y) || Double.isNaN(z)) {
            x = Double.NaN;
            y = Double.NaN;
            z = Double.NaN;
            yaw = 0.0f;
        }
    }

    /** A goblin to come out at the fire, unhurt. */
    public static GoblinRecord atFire(GoblinLoadout loadout) {
        return new GoblinRecord(loadout, Double.NaN, Double.NaN, Double.NaN, 0.0f, Float.NaN);
    }

    /** {@code goblin} as it leaves the world where it stands (its chunk or its camp unloading). */
    public static GoblinRecord of(Goblin goblin) {
        Vector3d at = goblin.getPosition();
        return new GoblinRecord(goblin.getLoadout(), at.x, at.y, at.z, goblin.getYaw(), healthOf(goblin));
    }

    /** {@code goblin} brought home: it comes back at the fire, still as hurt as it was. */
    public static GoblinRecord homeward(Goblin goblin) {
        return new GoblinRecord(goblin.getLoadout(), Double.NaN, Double.NaN, Double.NaN, 0.0f, healthOf(goblin));
    }

    private static float healthOf(Goblin goblin) {
        float health = goblin.getHealth();
        return health < goblin.getMaxHealth() ? health : Float.NaN;
    }

    /** Whether it left from a spot of its own (false: it comes back at the fire). */
    public boolean hasSpot() {
        return !Double.isNaN(x);
    }

    /** Whether it was hurt when it left. */
    public boolean wounded() {
        return !Float.isNaN(health);
    }

    /** Where it stood. Only meaningful with {@link #hasSpot()}. */
    public Vector3d spot() {
        return new Vector3d(x, y, z);
    }

    /** The goblin brought back into {@code world} at {@code at}, with its facing and its wounds. */
    public Goblin spawn(World world, Vector3dc at) {
        Goblin goblin = new Goblin(world, at, loadout);
        if (hasSpot()) {
            goblin.setYaw(yaw);
        }
        if (wounded()) {
            goblin.setHealth(health);
        }
        return goblin;
    }
}
