// Where a ray first meets the clouds. Shared by every pass that asks whether a surface is in
// front of all the cloud: the temporal pass, the composite, the translucent surfaces
// (clouds_in_front.glsl) and the particles (ParticleShaderGlsl.java). If they disagreed, cloud in
// front of a surface would be dropped by one pass and drawn by another.
//
// One slab holds them all.

#ifndef CLOUD_LAYERS_GLSL
#define CLOUD_LAYERS_GLSL

#include "/shaders/clouds/cloud_column.glsl"

// cloudLayerEntry where the ray misses the clouds. Finite, so it can be compared and subtracted.
const float NO_LAYER = 1e6;

// Blocks s until a height that climbs dirY * s + bend * s * s has risen by `up`, or fallen by `down` (both > 0);
// NO_LAYER if it never does. bend >= 0.
float cloudRise(float up, float dirY, float bend) {
    float s = dirY + sqrt(dirY * dirY + 4.0 * bend * up);
    return s > 1e-5 ? min(2.0 * up / s, NO_LAYER) : NO_LAYER;
}
float cloudFall(float down, float dirY, float bend) {
    float root = dirY * dirY - 4.0 * bend * down;
    return dirY < -1e-5 && root >= 0.0 ? 2.0 * down / (sqrt(root) - dirY) : NO_LAYER;
}

// Distance along a unit ray, from height y and climbing dirY per block, to the clouds.
// 0 from inside it, NO_LAYER if it never gets there. curve = how fast they sink toward the
// horizon (CloudRenderer.curve): cloud d blocks off is seen curve * d * d lower than it is.
float cloudLayerEntry(float y, float dirY, float curve) {
    float bend = curve * (1.0 - dirY * dirY);
    if (y < CLOUD_SLAB_BOTTOM) return cloudRise(CLOUD_SLAB_BOTTOM - y, dirY, bend);
    if (y > CLOUD_SLAB_TOP) return cloudFall(y - CLOUD_SLAB_TOP, dirY, bend);
    return 0.0;
}

#endif
