package com.stonebreak.player.combat.arcanist;

/** A countdown shared by every spell slot: one runic cast at a time. */
public final class CastCooldown {

    private final float seconds;
    private float remaining;

    public CastCooldown(float seconds) {
        this.seconds = seconds;
    }

    public void start() {
        remaining = seconds;
    }

    public void tick(float deltaTime) {
        remaining = Math.max(0f, remaining - deltaTime);
    }

    public boolean active() {
        return remaining > 0f;
    }

    public float remaining() {
        return remaining;
    }

    public void reset() {
        remaining = 0f;
    }
}
