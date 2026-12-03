// The altitudes of the cloud layers, and where a ray first meets one. Shared by
// every pass that asks whether a surface is in front of all the cloud: the
// temporal pass, the composite, the translucent surfaces (clouds_in_front.glsl)
// and the particles (ParticleShaderGlsl.java). If they disagreed, cloud in front
// of a surface would be dropped by one pass and drawn by another. Set by
// CloudUniforms.applyLayersTo.
//
// There are two volumes: the slab of low clouds, and above it the mid deck with
// the virga hanging from it, which can reach down to the slab's top. The cirrus
// is left out, as it always was: it is so high and thin that no surface needs
// to be sorted against it.

uniform float u_slabBottom;     // CloudType.slabBottom
uniform float u_slabTop;        // CloudType.slabTop
uniform bool u_midDeckOn;
uniform float u_midDeckBottom;  // MidDeck.BOTTOM_Y
uniform float u_midDeckTop;     // MidDeck.TOP_Y
uniform float u_virgaBottom;    // MidDeck.VIRGA_BOTTOM_Y: the lowest the deck's virga reaches

// cloudLayerEntry where the ray meets no layer. Finite, so it can be compared
// and subtracted.
const float NO_LAYER = 1e6;

// Distance along a unit ray, from height y and climbing dirY per block, to the
// first cloud layer it enters. 0 from inside a layer, NO_LAYER if it meets none.
float cloudLayerEntry(float y, float dirY) {
    bool up = dirY > 1e-5, down = dirY < -1e-5;
    if (y < u_slabBottom) return up ? (u_slabBottom - y) / dirY : NO_LAYER;
    if (y <= u_slabTop) return 0.0;
    // Above the slab: the deck may be nearer than the slab, or the only layer ahead.
    if (u_midDeckOn && y >= u_virgaBottom) {
        if (y <= u_midDeckTop) return 0.0;
        return down ? (u_midDeckTop - y) / dirY : NO_LAYER;
    }
    if (down) return (u_slabTop - y) / dirY;
    return u_midDeckOn && up ? (u_virgaBottom - y) / dirY : NO_LAYER;
}
