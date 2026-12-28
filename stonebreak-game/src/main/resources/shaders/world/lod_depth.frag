#version 330 core
// Depth of the solid terrain, before it is shaded (LodDepthPass): what world.frag's opaque pass discards of terrain
// that is not cross-fading, and nothing else. A discard added there must be added here.
in vec2 outTexCoord;
in float v_isAlphaTested;
in float v_isTranslucent;
in float v_layer;
uniform sampler2DArray block_sampler;

void main() {
    if (v_isAlphaTested > 0.5) {
        if (texture(block_sampler, vec3(outTexCoord, v_layer)).a < 0.1) discard;
    } else if (v_isTranslucent > 0.5) {
        discard;
    }
}
