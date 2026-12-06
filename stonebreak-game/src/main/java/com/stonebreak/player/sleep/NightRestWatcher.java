package com.stonebreak.player.sleep;

/**
 * Notices when this player slept through the night: asleep in a bed, then awake on a later world
 * day. The server wakes sleepers in the same tick it moves the clock to morning, and the two
 * messages may arrive in either order, so after getting up the new day has a short grace period to
 * arrive. Getting up before morning (moved, hurt, used the bed again) grants nothing.
 */
public final class NightRestWatcher {

    /** Seconds after getting up within which the morning's clock jump may still arrive. */
    static final float GRACE_SECONDS = 3f;

    private long dayAtLieDown = -1;
    private float sinceWake = -1f;

    /**
     * Once per tick.
     *
     * @return true exactly once, on the tick a slept-through night is noticed
     */
    public boolean update(boolean asleep, long today, float deltaTime) {
        if (asleep) {
            if (dayAtLieDown < 0) dayAtLieDown = today;
            sinceWake = -1f;
            return false;
        }
        if (dayAtLieDown < 0) return false;
        sinceWake = sinceWake < 0f ? 0f : sinceWake + deltaTime;
        if (today > dayAtLieDown) {
            forget();
            return true;
        }
        if (sinceWake > GRACE_SECONDS) forget();
        return false;
    }

    private void forget() {
        dayAtLieDown = -1;
        sinceWake = -1f;
    }
}
