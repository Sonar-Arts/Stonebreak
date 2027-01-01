package com.stonebreak.mobs.entities.ai.nav;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.mobs.entities.EntityCollision;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import org.joml.Vector3dc;

/**
 * A flyer's body while it is off the ground: its velocity integrated without gravity, and what it ran
 * into on the way ({@code sbg_entity_glide}; the contacts are in the entity). It stays a solid body, so it slides along terrain instead of
 * passing through it.
 */
public final class AirborneMotion {

    private final LivingEntity flyer;

    public AirborneMotion(LivingEntity flyer) {
        this.flyer = flyer;
    }

    /** One tick of flight. */
    public void move(float deltaTime) {
        EntityHost.check(MindsAbi.sbg_entity_glide(flyer.handle(), deltaTime));
    }

    /** Forgets the last contact: the flyer is on the ground, or starts a new manoeuvre. */
    public void clearContacts() {
        flyer.setBlocked(false, false);
    }

    /** Whether a solid stopped the horizontal part of the last move. */
    public boolean blockedHorizontally() {
        return flyer.isBlockedAcross();
    }

    /** Whether the ground or a ceiling stopped the vertical part of the last move. */
    public boolean blockedVertically() {
        return flyer.isBlockedUpOrDown();
    }

    /** Whether the flyer's body would touch nothing solid at {@code position}. */
    public boolean fits(Vector3dc position) {
        return !EntityCollision.checkWorldCollision(flyer, position);
    }
}
