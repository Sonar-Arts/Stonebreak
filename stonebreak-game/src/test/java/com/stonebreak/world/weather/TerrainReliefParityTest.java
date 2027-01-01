package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_column;
import com.stonebreak.frozen.FrozenCloudColumn;
import com.stonebreak.frozen.FrozenCloudType;
import com.stonebreak.frozen.FrozenNoiseGenerator;
import com.stonebreak.frozen.FrozenTerrainFlow;
import com.stonebreak.frozen.FrozenTerrainRelief;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ground under the clouds in C++ against the Java it was, to the last bit. */
class TerrainReliefParityTest {

    /** Mountains, valleys and plains, in whole blocks as terrain has them, by global cell. */
    static float mountains(FrozenNoiseGenerator noise, long ci, long cj) {
        float broad = noise.noise(ci / 90f, cj / 90f), fine = noise.noise(ci / 9f + 40f, cj / 9f);
        return Math.round(90 + 260 * Math.max(0f, broad) + 60 * fine);
    }

    @Test
    void aTileFromItsHeights() {
        Random random = new Random(1);
        int side = FrozenTerrainRelief.TILE_CELLS + 2 * FrozenTerrainRelief.MARGIN;
        assertEquals(FrozenTerrainRelief.MARGIN, WeatherAbi.SBG_RELIEF_MARGIN);
        int size = FrozenTerrainRelief.CHANNELS * FrozenTerrainRelief.TILE_CELLS * FrozenTerrainRelief.TILE_CELLS, steered = 0, piled = 0;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment heights = arena.allocate(4L * side * side, 4), out = arena.allocate(4L * size, 4);
            for (int i = 0; i < 12; i++) {
                FrozenNoiseGenerator noise = new FrozenNoiseGenerator(i, 3, 0.5, 2.0);
                int tx = random.nextInt(-5000, 5000), tz = random.nextInt(-5000, 5000), kind = i;
                FrozenTerrainRelief.CellHeights ground = (ci, cj) -> switch (kind) {
                    case 0 -> 70f;
                    case 1 -> (float) ((ci * 31 + cj * 17) % 300);     // broken land, which the easing has to calm
                    case 2 -> ci % 64 == 30 && cj % 64 == 34 ? 900f : 0f; // one needle
                    default -> mountains(noise, ci, cj);
                };
                for (int k = 0; k < side * side; k++) {
                    heights.setAtIndex(ValueLayout.JAVA_FLOAT, k, ground.at((long) tx * 64 - FrozenTerrainRelief.MARGIN + k % side,
                            (long) tz * 64 - FrozenTerrainRelief.MARGIN + k / side));
                }
                GameLibrary.check(WeatherAbi.sbg_relief_derive(heights, out));
                float[] then = FrozenTerrainRelief.derive(tx, tz, ground).data();
                assertArrayEquals(then, out.toArray(ValueLayout.JAVA_FLOAT), "terrain " + i);
                for (int k = 0; k < 4096; k++) {
                    if (then[FrozenTerrainRelief.STEER * 4096 + k] > 0.05f) steered++;
                    if (then[FrozenTerrainRelief.PILEUP * 4096 + k] > 0.05f) piled++;
                }
            }
        }
        assertTrue(steered > 2000 && piled > 1000, steered + " cells steer, " + piled + " pile up");
    }

    @Test
    void whatTheGroundDoesToACloud() {
        Random random = new Random(2);
        int moved = 0, cut = 0, gone = 0;
        for (int i = 0; i < 300_000; i++) {
            FrozenTerrainRelief.Sample r = new FrozenTerrainRelief.Sample(random.nextFloat(0f, 320f), random.nextFloat(0f, 320f), 0f, 0f, random.nextFloat(),
                    random.nextFloat(-96f, 96f), random.nextFloat(-96f, 96f), i % 4 == 0 ? 0f : random.nextFloat());
            float mass = random.nextFloat(-0.1f, 1.1f), y = random.nextFloat(0f, 320f);
            FrozenTerrainFlow.Flow then = FrozenTerrainFlow.around(r, mass);
            int base = random.nextInt(38, 60) * 4, top = base + random.nextInt(1, 30) * 4;
            FrozenCloudColumn cloud = new FrozenCloudColumn(i % 9 == 0 ? 0f : random.nextFloat(), FrozenCloudType.NIMBOSTRATUS, base, top, 0.5f, 0.7f);
            try (Scratch s = Scratch.open()) {
                MemorySegment ground = s.floats(r.height(), r.smooth(), r.gradX(), r.gradZ(), r.pileup(), r.shiftX(), r.shiftZ(), r.steer()), out = s.bytes(12);
                GameLibrary.check(WeatherAbi.sbg_flow_around(ground, mass, out));
                assertEquals(then, new FrozenTerrainFlow.Flow(out.getAtIndex(ValueLayout.JAVA_FLOAT, 0), out.getAtIndex(ValueLayout.JAVA_FLOAT, 1),
                        out.getAtIndex(ValueLayout.JAVA_FLOAT, 2)));
                assertEquals(FrozenTerrainFlow.clip(r, y), WeatherAbi.sbg_flow_clip(r.height(), y));

                MemorySegment column = s.bytes(sbg_cloud_column.BYTES), left = s.bytes(sbg_cloud_column.BYTES);
                sbg_cloud_column.set_density(column, cloud.density());
                sbg_cloud_column.set_type(column, cloud.type().ordinal());
                sbg_cloud_column.set_base_y(column, base);
                sbg_cloud_column.set_top_y(column, top);
                sbg_cloud_column.set_build(column, 0.5f);
                sbg_cloud_column.set_wet(column, 0.7f);
                GameLibrary.check(WeatherAbi.sbg_flow_above_ground(column, r.height(), left));
                FrozenCloudColumn rest = FrozenTerrainFlow.aboveGround(cloud, r.height());
                int type = sbg_cloud_column.get_type(left);
                assertEquals(rest, new FrozenCloudColumn(sbg_cloud_column.get_density(left), type < 0 ? null : FrozenCloudType.values()[type],
                        sbg_cloud_column.get_base_y(left), sbg_cloud_column.get_top_y(left), sbg_cloud_column.get_build(left), sbg_cloud_column.get_wet(left)));
                if (!then.equals(FrozenTerrainFlow.Flow.NONE)) moved++;
                if (rest == FrozenCloudColumn.CLEAR) gone++;
                else if (rest != cloud) cut++;
            }
        }
        assertTrue(moved > 50_000 && cut > 20_000 && gone > 20_000, moved + " moved, " + cut + " cut, " + gone + " gone");
    }
}
