package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;

/**
 * The single mapping between the shared {@link MobBehaviorState} vocabulary and the SBE animation
 * clip names authored in mob {@code .sbe} files.
 *
 * <p>Most mobs share one clip-naming convention ({@code Idle}, {@code Walking}, {@code Grazing},
 * {@code Wingflap}, and the combat set {@code Stab}, {@code Smash}, {@code DrawBow},
 * {@code ReleaseBow}, plus the Vestige's {@code Float}, {@code PeekLean}, {@code JerkBack},
 * {@code Woosh}, {@code Cast}, {@code Scratch} and {@code Dissolve}); the goose's asset was authored in lowercase with a {@code flying} clip instead
 * of the ground-only set. Names are matched exactly — {@link EntityAsset#clipFor(String)} is
 * case-sensitive — so the per-asset difference lives here rather than in a second mapping class
 * beside the mob it belongs to.
 *
 * <p>A mob whose asset has no clip for a state simply renders its rest pose.
 */
public final class MobStateMapping {

    private MobStateMapping() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** By type and state; what libstonebreak says ({@code sbg_mob_clip}) is asked once. */
    private static final String[][] CLIPS = new String[EntityType.values().length][MobBehaviorState.values().length];

    static {
        for (EntityType type : EntityType.values()) {
            for (MobBehaviorState state : MobBehaviorState.values()) {
                CLIPS[type.ordinal()][state.ordinal()] = NativeApi.text(FiguresAbi.sbg_mob_clip(type.ordinal(), state.ordinal())).intern();
            }
        }
    }

    /** SBE animation-state name for a behaviour state on a given mob. */
    public static String sbeState(EntityType type, MobBehaviorState behaviorState) {
        return CLIPS[type.ordinal()][behaviorState.ordinal()];
    }

    /**
     * Inverse of {@link #sbeState}: the behaviour state for a replicated SBE clip name. States that
     * share a clip collapse onto one representative, which is all a client shadow needs — it
     * animates the state, it does not act on it. Unknown or null names fall back to {@code IDLE}.
     */
    public static MobBehaviorState behaviorState(EntityType type, String sbeState) {
        try (Scratch s = Scratch.open()) {
            return STATES[FiguresAbi.sbg_mob_behaviour(type.ordinal(), s.of(sbeState))];
        }
    }

    private static final MobBehaviorState[] STATES = MobBehaviorState.values();
}
