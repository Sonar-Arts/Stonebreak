// Stonebreak's hooks into the engine's water surface (engine /shaders/water/water_surface.frag,
// spliced in by WaterShaderSource): what the engine cannot know about this game's world. The
// sky a reflection falls back to, the clouds' shadow on the sunlight, torchlight, and
// everything that lies between the eye and the water (distance fog, rain and snow, the
// Shade's ground fog, cloud in front of the surface). The optics themselves are the engine's.
#define WATER_HOST_SKY
#define WATER_HOST_SUN_VISIBILITY
#define WATER_HOST_LOCAL_LIGHT
#define WATER_HOST_FOG

#include "/shaders/lighting/point_lights.glsl"
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shadow.glsl"
// The clouds are composited BEFORE water draws; this keeps it behind them.
#include "/shaders/clouds/clouds_in_front.glsl"
#include "/shaders/weather/precip_fog.glsl"
#include "/shaders/world/ground_fog.glsl"
#include "/shaders/world/sunset_fog.glsl"

// The sky where a reflection ray leaves the screen: the horizon's fog colour (with the sunset's
// gold, the Earth's shadow and the sun's aureole on it) rising to the zenith. Both are painted
// as what the screen shows, so they are brought back to scene values for the tone map.
vec3 waterSky(vec3 dir) {
    vec3 horizon = horizonFogColor(uSkyHorizon, dir);
    return fogFromScreen(mix(horizon, uSkyZenith, smoothstep(0.02, 0.60, dir.y)));
}

// Direct sun (or moon): dimmed by whatever cloud lies between it and the water.
float waterSunVisibility(vec3 pos) {
    return cloudShadow(pos);
}

// Torchlight on the water surface.
vec3 waterLocalLight(vec3 color, vec3 albedo, vec3 pos, vec3 normal) {
    return applyPointLight(color, albedo,
            pointLightContribution(pos, normal, pointLightWeight(uAmbientLight, 1.0, 1.0)));
}

// Distance fog toward the sky colour, then rain and snow, measured exactly as the world shader
// measures it, so water and the terrain around it fade together. Near water and the LOD's far
// water share this shader, so the handover needs no colour matching.
vec3 waterFog(vec3 color, vec3 pos) {
    float fogF = 0.0;
    if (uFogEnd > uFogStart) {
        float fogDist = uFogSpherical
                ? length(pos - uCameraPos)
                : length(pos.xz - uCameraPos.xz);
        fogF = smoothstep(uFogStart, uFogEnd, fogDist);
    }
    // Fogged on screen, as the world shader does (sunset_fog.glsl fogToScreen); not
    // underwater, where the murk fills the frame unconverted.
    bool onScreen = !uFogSpherical;
    if (onScreen) color = fogToScreen(color);
    color = applyPrecipFog(color, uCameraPos, pos - uCameraPos,
            horizonFogColor(uFogColor, pos - uCameraPos), fogF);
    // The Shade's night fog lying on the ground in front of it.
    color = applyGroundFog(color, uCameraPos, pos - uCameraPos);
    if (onScreen) color = fogFromScreen(color);
    // Behind the cloud in front of the surface (seen from above the clouds).
    return behindClouds(color, uCameraPos, pos);
}
