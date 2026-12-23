package com.stonebreak.mobs.entities.ai.nav;

import com.stonebreak.mobs.entities.EntityCollision;
import com.stonebreak.mobs.entities.LivingEntity;
import org.joml.Vector3dc;

/**
 * A flyer's body while it is off the ground: its velocity integrated without gravity, and what it ran
 * into on the way. It stays a solid body, so it slides along terrain instead of passing through it.
 */
public final class AirborneMotion {

    /** Light per-tick damping of the velocity; there is no gravity in flight to settle it. */
    private static final float AIR_DAMPING = 0.99f;

    private final LivingEntity flyer;
    private final EntityCollision collision;
    private boolean blockedHorizontally;
    private boolean blockedVertically;

    public AirborneMotion(LivingEntity flyer) {
        this.flyer = flyer;
        this.collision = new EntityCollision(flyer.getWorld());
    }

    /** One tick of flight. */
    public void move(float deltaTime) {
        boolean[] blocked = collision.moveAirborneWithCollision(flyer, deltaTime);
        blockedHorizontally = blocked[0];
        blockedVertically = blocked[1];
        flyer.setVelocity(flyer.getVelocity().mul(AIR_DAMPING));
    }

    /** Forgets the last contact: the flyer is on the ground, or starts a new manoeuvre. */
    public void clearContacts() {
        blockedHorizontally = false;
        blockedVertically = false;
    }

    /** Whether a solid stopped the horizontal part of the last move. */
    public boolean blockedHorizontally() {
        return blockedHorizontally;
    }

    /** Whether the ground or a ceiling stopped the vertical part of the last move. */
    public boolean blockedVertically() {
        return blockedVertically;
    }

    /** Whether the flyer's body would touch nothing solid at {@code position}. */
    public boolean fits(Vector3dc position) {
        return !collision.checkWorldCollision(flyer, position);
    }
}
