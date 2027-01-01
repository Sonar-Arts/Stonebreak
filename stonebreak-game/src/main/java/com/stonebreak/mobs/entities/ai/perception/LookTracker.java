package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_habits;
import com.stonebreak.abi.Scratch;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Reads one player's body language over the last few seconds ({@code sbg_habits}), for a mob that must not be caught:
 * how hard they are whipping the camera around, how long they have had their back to it, and
 * whether they are on the move. Fed one sample per AI tick by its owner.
 *
 * <p>Kept per stalker rather than per player: each one only cares about the player it hunts, and
 * "how long has their back been turned" is measured against that stalker's own position.
 */
public final class LookTracker {

    private final MemorySegment habits = Arena.ofAuto().allocate(sbg_habits.BYTES, sbg_habits.ALIGN);

    /**
     * Takes this tick's sample.
     *
     * @param look     unit direction the player looks
     * @param player   the player's feet
     * @param watcher  where the stalker is, for the back-turned clock
     */
    public void update(Vector3fc look, Vector3dc player, Vector3dc watcher, float dt) {
        try (Scratch s = Scratch.open()) {
            MindsAbi.sbg_habits_watch(habits, s.floats(look.x(), look.y(), look.z()), s.point(player), s.point(watcher), dt);
        }
    }

    /** How fast the player has been turning lately, in degrees per second. */
    public float franticness() {
        return sbg_habits.get_turning(habits);
    }

    /** Seconds the player has kept their back to the watcher; 0 while facing it. */
    public float backTurnedSeconds() {
        return sbg_habits.get_turned_away(habits);
    }

    /** Whether the player has been moving rather than standing and scanning. */
    public boolean isMoving() {
        return MindsAbi.sbg_habits_moving(habits) != 0;
    }

    /**
     * Where the player will be {@code seconds} from now if they keep going as they have been:
     * {@code player} carried along their recent average velocity. Standing still, that is where
     * they are.
     */
    public Vector3d predict(Vector3dc player, float seconds, Vector3d out) {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(24);
            MindsAbi.sbg_habits_predict(habits, s.point(player), seconds, at);
            return out.set(at.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), at.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), at.getAtIndex(ValueLayout.JAVA_DOUBLE, 2));
        }
    }

    /** Forgets everything, as when the stalker picks a new victim. */
    public void reset() {
        habits.fill((byte) 0);
    }
}
