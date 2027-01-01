package com.stonebreak.world.weather;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenWeatherSurface;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where rain lands, in C++ against the Java it was. */
class WeatherSurfaceParityTest {

    @Test
    void groundCoverAndSnow() {
        World world = World.createDetached(new WorldConfiguration(), 3L);
        BlockType[] tops = {BlockType.STONE, BlockType.SNOW, BlockType.SNOWY_DIRT, BlockType.ICE, BlockType.WATER, BlockType.GRASS};
        Random random = new Random(1);
        for (int i = 0; i < 3000; i++) {
            int y = i % 50 == 0 ? WorldConfiguration.MIN_Y : i % 50 == 1 ? WorldConfiguration.MAX_Y - 1 : random.nextInt(-60, 120);
            world.setBlockAt(random.nextInt(-20, 20), y, random.nextInt(-20, 20), tops[random.nextInt(tops.length)]);
        }
        int snow = 0, covered = 0;
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4000; i++) {
                double x = random.nextDouble(-26, 26), z = random.nextDouble(-26, 26), y = i % 400 == 0 ? Double.NaN : random.nextDouble(-400, 650);
                long bx = (long) Math.floor(x), bz = (long) Math.floor(z);
                assertEquals(FrozenWeatherSurface.groundY(world, bx, bz), WeatherSurface.groundY(world, bx, bz));
                assertEquals(FrozenWeatherSurface.estimatedGroundY(world, bx, bz), WeatherSurface.estimatedGroundY(world, bx, bz));
                assertEquals(FrozenWeatherSurface.coverAbove(world, bx, bz, y), WeatherSurface.coverAbove(world, bx, bz, y));
                double around = FrozenWeatherSurface.coverAround(world, x, y, z);
                assertEquals(around, WeatherSurface.coverAround(world, x, y, z));
                boolean snows = FrozenWeatherSurface.isSnow(world, bx, bz);
                assertEquals(snows, WeatherSurface.isSnow(world, bx, bz));
                if (snows) snow++;
                if (around > 0) covered++;
            }
            if (round == 0) world.cleanup(); // and all of it again over a closed world
        }
        assertTrue(snow > 300 && covered > 500, snow + " snowy, " + covered + " covered");
    }
}
