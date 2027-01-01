package com.stonebreak.player.sleep;

import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_night;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Notices when this player slept through the night: asleep in a bed, then awake on a later world
 * day. The server wakes sleepers in the same tick it moves the clock to morning, and the two
 * messages may arrive in either order, so after getting up the new day has a short grace period to
 * arrive. Getting up before morning (moved, hurt, used the bed again) grants nothing.
 */
public final class NightRestWatcher {

    /** Seconds after getting up within which the morning's clock jump may still arrive. */
    static final float GRACE_SECONDS = PlayerAbi.SBG_NIGHT_GRACE_SECONDS;

    private final MemorySegment night = Arena.ofAuto().allocate(sbg_night.BYTES, 8);

    /**
     * Once per tick.
     *
     * @return true exactly once, on the tick a slept-through night is noticed
     */
    public boolean update(boolean asleep, long today, float deltaTime) {
        return PlayerAbi.sbg_night_step(night, asleep ? 1 : 0, today, deltaTime) != 0;
    }
}
