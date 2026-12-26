#version 330 core
// Depth of the far terrain, before it is shaded (LodDepthPass): the cut-outs world.frag's opaque pass makes for a
// solid LOD quad, and nothing else. A discard added there for LOD terrain must be added here.
in vec2 outTexCoord;
in float v_isAlphaTested;
in float v_layer;
uniform sampler2DArray block_sampler;

void main() {
    if (v_isAlphaTested > 0.5 && texture(block_sampler, vec3(outTexCoord, v_layer)).a < 0.1) discard;
}
