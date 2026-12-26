// Second pass of the cloud site cache (CloudSiteCache), after B's mips are
// built: the anvil over the column (smooth B-spline read of the blurred storm
// mass, dragged downwind; cloudAnvilField) and the curl noise that bends the
// column's noise lookups. Baked here so the march reads both with one tap per
// sample instead of four mip taps and a dependent fetch.
// C = anvil amount, anvil top, curl x, curl z.
// D = how far an inversion has levelled the column into a deck, and the
// growth of the cloud there. The deck cannot share C's anvil channel: anvils
// drift over decks beside a storm.
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shape.glsl"

void volColumn(vec2 xz, ivec2 texel, out vec4 c, out vec4 d, out vec4 unused2, out vec4 unused3) {
    vec2 flow = texelFetch(u_siteCacheB, texel, 0).xy;
    vec2 curl = cloudNoiseWarp(xz + u_cloudOffset + flow);
    c = vec4(cloudAnvilField(xz), curl);
    d = vec4(cloudDeckAt(xz, flow), 0.0, 0.0);
    unused2 = unused3 = vec4(0.0);
}
