package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.EntityType;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Something a vulture hunts or a chick pecks: a player or a mob, as one thing. Two of them are equal
 * when they are the same creature.
 */
interface Prey {

    /** What kind of creature it is; {@link EntityType#REMOTE_PLAYER} for a player. */
    EntityType kind();

    /** Writes where its feet are into {@code out}; null once it is dead or gone. */
    Vector3d feet(Vector3d out);

    /** From its feet to the top of it, in blocks. */
    float height();

    /** Whether it could be carried off now: alive, and nothing else holds or carries it. */
    boolean seizable();

    /** Whether nothing solid stands between {@code eye} and its body. */
    boolean visibleFrom(Vector3dc eye);

    /** Its dexterity saving throw against {@code dc}. */
    boolean saves(int dc);

    /** The talons' blow, from {@code from}. */
    void strike(float amount, Vector3dc from);

    /** A chick's blow: it does not shove, and a mob it kills is eaten, leaving nothing behind. */
    void peck(float amount, Vector3dc from);

    /** Puts it in {@code vulture}'s talons; false when it cannot be held after all. */
    boolean seize(DireVulture vulture);
}
