package com.stonebreak.rendering.lighting;

import com.openmason.engine.atmosphere.CelestialState;
import com.openmason.engine.atmosphere.SkyState;
import com.stonebreak.world.MoonCycle;
import com.stonebreak.world.TimeOfDay;
import org.joml.Vector3f;

/** Skies for tests at a sun and a moon of their choosing, rather than at a moment of the clock. */
final class SkyMoments {

    private SkyMoments() {}

    /** Stonebreak's sky with the sun and the moon in these directions, seen from the world's latitude. */
    static SkyState at(Vector3f sun, Vector3f moon, float phase) {
        return at(sun, moon, phase, (float) Math.toDegrees(Math.asin(Math.clamp(sun.y, -1f, 1f))));
    }

    /** ... with the sun {@code elevation} degrees up in the west, the moon of {@code phase} overhead. */
    static SkyState at(float elevation, float phase) {
        return at(west(elevation), new Vector3f(0f, 1f, 0f), phase, elevation);
    }

    /** ... with the moon under the ground, so that it gives no light at all. */
    static SkyState moonless(float elevation) {
        return at(west(elevation), new Vector3f(0f, -1f, 0f), 0f, elevation);
    }

    private static Vector3f west(float elevation) {
        double e = Math.toRadians(elevation);
        return new Vector3f((float) Math.cos(e), (float) Math.sin(e), 0f);
    }

    private static SkyState at(Vector3f sun, Vector3f moon, float phase, float elevation) {
        Vector3f pole = TimeOfDay.celestialPole();
        return SkyLight.MODEL.at(new CelestialState(0L, 0L, 0f, 0f, sun.x, sun.y, sun.z, moon.x, moon.y, moon.z,
                pole.x, pole.y, pole.z, elevation, phase, MoonCycle.elongation(phase),
                MoonCycle.illuminatedFraction(phase), MoonCycle.relativeBrightness(phase)));
    }
}
