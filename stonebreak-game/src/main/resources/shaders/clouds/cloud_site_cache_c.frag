#version 330 core
// Second pass of the cloud site cache (CloudSiteCache), after B's mips are
// built: per texel, the anvil over the column (smooth B-spline read of the
// blurred storm mass, dragged downwind; cloudAnvilField) and the curl noise
// that bends the column's noise lookups. Baked here so the march reads both
// with one tap per sample instead of four mip taps and a dependent fetch.
// C = anvil amount, anvil top, curl x, curl z.
// D = how far an inversion has levelled the column into a deck, and the
// growth of the cloud there. The deck cannot
// share C's anvil channel: anvils drift over decks beside a storm.
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shape.glsl"

layout(location = 0) out vec4 outC;
layout(location = 1) out vec2 outD;

void main() {
    ivec2 px = ivec2(gl_FragCoord.xy);
    float texels = u_siteCacheTexels;
    bool far = float(px.x) >= texels;
    vec2 local = vec2(float(px.x) - (far ? texels : 0.0), float(px.y)) + 0.5;
    vec2 u = (far ? u_siteCacheOrigin.zw : u_siteCacheOrigin.xy)
            + local * ((far ? u_siteCacheSpan.y : u_siteCacheSpan.x) / texels);
    vec2 flow = texelFetch(u_siteCacheB, px, 0).xy;
    vec2 curl = cloudNoiseWarp(u + u_cloudOffset + flow);
    outC = vec4(cloudAnvilField(u), curl);
    outD = cloudDeckAt(u, flow);
}
