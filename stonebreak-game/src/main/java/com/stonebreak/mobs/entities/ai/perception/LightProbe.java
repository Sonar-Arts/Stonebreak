package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.world.World;
import org.joml.Vector3dc;

/**
 * How lit a spot is, 0 (pitch dark) to 1 (full daylight), for vision-based detection (#321). In a world libstonebreak knows it by itself
 * ({@code sbg_around_light}: daylight, and little of it under cover; torches do not count); this is for tests.
 */
@FunctionalInterface
public interface LightProbe {

    float lightAt(World world, Vector3dc position);

    /** Everything fully lit. */
    LightProbe FULL = (world, position) -> 1f;
}
