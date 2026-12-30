package com.stonebreak.world.lighting;

import com.stonebreak.world.World;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SkyProbeTest {

    private static World withSurface(long x, long z, long y) {
        World world = Mockito.mock(World.class);
        Mockito.when(world.surfaceY(x, z)).thenReturn(y);
        return world;
    }

    @Test
    void openSkyLightsFullyAndCoverHalvesIt() {
        World world = withSurface(-3, 7, 64);
        assertEquals(1f, SkyProbe.at(world, -2.5, 64.0, 7.9));
        assertEquals(0.5f, SkyProbe.at(world, -2.5, 63.99, 7.9));
        assertEquals(1f, SkyProbe.at(null, 0, -100, 0));
    }

    /** The world goes down to -384: a cave under a surface below zero is as dark as any other. */
    @Test
    void aSurfaceBelowZeroCovers() {
        World world = withSurface(0, 0, -20);
        assertEquals(1f, SkyProbe.at(world, 0.5, -20, 0.5));
        assertEquals(0.5f, SkyProbe.at(world, 0.5, -30, 0.5));
    }

    @Test
    void farOutThePointStaysInItsOwnColumn() {
        long x = (1L << 40) + 5;
        World world = withSurface(x, 0, 10);
        assertEquals(0.5f, SkyProbe.at(world, x + 0.9, 9, 0.5));
    }
}
