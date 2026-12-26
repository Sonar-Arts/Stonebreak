package com.stonebreak.rendering.lighting;

import com.openmason.engine.atmosphere.SkyModel;
import com.openmason.engine.atmosphere.SkyState;
import com.stonebreak.rendering.gameWorld.weather.WeatherEffects;
import com.stonebreak.world.MoonCycle;
import com.stonebreak.world.TimeOfDay;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The sky lights everything else, so nothing it lights may outshine it while
 * the sun is down. That was the bug the moon was added for: pre-dawn fog glowed
 * against a black sky above the cloud deck.
 */
class SkyLightTest {

    /** Moon phases. */
    private static final float QUARTER = 0.25f, FULL = 0.5f;

    private static SkyState at(long day, long tick) {
        return SkyLight.of(new TimeOfDay(day * TimeOfDay.TICKS_PER_DAY + tick));
    }

    /** The gold on the horizon {@code fromSun} of the way round from the sun: 0 under it, 1 opposite. */
    private static float onTheHorizon(float coverage, float fromSun) {
        float along = 1f - 2f * fromSun;
        return SkyModel.sunsetWeight(coverage, new Vector3f(along, 0f, (float) Math.sqrt(1f - along * along)),
                new Vector3f(1f, 0f, 0f));
    }

    @Test
    void fogIsNeverBrighterThanTheHorizonWithTheSunDown() {
        WeatherEffects weather = new WeatherEffects();
        for (long day = 0; day < MoonCycle.CYCLE_DAYS; day++) {
            for (long tick = 0; tick < TimeOfDay.TICKS_PER_DAY; tick += 100) {
                SkyState sky = at(day, tick);
                if (sky.daylight() > 0f) {
                    continue;
                }
                weather.updateFogColor(sky);
                float fog = SkyLight.luminance(weather.fogColor());
                float horizon = SkyLight.luminance(sky.horizon());
                assertTrue(fog <= horizon + 1e-5f,
                        "day " + day + " tick " + tick + ": fog " + fog + " > horizon " + horizon);
            }
        }
    }

    @Test
    void deepPreDawnFogIsBlueNotOrange() {
        // Before the dawn's gold has spread (it mirrors the evening's 8 PM), the blue hour.
        SkyState sky = at(MoonCycle.CYCLE_DAYS / 2, TimeOfDay.TICKS_PER_DAY - 1_950);
        WeatherEffects weather = new WeatherEffects();
        weather.updateFogColor(sky);
        assertTrue(weather.fogColor().z > weather.fogColor().x,
                "fog before sunrise takes the blue-hour zenith, got " + weather.fogColor());
    }

    @Test
    void duskIsHazierThanDawn() {
        SkyState dusk = at(2, 12_300), dawn = at(2, TimeOfDay.TICKS_PER_DAY - 300);
        assertEquals(SkyLight.AEROSOL_DUSK, dusk.aerosol(), 1e-3);
        assertEquals(SkyLight.AEROSOL_DAWN, dawn.aerosol(), 1e-3);
        assertEquals(1f, at(2, TimeOfDay.NOON).aerosol(), 0.01f, "a clear day's at noon");
        // The same sun height, a stronger afterglow in the evening's dusty air.
        assertEquals(dusk.sunDir().y, dawn.sunDir().y, 1e-4);
        assertTrue(dusk.sunGlow().x > dawn.sunGlow().x * 1.5f, dusk.sunGlow() + " vs " + dawn.sunGlow());
    }

    @Test
    void dawnMirrorsDuskInShape() {
        for (long offset = -2_400; offset <= 2_400; offset += 100) {
            SkyState dusk = at(2, 12_000 + offset);
            SkyState dawn = at(2, Math.floorMod(-offset, TimeOfDay.TICKS_PER_DAY));
            String when = "offset " + offset;
            assertEquals(dusk.sunsetCoverage(), dawn.sunsetCoverage(), 1e-3, when);
            assertEquals(dusk.sunsetColor().x, dawn.sunsetColor().x, 1e-3, when);
            assertEquals(dusk.evening(), dawn.evening(), 1e-3, when);
            assertEquals(dusk.twilightBand(), dawn.twilightBand(), 1e-3, when);
            assertEquals(dusk.sunColor().y, dawn.sunColor().y, 1e-3, when);
        }
        assertEquals(SkyLight.EVENING_CAP, at(2, 0).evening(), 1e-6, "sunrise is golden too");
    }

    @Test
    void sunlightReddensTowardTheHorizon() {
        SkyState noon = at(2, TimeOfDay.NOON);
        assertEquals(1f, noon.sunColor().x, 1e-6);
        assertEquals(1f, noon.sunColor().y, 1e-6);
        assertEquals(1f, noon.sunColor().z, 1e-6);
        SkyState low = SkyMoments.at(TimeOfDay.directionAt(0.5f - 6f / 360f), noon.moonDir(), 0.5f);
        SkyState setting = SkyMoments.at(TimeOfDay.directionAt(0.5f), noon.moonDir(), 0.5f);
        // Gold a little before sunset, the sunset orange on the horizon.
        assertTrue(low.sunColor().y < 0.95f && low.sunColor().y > setting.sunColor().y, "gold " + low.sunColor());
        assertEquals(0.5f, setting.sunColor().y, 0.02f);
        assertEquals(0.3f, setting.sunColor().z, 0.02f);
        // The faces it lights take it, never above white.
        for (long tick = 0; tick < TimeOfDay.TICKS_PER_DAY; tick += 50) {
            SkyState sky = at(2, tick);
            assertTrue(sky.keyLight().x <= 1f + 1e-6f && sky.keyLight().y <= 1f + 1e-6f
                    && sky.keyLight().z <= 1f + 1e-6f, "tick " + tick);
            if (sky.sunDir().y <= SkyLight.KEY_SWITCH_Y) {
                assertEquals(0f, sky.sunLight().length(), 1e-6, "no sunlight once it is down, tick " + tick);
            }
        }
    }

    @Test
    void theEarthsShadowRisesOnlyInTwilight() {
        assertEquals(0f, at(2, TimeOfDay.NOON).twilightBand(), 1e-6);
        assertEquals(0f, at(2, TimeOfDay.MIDNIGHT).twilightBand(), 1e-6);
        assertEquals(0f, at(2, 11_900).twilightBand(), 1e-6, "not while the sun is up");
        SkyState justSet = at(2, 12_150);
        SkyState later = at(2, 12_300);
        assertTrue(justSet.twilightBand() > 0.5f, "shows just after sunset");
        assertTrue(later.earthShadowHeight() > justSet.earthShadowHeight(), "and rises as the sun sinks");
    }

    @Test
    void fullMoonNightsAreBrighterThanNewMoonNights() {
        SkyState full = at(MoonCycle.CYCLE_DAYS / 2, TimeOfDay.MIDNIGHT);
        SkyState dark = at(0, TimeOfDay.MIDNIGHT);
        assertTrue(full.ambient() > dark.ambient() + 0.1f);
        assertTrue(SkyLight.luminance(full.zenith()) > 3f * SkyLight.luminance(dark.zenith()));
        assertEquals(SkyLight.NIGHT_AMBIENT, dark.ambient(), 0.005f);
    }

    @Test
    void dayIsUnchanged() {
        SkyState noon = at(3, TimeOfDay.NOON);
        assertEquals(1f, noon.ambient(), 1e-6);
        assertEquals(1f, noon.daylight(), 1e-6);
        assertFalse(noon.keyIsMoon());
        assertEquals(1f, noon.keyLight().x, 1e-6);
    }

    @Test
    void theEveningGoldStaysLowAndTowardTheSunUnderABlueZenith() {
        SkyState sunset = at(2, 12_000);
        // The fog's and clouds' sky colour keeps only a hint of the gold: the zenith stays blue.
        assertEquals(SkyLight.EVENING_CAP, sunset.evening(), 1e-6);
        assertTrue(sunset.zenith().z > sunset.zenith().x, "blue zenith at sunset, got " + sunset.zenith());
        float c = sunset.sunsetCoverage();
        assertEquals(1f, onTheHorizon(c, 0f), 1e-6, "gold under the sun");
        assertEquals(0f, onTheHorizon(c, 1f), 1e-6, "none opposite: the Earth's shadow rises there");
        Vector3f sun = sunset.sunDir();
        // Up the sky the gold falls away: next to none overhead, most of it low toward the sun.
        assertTrue(SkyModel.sunsetWeight(c, new Vector3f(0f, 1f, 0f), sun) < 0.01f, "overhead");
        Vector3f lowTowardSun = new Vector3f(sun.x, 0.17f, sun.z).normalize();
        assertTrue(SkyModel.sunsetWeight(c, lowTowardSun, sun) > 0.5f, "10 degrees up over the sun");
        // The sky's horizon (what the fog fades to) takes the deep horizon gold.
        assertTrue(sunset.horizon().x > sunset.horizon().z, "warm horizon, got " + sunset.horizon());
        // It grows in through the afternoon.
        assertTrue(at(2, 11_000).sunsetColor().x < sunset.sunsetColor().x);
        // Mornings keep the blue hour until the dawn's gold, the evening's mirror, arrives.
        assertEquals(0f, at(2, TimeOfDay.TICKS_PER_DAY - 2_100).evening(), 1e-6);
    }

    @Test
    void theGoldIsThinOppositeTheSunAndTallToward() {
        // exp(-y/H): one scale height up, 1/e of the horizon's gold; H is 0.35 toward the sun, 0.06 opposite.
        Vector3f sun = new Vector3f(1f, -0.01f, 0f).normalize();
        Vector3f up = new Vector3f((float) Math.sqrt(1f - 0.35f * 0.35f), 0.35f, 0f);
        Vector3f away = new Vector3f(-(float) Math.sqrt(1f - 0.06f * 0.06f), 0.06f, 0f);
        float c = 2f; // full coverage: the round-the-sky term is 1
        assertEquals((float) Math.exp(-1.0), SkyModel.sunsetWeight(c, up, sun), 1e-4);
        assertEquals((float) Math.exp(-1.0), SkyModel.sunsetWeight(c, away, sun), 1e-4);
        assertEquals(1f, SkyModel.sunsetWeight(c, new Vector3f(1f, 0f, 0f), sun), 1e-6);
        assertEquals(1f, SkyModel.sunsetWeight(c, new Vector3f(1f, -0.3f, 0f).normalize(), sun), 1e-6,
                "no fall-off below the horizon");
    }

    @Test
    void theGoldDrawsBackTowardTheSunFromTheOppositeHorizon() {
        float previousOpposite = 1f, previousOverhead = 1f, previousSunSide = 1f;
        boolean overheadOutlastsOpposite = false;
        for (long tick = 12_000; tick <= 15_000; tick += 100) {
            float c = at(2, tick).sunsetCoverage();
            float opposite = onTheHorizon(c, 1f);
            float overhead = onTheHorizon(c, 0.5f);
            float sunSide = onTheHorizon(c, 0f);
            assertTrue(opposite <= previousOpposite && overhead <= previousOverhead && sunSide <= previousSunSide,
                    "the gold only recedes, tick " + tick);
            assertTrue(opposite <= overhead && overhead <= sunSide, "it leaves the far side first, tick " + tick);
            overheadOutlastsOpposite |= opposite < 0.01f && overhead > 0.5f;
            previousOpposite = opposite;
            previousOverhead = overhead;
            previousSunSide = sunSide;
        }
        assertTrue(overheadOutlastsOpposite, "for a while the far horizon is blue under a gold zenith");
        // Gone once the sun is GOLDEN_SPAN round its circle below the horizon, 22.5 degrees down.
        assertEquals(0f, onTheHorizon(at(2, 14_900).sunsetCoverage(), 0f), 0.02f, "gone at -24 degrees");
        assertEquals(0f, at(2, 15_000).evening(), 1e-6);
    }

    @Test
    void theMoonTakesOverOnlyOnceTheSunIsDown() {
        for (long tick = 0; tick < TimeOfDay.TICKS_PER_DAY; tick += 50) {
            SkyState sky = at(MoonCycle.CYCLE_DAYS / 2, tick);
            if (sky.keyIsMoon()) {
                assertTrue(sky.sunDir().y <= SkyLight.KEY_SWITCH_Y, "tick " + tick);
            }
        }
        SkyState midnight = at(MoonCycle.CYCLE_DAYS / 2, TimeOfDay.MIDNIGHT);
        assertTrue(midnight.keyIsMoon());
        // Moonlight is reflected sunlight, a touch warm: its blue is the final pass's
        // Purkinje grade (nightAdaptation), not painted into the key light.
        assertTrue(midnight.keyLight().x >= midnight.keyLight().z, "moonlight is not painted blue");
        assertTrue(midnight.keyLight().z <= SkyLight.MOON_KEY + 1e-6f, "and faint");
        // At the hand-over the moon's light starts from nothing, so shadows never jump.
        SkyState handover = SkyMoments.at(new Vector3f(1f, SkyLight.KEY_SWITCH_Y - 0.001f, 0f).normalize(),
                midnight.moonDir(), 0.5f);
        assertTrue(handover.keyIsMoon());
        assertTrue(handover.keyLight().length() < 0.02f);
    }

    @Test
    void exposureIsTheDaysUntilTheBlueHourEndsThenRisesIntoTheNight() {
        SkyState noon = at(MoonCycle.CYCLE_DAYS / 2, TimeOfDay.NOON);
        assertEquals(SkyLight.DAY_EXPOSURE, noon.exposure(), 1e-6f);
        assertEquals(SkyLight.DAY_EXPOSURE, SkyMoments.moonless(-6f).exposure(), 1e-6f);
        assertEquals(SkyLight.NAUTICAL_EXPOSURE, SkyMoments.moonless(-12f).exposure(), 1e-4f);
        assertEquals(SkyLight.NEW_MOON_EXPOSURE, SkyMoments.moonless(-18f).exposure(), 1e-4f);
        assertEquals(SkyLight.FULL_MOON_EXPOSURE, SkyMoments.at(-30f, FULL).exposure(), 1e-4f);
        float previous = SkyMoments.at(10f, QUARTER).exposure();
        for (float elevation = 10f; elevation >= -30f; elevation -= 0.5f) {
            float e = SkyMoments.at(elevation, QUARTER).exposure();
            assertTrue(e >= previous - 1e-6f, "never falls as the sun sinks, at " + elevation);
            previous = e;
        }
        // A moonless night is darker, so it is exposed more.
        assertTrue(SkyMoments.moonless(-20f).exposure() > SkyMoments.at(-20f, FULL).exposure());
    }

    @Test
    void theEyeDarkAdaptsThroughTwilight() {
        assertEquals(0f, at(MoonCycle.CYCLE_DAYS / 2, TimeOfDay.NOON).nightAdaptation(), 1e-6f);
        assertEquals(1f, at(MoonCycle.CYCLE_DAYS / 2, TimeOfDay.MIDNIGHT).nightAdaptation(), 1e-6f);
    }
}
