// Where a ray first meets the clouds. Shared by every pass that asks whether a surface is in
// front of all the cloud: the temporal pass, the composite, the translucent surfaces
// (clouds_in_front.glsl) and the particles (ParticleShaderGlsl.java). If they disagreed, cloud in
// front of a surface would be dropped by one pass and drawn by another.
//
// One slab holds them all, low and high.

#include "/shaders/clouds/cloud_column.glsl"

// cloudLayerEntry where the ray misses the clouds. Finite, so it can be compared and subtracted.
const float NO_LAYER = 1e6;

// Distance along a unit ray, from height y and climbing dirY per block, to the clouds.
// 0 from inside it, NO_LAYER if it never gets there.
float cloudLayerEntry(float y, float dirY) {
    if (y < CLOUD_SLAB_BOTTOM) return dirY > 1e-5 ? (CLOUD_SLAB_BOTTOM - y) / dirY : NO_LAYER;
    if (y > CLOUD_HIGH_TOP) return dirY < -1e-5 ? (CLOUD_HIGH_TOP - y) / dirY : NO_LAYER;
    return 0.0;
}
