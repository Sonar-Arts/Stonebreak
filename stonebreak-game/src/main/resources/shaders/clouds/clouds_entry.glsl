// Where a ray first meets a cloud layer, for the engine's volumetrics pass (volEntry of
// /shaders/volume/volume_common.glsl): its temporal and composite stages splice this file in
// alone, and clouds_module.glsl includes it. The layers are cloud_layers.glsl's, the ones every
// other pass sorts surfaces against.

#include "/shaders/clouds/cloud_layers.glsl"

float volEntry(float y, float dirY) {
    return cloudLayerEntry(y, dirY, uVolLightSlab.w);
}
