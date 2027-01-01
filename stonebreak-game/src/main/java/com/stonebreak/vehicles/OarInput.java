package com.stonebreak.vehicles;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.VehiclesAbi;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * How hard each oar is pulling, -1..1 (negative backs water). One value drives both the boat's
 * motion and the oar animation ({@link OarStroke}), so what the rower sees is what moves the boat.
 *
 * <p>Steering is physically correct: the boat turns AWAY from the harder-pulling oar, so a right
 * turn works the left oar. Keys are on/off, so the key combo picks how hard to turn:
 * <pre>
 *   W        L 1    R 1        S        L -1    R -1
 *   W+D      L 1    R 0.5      S+D      L -0.5  R -1
 *   D        L 1    R 0        (A mirrors D)
 * </pre>
 * Backing water turns the bow the same way as pulling, so D always swings the bow right.
 */
public record OarInput(float left, float right) {

    public static final OarInput IDLE = new OarInput(0f, 0f);

    public OarInput {
        left = VehiclesAbi.sbg_oar(left);
        right = VehiclesAbi.sbg_oar(right);
    }

    public static OarInput fromKeys(boolean forward, boolean backward, boolean turnLeft, boolean turnRight) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(8);
            VehiclesAbi.sbg_oars_of_keys(keys(forward, backward, turnLeft, turnRight), out);
            return new OarInput(out.getAtIndex(ValueLayout.JAVA_FLOAT, 0), out.getAtIndex(ValueLayout.JAVA_FLOAT, 1));
        }
    }

    static int keys(boolean forward, boolean backward, boolean turnLeft, boolean turnRight) {
        return (forward ? PlayerAbi.SBG_KEY_FORWARD : 0) | (backward ? PlayerAbi.SBG_KEY_BACKWARD : 0)
            | (turnLeft ? PlayerAbi.SBG_KEY_LEFT : 0) | (turnRight ? PlayerAbi.SBG_KEY_RIGHT : 0);
    }

    public boolean isIdle() {
        return left == 0f && right == 0f;
    }

    /** Forward drive, -1..1: the mean of both strokes. */
    public float thrust() {
        return VehiclesAbi.sbg_oars_thrust(left, right);
    }

    /**
     * Turn toward the bow's right, -1..1: the left side driven forward harder than the right.
     * Holds for backing too (backing the right oar harder drives the right side astern).
     */
    public float turnRight() {
        return VehiclesAbi.sbg_oars_turn(left, right);
    }

    /** Wire form: each oar in half steps, packed into one byte per oar. */
    public byte encodeLeft() {
        return (byte) VehiclesAbi.sbg_oar_steps(left);
    }

    public byte encodeRight() {
        return (byte) VehiclesAbi.sbg_oar_steps(right);
    }

    public static OarInput decode(byte left, byte right) {
        return new OarInput(VehiclesAbi.sbg_oar_of_steps(left), VehiclesAbi.sbg_oar_of_steps(right));
    }
}
