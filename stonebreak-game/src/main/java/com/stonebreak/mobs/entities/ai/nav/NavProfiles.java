package com.stonebreak.mobs.entities.ai.nav;

import com.openmason.engine.nav.GroundProfile;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_walk;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityCollision;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;

import java.lang.foreign.MemorySegment;

/**
 * Derives a mob's {@link GroundProfile} from the physical facts it already carries ({@code sbg_entity_walk}), so a new mob
 * navigates correctly the moment it has dimensions and a jump — no per-mob navigation tuning, and
 * no second set of numbers to keep in sync with physics.
 */
public final class NavProfiles {

    /** The step a body climbs without a jump, unless the mob steps higher. */
    public static final float MAX_STEP_UP = EntityCollision.MOB_STEP;

    private NavProfiles() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** The navigation profile for one mob, derived from its dimensions, jump and swimming ability. */
    public static GroundProfile forEntity(LivingEntity entity) {
        try (Scratch s = Scratch.open()) {
            MemorySegment w = s.bytes(sbg_walk.BYTES);
            EntityHost.check(MindsAbi.sbg_entity_walk(entity.handle(), entity.canSwim() ? 1 : 0, w));
            return new GroundProfile(sbg_walk.get_height(w), sbg_walk.get_around(w), sbg_walk.get_step(w), sbg_walk.get_climb(w), sbg_walk.get_climb_out(w),
                sbg_walk.get_fall(w), sbg_walk.get_swims(w) != 0, sbg_walk.get_wade_cost(w), sbg_walk.get_swim_cost(w), sbg_walk.get_step_cost(w),
                sbg_walk.get_jump_cost(w), sbg_walk.get_fall_cost(w));
        }
    }

    /** As {@code sbg_walk}. */
    static MemorySegment write(Scratch s, GroundProfile p) {
        MemorySegment w = s.bytes(sbg_walk.BYTES);
        write(w, p);
        return w;
    }

    static void write(MemorySegment w, GroundProfile p) {
        sbg_walk.set_height(w, p.height());
        sbg_walk.set_around(w, p.columnRadius());
        sbg_walk.set_step(w, p.maxStepUp());
        sbg_walk.set_climb(w, p.maxClimb());
        sbg_walk.set_climb_out(w, p.waterEscapeClimb());
        sbg_walk.set_fall(w, p.maxFall());
        sbg_walk.set_swims(w, p.canSwim() ? 1 : 0);
        sbg_walk.set_wade_cost(w, p.wadeCostMultiplier());
        sbg_walk.set_swim_cost(w, p.swimCostMultiplier());
        sbg_walk.set_step_cost(w, p.stepCost());
        sbg_walk.set_jump_cost(w, p.jumpCost());
        sbg_walk.set_fall_cost(w, p.fallCostPerBlock());
    }
}
