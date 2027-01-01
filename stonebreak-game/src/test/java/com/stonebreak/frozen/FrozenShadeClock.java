package com.stonebreak.frozen;


import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
final class FrozenShadeClock {

    private final float period;
    private final Map<Integer, Float> seconds = new HashMap<>();

    FrozenShadeClock(float period) {
        this.period = period;
    }

    /**
     * Runs every live player's clock now in the Shade on by {@code deltaSeconds}, stops everyone
     * else's, and returns the players whose clock came round.
     */
    List<FrozenEntitySpawner.SpawnAnchor> update(List<FrozenEntitySpawner.SpawnAnchor> anchors, float deltaSeconds,
                                           Predicate<Vector3dc> inShade) {
        Map<Integer, Float> next = new HashMap<>();
        List<FrozenEntitySpawner.SpawnAnchor> due = new ArrayList<>();
        for (FrozenEntitySpawner.SpawnAnchor anchor : anchors) {
            if (anchor.spawnsMobs() && inShade.test(anchor.position())) {
                float t = seconds(anchor.playerId()) + deltaSeconds;
                if (t >= period) {
                    t -= period;
                    due.add(anchor);
                }
                next.put(anchor.playerId(), t);
            }
        }
        seconds.clear();
        seconds.putAll(next);
        return due;
    }

    /** How far round {@code playerId}'s clock is, 0 if they aren't in the Shade. */
    float seconds(int playerId) {
        return seconds.getOrDefault(playerId, 0f);
    }
}
