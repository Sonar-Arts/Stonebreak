#version 330 core

// How much of the sky's light reaches the eye at each pixel, for the god rays:
// what the cloud in front lets through times what the rain and snow fog along
// the whole ray lets through. Without the fog, sky seen under a storm deck
// through a kilometre of rain sent full shafts of sunlight across it.

#include "/shaders/atmosphere/fog.glsl"

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D u_cloudTransmittance; // alpha = light the clouds let through
uniform bool u_hasClouds;

void main() {
    float t = masonFogSky().a;
    if (u_hasClouds) t *= texture(u_cloudTransmittance, vUv).a;
    fragColor = vec4(t);
}
