package com.stonebreak.world.weather;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** The ground the clouds are cut off by. */
class TerrainReliefTest {

    @Test
    void heightsAreBilinearBetweenCellCentresAndZeroWhereUnknown() throws Exception {
        try (TerrainRelief relief = new TerrainRelief((x0, z0, count, stride, out) -> {
            for (int ix = 0; ix < count; ix++)
                for (int iz = 0; iz < count; iz++)
                    out[ix * count + iz] = Math.floorDiv(x0 + ix * stride, TerrainRelief.CELL) % 2 == 0 ? 100 : 120;
        })) {
            relief.focus(10, 10);
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (relief.tile(0, 0) == null && System.nanoTime() < deadline) Thread.sleep(10);
            assertNotNull(relief.tile(0, 0), "the focus tile is fetched");
            int c = TerrainRelief.CELL;
            // Cell 2 holds 100, cell 3 holds 120; centres at 2.5 and 3.5 cells.
            assertEquals(100f, relief.height(2.5 * c, 2.5 * c), 1e-3f);
            assertEquals(110f, relief.height(3.0 * c, 2.5 * c), 1e-3f);
            assertEquals(0f, relief.height(1e7, 1e7));
        }
    }
}
