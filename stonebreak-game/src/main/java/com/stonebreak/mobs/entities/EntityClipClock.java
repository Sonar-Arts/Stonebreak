package com.stonebreak.mobs.entities;

import com.openmason.engine.entity.ClipState;
import com.stonebreak.abi.LivingAbi.sbg_entity_state;

import java.lang.foreign.MemorySegment;

/**
 * A creature's animation clock, in its values ({@code sbg_entity_state}): which clip it plays (a {@code MobBehaviorState}), since when, and how long
 * it has lived. A clip that plays once is shown at the first time, one that repeats at the second.
 */
public final class EntityClipClock {

    private final MemorySegment state;

    EntityClipClock(MemorySegment state) {
        this.state = state;
    }

    /** Plays {@code clip}; another than before begins at 0. */
    public void setClip(int clip, boolean oneShot) {
        if (clip != sbg_entity_state.get_clip(state)) {
            sbg_entity_state.set_clip(state, clip);
            sbg_entity_state.set_clip_state_time(state, 0.0f);
        }
        sbg_entity_state.set_clip_once(state, oneShot ? 1 : 0);
    }

    public void advance(float dtTotal, float dtState) {
        sbg_entity_state.set_clip_total_time(state, sbg_entity_state.get_clip_total_time(state) + dtTotal);
        sbg_entity_state.set_clip_state_time(state, stateTime() + dtState);
    }

    /** The time to show the clip at. */
    public float clipTime() {
        return sbg_entity_state.get_clip_once(state) != 0 ? stateTime() : sbg_entity_state.get_clip_total_time(state);
    }

    /** Which one it plays; -1 before the first. */
    public int clip() {
        return sbg_entity_state.get_clip(state);
    }

    /** Seconds since the clip changed. */
    public float stateTime() {
        return sbg_entity_state.get_clip_state_time(state);
    }

    public ClipState snapshot() {
        return new ClipState(sbg_entity_state.get_clip(state), sbg_entity_state.get_clip_once(state) != 0 ? ClipState.ONE_SHOT : 0, stateTime(),
            sbg_entity_state.get_clip_total_time(state));
    }
}
