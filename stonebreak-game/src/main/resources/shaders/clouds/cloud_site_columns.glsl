// First pass of the cloud site cache (CloudSiteCache; volColumn's contract is the engine's volume_columns.frag): the
// site cloudSiteAt resolves for a render-space column - the cloud march then reads it with one bilinear tap per
// texture instead of a full column lookup per sample.
// A = bottom, top, density, wetness; B = flow shift xz, anvil mass, anvil mass * top.
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shape.glsl"

void volColumn(vec2 xz, ivec2 texel, out vec4 a, out vec4 b, out vec4 c, out vec4 d) {
    CloudSite s = cloudSiteAt(xz);
    a = vec4(s.bottom, s.top, s.col.density, s.col.wet);
    // Anvil mass: a grown storm's share of the cover (its tower ramp, as cloudSiteAt's).
    float storm = smoothstep(u_cloudWetSplits.z, u_cloudWetSplits.z + u_cloudTowerRamp, s.col.wet);
    // Only towers count, by their height. Between them lies low cloud that is just
    // as wet, and counting it hung one sheet across the gaps at the average height
    // of peaks and valleys, with the peaks poking through.
    float tower = smoothstep(ANVIL_TOWER_LO, ANVIL_TOWER_HI, s.top - s.bottom);
    float mass = s.col.density * s.weights.w * storm * tower;
    b = vec4(s.flow, mass, mass * s.top);
    c = d = vec4(0.0);
}
