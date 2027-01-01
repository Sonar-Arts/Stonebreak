package com.stonebreak.world.weather;

import com.stonebreak.abi.WeatherAbi;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The stratocumulus cells that rain, shadows and the drawn cloud all read: they repeat without
 * a seam, change smoothly, and are the size they should be.
 */
class CloudCellsTest {

    @Test
    void theTileDividesTheCloudMapsPeriod() {
        // Otherwise the cells would jump whenever the cloud offset wraps.
        assertEquals(0, WeatherMap.PERIOD_BLOCKS % CloudCells.TILE_BLOCKS);
    }

    @Test
    void cellsRepeatWithoutASeam() {
        for (int i = -40; i < 40; i++) {
            double x = i * 61.7, z = i * -23.9;
            assertEquals(CloudCells.sample(x, z), CloudCells.sample(x + CloudCells.TILE_BLOCKS, z), 1e-4f);
            assertEquals(CloudCells.sample(x, z), CloudCells.sample(x, z - 3.0 * CloudCells.TILE_BLOCKS), 1e-4f);
        }
        for (double z = 0.5; z < CloudCells.TILE_BLOCKS; z += 11) {
            float step = Math.abs(CloudCells.sample(-0.5, z) - CloudCells.sample(0.5, z));
            assertTrue(step < 0.1f, "a step of " + step + " across the seam at " + z);
        }
    }

    @Test
    void cellsChangeSmoothlyAndUseTheWholeRange() {
        float lowest = 1f, highest = 0f, steepest = 0f;
        for (int z = 0; z < 600; z += 7) {
            float previous = CloudCells.sample(0, z);
            for (int x = 1; x < 600; x++) {
                float v = CloudCells.sample(x, z);
                steepest = Math.max(steepest, Math.abs(v - previous));
                lowest = Math.min(lowest, v);
                highest = Math.max(highest, v);
                previous = v;
            }
        }
        assertTrue(lowest < 0.05f && highest > 0.95f, lowest + " to " + highest);
        assertTrue(steepest < 0.1f, "cells jump by " + steepest + " between blocks");
    }

    @Test
    void cellsAreTheRightSize() {
        float blocks = CloudCells.TILE_BLOCKS / (float) WeatherAbi.SBG_CLOUD_CELLS_ACROSS;
        assertTrue(blocks >= 24f && blocks <= 48f, "cells are " + blocks);
        // One heart per cell: count the texels no neighbour is above.
        byte[] t = CloudCells.texels();
        int n = CloudCells.SIZE, hearts = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int v = t[j * n + i] & 0xFF;
                boolean peak = v > 128;
                for (int dj = -3; dj <= 3 && peak; dj++) {
                    for (int di = -3; di <= 3 && peak; di++) {
                        int w = t[Math.floorMod(j + dj, n) * n + Math.floorMod(i + di, n)] & 0xFF;
                        // Ties (a flat, clipped heart) count once, at its first texel.
                        if (w > v || (w == v && (dj < 0 || (dj == 0 && di < 0)))) peak = false;
                    }
                }
                if (peak) hearts++;
            }
        }
        int cells = WeatherAbi.SBG_CLOUD_CELLS_ACROSS * WeatherAbi.SBG_CLOUD_CELLS_ACROSS;
        assertTrue(hearts > 0.7 * cells && hearts < 1.4 * cells, hearts + " hearts for " + cells + " cells");
    }
}
