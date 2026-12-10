#version 330 core

// Rain and snow fog over the sky, right after it is drawn: every pixel takes
// its full ray through the fog, and the terrain drawn over it fogs itself.
// Blend (ONE, SRC_ALPHA): sky * transmittance + fog light.

#include "/shaders/atmosphere/fog.glsl"
#include "/shaders/world/dither.glsl"

in vec2 vUv;
out vec4 fragColor;

void main() {
    // Every sky ray crosses the fog's whole depth: one value, from the engine's fog block.
    fragColor = masonFogSky();
    // The sky under the fog was dithered, but only alpha of it shows through:
    // the fog's own gradient gets the rest, so a dark veil does not band.
    fragColor.rgb += ditherTpdf(gl_FragCoord.xy) * (1.0 - fragColor.a);
}
