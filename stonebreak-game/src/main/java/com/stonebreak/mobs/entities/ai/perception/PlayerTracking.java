package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_hunt;
import com.stonebreak.abi.Scratch;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * How hard one player is hunting a stalker with their eyes, and where they last saw it ({@code sbg_hunt}). A glimpse
 * raises it a little, a stare a lot; it fades once the stalker is out of sight, slowly while the
 * player keeps looking where it was (they are still searching) and faster once they give up.
 *
 * <p>Kept per stalker, like {@link LookTracker}, and fed one sample per AI tick by its owner.
 */
public final class PlayerTracking {

    private final MemorySegment hunt = Arena.ofAuto().allocate(sbg_hunt.BYTES, sbg_hunt.ALIGN);
    private final Vector3d lastSeen = new Vector3d();

    /**
     * Takes this tick's sample.
     *
     * @param inView   whether the player could see the stalker
     * @param watched  whether they are looking straight at it
     * @param stalker  where the stalker is, remembered as the last sighting while it is seen
     * @param eye      the player's eye
     * @param look     unit direction the player looks, or null when unknown
     */
    public void update(boolean inView, boolean watched, Vector3dc stalker, Vector3dc eye, Vector3fc look, float dt) {
        try (Scratch s = Scratch.open()) {
            MindsAbi.sbg_hunt_watch(hunt, inView ? 1 : 0, watched ? 1 : 0, s.point(stalker), eye == null ? MemorySegment.NULL : s.point(eye),
                look == null ? MemorySegment.NULL : s.floats(look.x(), look.y(), look.z()), dt);
        }
    }

    /** How hard they are tracking it, 0 (not at all) to 1. */
    public float level() {
        return sbg_hunt.get_level(hunt);
    }

    /** Whether they are tracking it hard enough that it should keep its distance. */
    public boolean isTracking() {
        return level() >= MindsAbi.SBG_HUNTED_AT;
    }

    /** Where they last saw it, or null if they never have. Do not retain. */
    public Vector3d lastSeen() {
        return sbg_hunt.get_seen(hunt) == 0 ? null : lastSeen.set(sbg_hunt.get_x(hunt), sbg_hunt.get_y(hunt), sbg_hunt.get_z(hunt));
    }

    /** Forgets everything, as when the stalker picks a new victim. */
    public void reset() {
        hunt.fill((byte) 0);
    }
}
