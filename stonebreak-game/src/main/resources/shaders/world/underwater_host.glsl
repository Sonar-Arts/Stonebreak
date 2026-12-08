// Stonebreak's hook into the engine's underwater pass (engine /shaders/water/underwater.frag,
// spliced in by UnderwaterShaderSource): whether the sun reaches a point in the water. Sun
// shafts and caustics only appear where it does, so a mountain (the sun's cascaded shadow map)
// or a cloud bank between the sun and the water takes them away.
#define UNDERWATER_HOST_SUN_VISIBILITY

#include "/shaders/shadow/csm_uniforms.glsl"
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shadow.glsl"

// The sun's shadow map at a point in the volume: one hardware-filtered tap (the march's own
// jitter softens the rest), no normal offset (there is no surface) and the map's whole
// darkening - a shaft is the direct light, there is no ambient share to keep.
float sunPastTerrain(vec3 pos) {
    if (!u_shadowsEnabled || u_shadowStrength <= 0.001) return 1.0;
    float viewDepth = -(uView * vec4(pos, 1.0)).z;
    if (viewDepth >= u_cascadeSplits.z) return 1.0;
    int idx = viewDepth < u_cascadeSplits.x ? 0 : (viewDepth < u_cascadeSplits.y ? 1 : 2);
    vec4 ls = u_lightSpaceMatrices[idx] * vec4(pos, 1.0);
    vec3 proj = ls.xyz / ls.w * 0.5 + 0.5;
    if (proj.z >= 1.0 || any(lessThan(proj.xy, vec2(0.0))) || any(greaterThan(proj.xy, vec2(1.0)))) return 1.0;
    float vis = texture(u_shadowMap, vec4(proj.xy, float(idx), proj.z - 0.0005));
    // Out over the last of the shadow range, and with the map itself as the sun sets.
    float fade = clamp((u_cascadeSplits.z - viewDepth) / max(u_cascadeSplits.z * 0.15, 0.001), 0.0, 1.0)
            * smoothstep(0.0, 0.3, u_shadowStrength);
    return mix(1.0, vis, fade);
}

// The cloud above, as one column tap: clouds are far wider than a shaft.
float sunPastClouds(vec3 pos) {
    if (!u_cloudShadowsEnabled || u_cloudSunDir.y < 0.05) return 1.0;
    float rise = max(u_cloudShadowY - pos.y, 0.0);
    vec2 xz = pos.xz + u_cloudSunDir.xz * (rise / u_cloudSunDir.y);
    return u_cloudCacheEnabled ? cloudShadowTapCached(xz, pos.y) : cloudShadowTap(xz, pos.y);
}

float underwaterSunVisibility(vec3 pos) {
    float vis = sunPastTerrain(pos);
    if (vis <= 0.001) return 0.0;
    return vis * sunPastClouds(pos);
}
