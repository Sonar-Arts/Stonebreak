#version 330 core

// The fogs over the sky, where the land left it open (PrecipitationFog.renderSky): rain and snow, which every
// ray crosses at their whole depth, and the Shade's ground fog in front of them, along this pixel's ray. The
// terrain fogs itself with the same block. Blend (ONE, SRC_ALPHA): sky * transmittance + fog light.

#include "/shaders/atmosphere/fog.glsl"
#include "/shaders/world/dither.glsl"

in vec2 vUv;
out vec4 fragColor;

uniform mat4 u_invViewProj;  // render space
uniform vec3 u_camPos;       // render space

void main() {
    vec4 far = u_invViewProj * vec4(vUv * 2.0 - 1.0, 1.0, 1.0);
    vec4 ground = masonFogGround(normalize(far.xyz / far.w - u_camPos), 1e9);
    vec4 veil = masonFogSky();
    fragColor = vec4(veil.rgb * ground.a + ground.rgb, veil.a * ground.a);
    // The sky under the fog was dithered, but only alpha of it shows through:
    // the fog's own gradient gets the rest, so a dark veil does not band.
    fragColor.rgb += ditherTpdf(gl_FragCoord.xy) * (1.0 - fragColor.a);
}
