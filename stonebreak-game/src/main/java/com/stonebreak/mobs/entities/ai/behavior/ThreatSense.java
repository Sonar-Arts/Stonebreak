package com.stonebreak.mobs.entities.ai.behavior;

import com.stonebreak.mobs.entities.EntityType;
import org.joml.Vector3d;

/**
 * A mob's sense of nearby non-player threats — a sheep noticing a goblin. Players have their own
 * path ({@link AiContext#nearestPlayer}); this is everything else a mob is afraid of.
 */
public interface ThreatSense {

    /**
     * The nearest threat within {@code range} of the mob, written to {@code out}.
     *
     * @return {@code out}, or {@code null} when nothing threatening is that close
     */
    Vector3d nearest(AiContext context, float range, Vector3d out);

    /** Afraid of nothing but players. */
    ThreatSense NONE = (context, range, out) -> null;

    /**
     * Afraid of the given entity types ({@code sbg_mind_threat}): it looks for them a few times a second, not every tick, and between two looks it
     * follows the one it last saw, live. A mob's mind keeps what it saw, so a mob has one of these.
     *
     * @param scanRadius how far it looks; ranges asked of it beyond this see nothing further
     */
    static ThreatSense ofTypes(float scanRadius, EntityType first, EntityType... rest) {
        int types = 1 << first.ordinal();
        for (EntityType type : rest) types |= 1 << type.ordinal();
        return new ByType(scanRadius, types);
    }

    record ByType(float scanRadius, int types) implements ThreatSense {
        @Override
        public Vector3d nearest(AiContext context, float range, Vector3d out) {
            return context.threat(types, scanRadius, range, out);
        }
    }
}
