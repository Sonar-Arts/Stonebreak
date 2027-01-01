package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.ai.perception.*;

import com.stonebreak.world.World;
import com.stonebreak.world.lighting.SkyProbe;
import org.joml.Vector3dc;

/**
 * How lit a spot is, 0 (pitch dark) to 1 (full daylight), for vision-based detection (#321).
 */
@FunctionalInterface
public interface FrozenLightProbe {

    /** Light reaching anything under a roof, cave ceiling or canopy. */
    float COVERED_LIGHT = 0.1f;

    float lightAt(World world, Vector3dc position);

    /** Everything fully lit, for tests and worlds with no sky. */
    FrozenLightProbe FULL = (world, position) -> 1f;

    /**
     * Sky light only: the world's daylight where the column above is open, {@link #COVERED_LIGHT}
     * under cover. Torches and other block lights are not counted yet — the voxel world keeps no
     * light levels the server could read cheaply — so a lit torch does not reveal a player.
     */
    FrozenLightProbe SKY = (world, position) -> {
        if (world == null) {
            return 1f;
        }
        boolean covered = SkyProbe.covered(world, position.x(), position.y() + 1, position.z());
        return covered ? Math.min(COVERED_LIGHT, world.getDaylight()) : world.getDaylight();
    };
}
