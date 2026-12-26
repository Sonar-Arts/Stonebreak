// The cloud-shadow column cache (CloudShadowCache; volColumn's contract is the engine's volume_columns.frag): the
// column a cloud_shadow.glsl tap at that render-space xz would compute - reach, base and sigma * clip (0 where there
// is no cloud) at the cloud layer (u_cloudShadowY). One column lookup per texel per frame instead of eight per lit pixel.
#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shadow.glsl"

void volColumn(vec2 xz, ivec2 texel, out vec4 a, out vec4 b, out vec4 c, out vec4 d) {
    float clip;
    vec2 shift;
    CloudColumn col = cloudColumnLocal(vec3(xz.x, u_cloudShadowY, xz.y), clip, shift);
    a = vec4(col.reach, col.base, col.density > 0.0 ? col.sigma * clip : 0.0, 1.0);
    b = c = d = vec4(0.0);
}
