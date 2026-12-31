// The cloud site cache (CloudSiteCache; volColumn's contract is the engine's volume_columns.frag):
// what cloudSiteAt resolves for a render-space column, so that the march reads it with two taps.
#include "/shaders/clouds/cloud_shape.glsl"

void volColumn(vec2 xz, ivec2 texel, out vec4 a, out vec4 b, out vec4 c, out vec4 d) {
    CloudSite s = cloudSiteAt(xz);
    a = vec4(s.cover, s.bottom, s.top, s.wet);
    b = vec4(s.storm - s.deck, s.mid, s.high, s.storms);
    c = d = vec4(0.0);
}
