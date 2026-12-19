package com.stonebreak.rendering.lighting;

import com.openmason.engine.rendering.lighting.MasonLights;

/**
 * How a point light glows: its tint, peak radiance and flicker pulse. Reach is not
 * part of a profile — every light shares {@link PointLightGlsl#RADIUS}, because the
 * point-shadow projection and the bounce volumes are sized to it.
 *
 * <p>The flicker is an eased pulse, low at the loop ends and high at its midpoint,
 * swinging between {@code floor} and {@code 1}. Deliberately nothing faster than the
 * pulse itself — a high-frequency shimmer reads as static, not fire.
 *
 * @param red    tint at full intensity
 * @param green  tint at full intensity
 * @param blue   tint at full intensity
 * @param peak   radiance a surface right at the emitter receives
 * @param period flicker loop length, seconds
 * @param floor  intensity multiplier at the dimmest point of the loop
 */
public record LightProfile(float red, float green, float blue, float peak, float period, float floor) {

    /** Intensity multiplier in {@code [floor, 1]} for the given loop-elapsed time (the engine's flicker). */
    public float intensity(float elapsed) {
        return MasonLights.intensity(elapsed, period, floor);
    }

    /**
     * The eased pulse in {@code [0, 1]} for the given loop-elapsed time: 0 at the loop ends, 1 at its midpoint
     * (the engine's {@link MasonLights#pulse}, the same one the light block's intensity uses). For the torch this is
     * the ember's authored swell (the {@code flicker} clip's ease-in-out scale keys), so anything that follows it —
     * the light, the ambient FX's {@code pulse} parameter — stays on the model's beat.
     */
    public float pulse(float elapsed) {
        return MasonLights.pulse(elapsed, period);
    }
}
