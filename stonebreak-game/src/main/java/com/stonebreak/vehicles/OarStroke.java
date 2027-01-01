package com.stonebreak.vehicles;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.VehiclesAbi;
import com.stonebreak.abi.VehiclesAbi.sbg_stroke;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * How a dinghy's two oars are seen to row, driven by the replicated {@link OarInput} ({@code sbg_stroke}). Each oar runs its own stroke cycle at a rate
 * proportional to how hard it is pulling, so a gentle turn visibly rows the inner oar slower and a hard turn rows one oar only. With no input the stroke
 * fades out to the model's rest pose instead of snapping.
 */
public final class OarStroke {

    public static final String LEFT_OAR_PART = "oar_l";
    public static final String RIGHT_OAR_PART = "oar_r";

    private final MemorySegment values;

    public OarStroke() {
        this(Arena.ofAuto().allocate(sbg_stroke.BYTES, 8));
    }

    /** A boat's own. */
    OarStroke(MemorySegment values) {
        this.values = values;
    }

    public void update(OarInput input, float dt) {
        VehiclesAbi.sbg_stroke_step(values, input.left(), input.right(), dt);
    }

    /** Extra Euler degrees for {@code partName}, or null when it is not an oar or rests. */
    public Vector3f extraRotationDeg(String partName) {
        int oar = LEFT_OAR_PART.equals(partName) ? 0 : RIGHT_OAR_PART.equals(partName) ? 1 : -1;
        if (oar < 0) {
            return null;
        }
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(12);
            return VehiclesAbi.sbg_stroke_turn(values, oar, out) == 0 ? null
                : new Vector3f(out.getAtIndex(ValueLayout.JAVA_FLOAT, 0), out.getAtIndex(ValueLayout.JAVA_FLOAT, 1), out.getAtIndex(ValueLayout.JAVA_FLOAT, 2));
        }
    }

    float leftPhase() { return sbg_stroke.get_phase(values, 0); }
    float rightPhase() { return sbg_stroke.get_phase(values, 1); }
    float leftAmount() { return sbg_stroke.get_amount(values, 0); }
}
