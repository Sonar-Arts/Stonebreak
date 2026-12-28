// What Stonebreak adds to the engine's model shader (/shaders/model/lit.frag, spliced in by SbeEntityRenderer): a
// creature's look. u_partLook, one a part:
//   x opacity
//   y 0 lit as usual .. 1 glowing by its own light, cutting through the fog
//   z 0..1 heat-haze flicker on a veiled body seen up close
//   w 1: its plain colour, by no light, in no fog but the Shade's (a spell's cube)

uniform float u_time;
uniform vec3 u_torchFill;  // torchlight on every side: a held torch and whoever holds it

vec4 modelFinish(vec3 lit, vec4 albedo, vec3 worldPos) {
    if (u_partLook.w > 0.5) {
        vec4 ground = u_fog ? masonFogGroundTo(worldPos - u_cameraPos) : vec4(0.0, 0.0, 0.0, 1.0);
        return vec4(albedo.rgb * ground.a + ground.rgb, albedo.a);
    }
    if (u_torchFill.r > 0.0 && POINT_LIGHT_MAX > 0.0) {
        lit = applyPointLight(lit, albedo.rgb, u_torchFill * pointLightWeight(u_ambientLight, vLight.x, 1.0));
    }
    vec3 glow = albedo.rgb * 1.6;
    vec3 color = mix(lit, glow, u_partLook.y);
    color = modelFog(color, worldPos);
    color = mix(color, glow, u_partLook.y * 0.5);  // eyes in the dark

    float alpha = u_partLook.x;
    float shimmer = u_partLook.z;
    if (shimmer > 0.0) {
        float wave = 0.5 + 0.5 * sin(worldPos.y * 14.0 + worldPos.x * 9.0 + u_time * 7.0);
        alpha += shimmer * (0.05 + 0.10 * wave);
        color = mix(color, vec3(0.75, 0.85, 1.0), shimmer * 0.3 * wave);
    }
    return vec4(color, albedo.a * clamp(alpha, 0.0, 1.0));
}
