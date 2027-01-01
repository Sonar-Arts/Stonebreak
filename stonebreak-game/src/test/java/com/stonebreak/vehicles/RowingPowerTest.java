package com.stonebreak.vehicles;

import com.stonebreak.abi.VehiclesAbi;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rower's STR → thrust curve. */
class RowingPowerTest {

    @Test
    void averageStrengthRowsAtBasePower() {
        assertEquals(1f, VehiclesAbi.sbg_boat_power(10), 1e-6f);
    }

    @Test
    void strongerRowersPullHarder() {
        assertTrue(VehiclesAbi.sbg_boat_power(16) > VehiclesAbi.sbg_boat_power(12));
        assertEquals(1.5f, VehiclesAbi.sbg_boat_power(20), 1e-6f);
        assertEquals(0.75f, VehiclesAbi.sbg_boat_power(5), 1e-6f);
    }

    @Test
    void powerIsCappedAndNeverStalls() {
        assertEquals(0.55f, VehiclesAbi.sbg_boat_power(1), 1e-6f);
        assertEquals(VehiclesAbi.SBG_BOAT_MOST_POWER, VehiclesAbi.sbg_boat_power(99), 1e-6f);
    }
}
