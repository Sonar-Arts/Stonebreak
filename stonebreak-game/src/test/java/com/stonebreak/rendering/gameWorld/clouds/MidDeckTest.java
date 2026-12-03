package com.stonebreak.rendering.gameWorld.clouds;

import com.stonebreak.world.weather.CloudField;
import com.stonebreak.world.weather.CloudType;
import com.stonebreak.world.weather.MidDeck;
import com.stonebreak.world.weather.WeatherMap;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mid deck hangs in clear air between the low clouds and the cirrus, keeps the sun after
 * the low clouds have lost it, and is laid out in patterns that survive the cloud offset's wrap.
 */
class MidDeckTest {

    private static Vector3f light(float elevationDegrees, float y) {
        float sunY = (float) Math.sin(Math.toRadians(elevationDegrees));
        return CloudSunlight.sunColor(sunY, CloudSunlight.virtualAltitude(y), CloudSunlight.TAU, new Vector3f());
    }

    @Test
    void theDeckHangsClearOfTheOtherLayers() {
        assertTrue(MidDeck.BOTTOM_Y > CloudType.slabTop(), "clear air between the low clouds and the deck");
        assertTrue(MidDeck.TOP_Y > MidDeck.BOTTOM_Y);
        assertTrue(MidDeck.TOP_Y < CloudSunlight.CIRRUS_Y, "the cirrus hangs above it");
        assertTrue(MidDeck.MIN_THICKNESS < MidDeck.TOP_Y - MidDeck.BOTTOM_Y);
    }

    @Test
    void theDeckIsLitAsMidLevelCloud() {
        assertEquals(4880f, CloudSunlight.virtualAltitude(MidDeck.BOTTOM_Y), 20f);
        assertEquals(5470f, CloudSunlight.virtualAltitude(MidDeck.TOP_Y), 20f);
    }

    @Test
    void theDeckKeepsTheSunAfterTheLowCloudsLoseIt() {
        Vector3f underside = light(-2f, MidDeck.BOTTOM_Y);
        assertEquals(0f, light(-2f, CloudType.CUMULUS.baseY).length(), 1e-6f, "the cumulus base is dark");
        assertTrue(underside.x > 0.05f, "the deck is still lit: " + underside);
        assertTrue(underside.x > 2f * underside.y && underside.y > underside.z, "in red: " + underside);
        assertEquals(0f, light(-4f, MidDeck.TOP_Y).length(), 1e-6f, "and dark by -4 degrees");
    }

    @Test
    void virgaStaysInTheGapAboveTheLowClouds() {
        // Below the slab's top the march's front-to-back order would break down.
        assertTrue(MidDeck.VIRGA_BOTTOM_Y >= CloudType.slabTop(), "trails reach down to " + MidDeck.VIRGA_BOTTOM_Y);
        assertTrue(MidDeck.VIRGA_BOTTOM_Y < MidDeck.BOTTOM_Y);
        assertTrue(MidDeck.VIRGA_MIN_LENGTH > 0f && MidDeck.VIRGA_MIN_LENGTH < MidDeck.VIRGA_MAX_LENGTH);
    }

    @Test
    void virgaNeverFormsWhereItRains() {
        float gone = CloudType.NIMBOSTRATUS_MIN_WETNESS;
        assertTrue(MidDeck.VIRGA_MIN_WETNESS > CloudType.STRATUS_MAX_WETNESS, "only in moist air");
        assertTrue(MidDeck.VIRGA_RAIN_MARGIN > 0f, "it fades out short of rain");
        assertTrue(MidDeck.VIRGA_MIN_WETNESS < gone - MidDeck.VIRGA_RAIN_MARGIN, "with moisture left to form in");
    }

    @Test
    void virgaIsThinnerThanTheDeckAndBrighter() {
        assertTrue(MidDeck.VIRGA_SIGMA < MidDeck.ALTOSTRATUS_SIGMA);
        assertTrue(MidDeck.VIRGA_ALBEDO > MidDeck.ALBEDO && MidDeck.VIRGA_ALBEDO <= 1f, "ice: pale, not grey");
    }

    @Test
    void everyPatternTilesOverTheMapPeriod() {
        // The wind frame turns a wrap of the offset into whole wraps, so its tiles obey the same rule.
        for (float tile : new float[]{MidDeck.COVER_TILE, MidDeck.PATCH_TILE, MidDeck.CELL_TILE, MidDeck.ROLL_TILE,
                MidDeck.SLICE_TILE_ALONG, MidDeck.SLICE_TILE_ACROSS}) {
            assertEquals(0f, CloudUniforms.MAP_PERIOD_BLOCKS % tile, 0f, "tile " + tile);
        }
    }

    @Test
    void theWindFrameFollowsTheWind() {
        assertEquals(CloudField.windDirX(), MidDeck.WIND_AXIS_X / MidDeck.windFrameScale(), 1e-6f);
        assertEquals(CloudField.windDirZ(), MidDeck.WIND_AXIS_Z / MidDeck.windFrameScale(), 1e-6f);
    }

    @Test
    void cloudletsAreThirtyToSixtyBlocksAcross() {
        float cell = MidDeck.CELL_TILE / MidDeck.windFrameScale() / 4f; // the detail noise has 4 cells to a tile
        assertTrue(cell >= 30f && cell <= 60f, "cells are " + cell + " blocks across");
    }

    @Test
    void theDeckEndsInsideTheWeatherMap() {
        // Past half the weather map's period, a texel would be the weather on the other side of the camera.
        assertTrue(MidDeck.FADE_END + WeatherMap.TEXEL_BLOCKS < WeatherMap.PERIOD_BLOCKS / 2f);
    }
}
