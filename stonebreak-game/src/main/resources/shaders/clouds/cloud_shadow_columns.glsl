// The cloud-shadow column cache (CloudShadowCache; volColumn's contract is the engine's
// volume_columns.frag): what a tap of cloud_shadow.glsl needs of the column at that render-space xz.
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shadow.glsl"

void volColumn(vec2 xz, ivec2 texel, out vec4 a, out vec4 b, out vec4 c, out vec4 d) {
    a = vec4(cloudShadowColumn(xz), 1.0);
    b = c = d = vec4(0.0);
}
