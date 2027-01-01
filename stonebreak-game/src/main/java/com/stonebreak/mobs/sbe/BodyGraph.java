package com.stonebreak.mobs.sbe;

import com.openmason.engine.animgraph.AnimGraphInstance;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_body_montage;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import org.joml.Matrix4f;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/** The animation graph of one body, to look at: libstonebreak runs it ({@code sbg_body}, {@code stonebreak/figures.h}). */
public final class BodyGraph {

    private final MemorySegment body;
    private final int joints;

    public BodyGraph(MemorySegment body, int joints) {
        this.body = body;
        this.joints = joints;
    }

    /** The state a machine of the graph is in (the one it goes to, while it changes). */
    public int state(int machineNode) {
        return GameLibrary.check(FiguresAbi.sbg_body_state(body, machineNode));
    }

    public AnimGraphInstance.MontageStatus montageStatus(int slot) {
        try (Scratch s = Scratch.open()) {
            MemorySegment m = s.bytes(sbg_body_montage.BYTES);
            GameLibrary.check(FiguresAbi.sbg_body_montage_get(body, slot, m));
            return new AnimGraphInstance.MontageStatus(sbg_body_montage.get_montage(m), sbg_body_montage.get_section(m), sbg_body_montage.get_time(m),
                sbg_body_montage.get_weight(m), sbg_body_montage.get_ending(m) != 0);
        }
    }

    /** A node's influence, time and progress into {@code out}; whether the last pose needed it. */
    public boolean nodeDebug(int node, float[] out) {
        try (Scratch s = Scratch.open()) {
            MemorySegment n = s.bytes(12);
            boolean active = GameLibrary.check(FiguresAbi.sbg_body_node(body, node, n)) != 0;
            MemorySegment.copy(n, ValueLayout.JAVA_FLOAT, 0, out, 0, 3);
            return active;
        }
    }

    /** The last pose again, as {@link AnimGraphInstance#VIEW_BODY} or {@link AnimGraphInstance#VIEW_FIRST_PERSON}. */
    public JointPalette composeView(int view, Matrix4f base, JointPalette out) {
        out.ensureCapacity(joints);
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(FiguresAbi.sbg_body_view(body, view, NativeMatrices.of(s, base), out.nativeSkin(), out.nativeWorld()));
        }
        out.nativeWritten(joints);
        return out;
    }
}
