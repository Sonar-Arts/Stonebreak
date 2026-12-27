#version 330 core
layout (location=0) in vec3 position;
layout (location=1) in vec2 texCoord;
layout (location=2) in vec3 normal;
// Packed flags attribute: x=LOD-water (FastLOD sea sheets — shaded by
// the procedural distant-water branch; near water has its own mesh +
// shader), y=alphaTest, z=translucent, w=light.
// GL provides this as a normalized [0,1] vec4 from 4 unsigned bytes — saves
// 12 bytes per vertex compared to 4 separate float attributes.
layout (location=3) in vec4 aFlags;
// Texture-array layer index. Unbound VAOs (text/UI) read 0 — harmless.
layout (location=4) in float aLayer;
// Per-mesh origin + position scale for compact vertex formats (MmsVertexFormat):
// a divisor-1 attribute on the mesh VAO, so positions arrive as fixed-point
// offsets and are rebuilt here. VAOs that don't enable it (UI, items, legacy
// chunk meshes) read the generic default (0,0,0,1) = identity.
layout (location=5) in vec4 aOrigin;
// LodDepthPass draws far terrain with this shader under two fragment shaders and compares the depths for equality.
invariant gl_Position;
out vec2 outTexCoord;
out vec3 outNormal;
out vec3 fragPos;
// fragPos without the model's translation (held/dropped blocks' derived normals, world.frag): small at any altitude.
out vec3 v_modelLinearPos;
out float v_isWater;
out float v_isAlphaTested;
out float v_isTranslucent;
out float v_light;
out float v_layer;
out float v_viewDepth;
uniform mat4 projectionMatrix;
uniform mat4 viewMatrix;
uniform mat4 modelMatrix;
uniform bool u_transformUVsForItem;
uniform vec2 u_atlasUVOffset;
uniform vec2 u_atlasUVScale;
uniform bool u_isUIElement;
// Back-face culling for the opaque terrain pass, per quad here rather than
// with GL_CULL_FACE: the same multidraw carries alpha-tested cubes (leaves),
// whose far faces must keep showing through their holes, and authored stamp
// geometry (crosses, stairs, ore nuggets). Only opaque pulled cube quads take
// the test — axis-aligned, exact face normal, one plane coordinate shared by
// all four corners, so every corner of a quad makes the same decision.
uniform bool u_cullBackQuads;
uniform vec3 u_viewPos; // render space, like fragPos
// ── Plants that sway (seaweed, kelp, wheat) ────────────────────────────────────
// Seconds into the sway's cycle: every speed below is a whole number of turns in SWAY_CYCLE, so it wraps unseen.
uniform float u_swayTime;
const float SWAY_CYCLE = 60.0;   // WorldRenderer.SWAY_CYCLE
const float SWAY_MARK = 64.0;    // world.voxel.PlantSway: u = SWAY_MARK + 2 * bend + the texture's own u
const float SWAY_REACH = 0.1;    // blocks a piece moves at the height where it meets the next
const float TURN = 6.2831853;

// Wheat (bend 3) leans before gusts that cross the field: one passes every 3 s and they come 8 blocks apart. It never
// leans back past upright. All the plants at one block corner move together, each corner a little late or early.
const vec2 WIND_DIR = vec2(0.94, 0.34);
const float WIND_LULL = 0.02;    // blocks the tops lean between two gusts, and at the height of one
const float WIND_GUST = 0.17;

vec3 leanInWind(vec3 blockPos) {
    vec2 corner = mod(floor(blockPos.xz + 0.01), 256.0);
    float late = (fract(sin(dot(corner, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) * 0.9;
    float p = TURN * (20.0 * u_swayTime / SWAY_CYCLE - dot(corner, vec2(30.0, 11.0)) / 256.0) - late;
    float gust = 0.5 + 0.5 * sin(p + 0.45 * cos(p)); // goes down fast, comes up slowly
    float lean = mix(WIND_LULL, WIND_GUST, gust) + 0.004 * sin(4.0 * p + 5.0 * late);
    return vec3(WIND_DIR.x, 0.0, WIND_DIR.y) * lean;
}

// Bends a marked quad and takes the mark off its texture coordinate. `blockPos` is the vertex in blocks within its
// 256-block region: whole turns per region keep the wave unbroken from one region to the next.
vec3 swayPlant(inout vec2 uv, vec3 blockPos) {
    float bend = floor((uv.x - SWAY_MARK) * 0.5);
    uv.x -= SWAY_MARK + 2.0 * bend;
    bool top = uv.y < 0.5;       // v runs down the picture
    if (bend > 2.5) {
        return top ? leanInWind(blockPos) : vec3(0.0);
    }
    // Rooted: fixed at the ground. Middle: both ends move alike. End of a tall plant: swings furthest.
    float reach = SWAY_REACH * (top ? (bend > 1.5 ? 1.7 : 1.0) : (bend < 0.5 ? 0.0 : 1.0));
    vec2 plant = floor(blockPos.xz);
    float place = TURN / 256.0 * (11.0 * plant.x + 18.0 * plant.y - 36.0 * blockPos.y);
    float t = TURN / SWAY_CYCLE * u_swayTime;
    return reach * vec3(sin(13.0 * t + place) + 0.35 * sin(31.0 * t + 2.0 * place), 0.0,
                        0.7 * sin(17.0 * t + place + 1.9));
}
// ── Vertex pulling (MmsVertexFormat.QUAD16) ──────────────────────────────
// When a VAO's origin attribute carries w < 0 the mesh has NO per-vertex
// attributes: each quad is one RGBA32UI texel (MmsQuadCodec) and this stage
// rebuilds corner (gl_VertexID & 3) of quad (gl_VertexID >> 2). Tables mirror
// MmsCuboidGenerator.FACE_VERTEX_OFFSETS / FACE_NORMALS exactly.
uniform usamplerBuffer u_quads;
const vec3 QUAD_CORNER[24] = vec3[24](
    vec3(0,1,1), vec3(1,1,1), vec3(1,1,0), vec3(0,1,0),   // 0 top    (+Y)
    vec3(0,0,0), vec3(1,0,0), vec3(1,0,1), vec3(0,0,1),   // 1 bottom (-Y)
    vec3(1,0,0), vec3(0,0,0), vec3(0,1,0), vec3(1,1,0),   // 2 north  (-Z)
    vec3(0,0,1), vec3(1,0,1), vec3(1,1,1), vec3(0,1,1),   // 3 south  (+Z)
    vec3(1,0,1), vec3(1,0,0), vec3(1,1,0), vec3(1,1,1),   // 4 east   (+X)
    vec3(0,0,0), vec3(0,0,1), vec3(0,1,1), vec3(0,1,0));  // 5 west   (-X)
const vec3 QUAD_NORMAL[6] = vec3[6](
    vec3(0,1,0), vec3(0,-1,0), vec3(0,0,-1), vec3(0,0,1), vec3(1,0,0), vec3(-1,0,0));
const int QUAD_UAXIS[6] = int[6](0, 0, 0, 0, 2, 2);
const int QUAD_VAXIS[6] = int[6](2, 2, 1, 1, 1, 1);

// Decodes the pulled quad corner into the same five values the attribute
// path supplies. Positions are relative to aOrigin.xyz.
void pullQuad(out vec3 localPos, out vec2 uv, out vec3 nrm, out vec4 flags, out float layer) {
    int qi = gl_VertexID >> 2;
    int corner = gl_VertexID & 3;
    uvec4 q = texelFetch(u_quads, qi);
    uint w0 = q.x;
    uint w1 = q.y;
    uint w2 = q.z;
    int face = int((w0 >> 26u) & 7u);
    if (face > 5) { face = 0; corner = 0; } // garbage record: collapse to a zero-area point
    // w/h are 5 bits since the cubic runtime (32-wide greedy merges): w at bits 25..29, h's low nibble
    // at bits 0..3 and its fifth bit at bit 30 (MmsQuadCodec.word1).
    float w = float((w1 >> 25u) & 31u) + 1.0;
    float h = float((w1 & 15u) | ((w1 >> 26u) & 16u)) + 1.0;
    int orient = int((w1 >> 4u) & 7u);
    vec3 c = QUAD_CORNER[face * 4 + corner];
    int ua = QUAD_UAXIS[face];
    int va = QUAD_VAXIS[face];
    float a = c[ua] * w;
    float b = c[va] * h;
    vec3 off = c;
    off[ua] = a;
    off[va] = b;
    // Partial-height cubes (snow layers): word3 lowers the top / shortens the sides.
    uint w3 = q.w;
    if (face == 0) {
        off.y -= float(w3 & 15u) / 8.0;
    } else if (face >= 2 && (w3 & 240u) != 0u) {
        off.y *= float((w3 >> 4u) & 15u) / 8.0;
    }
    // Region-local on all three axes (3D regions of 256^3 blocks; aOrigin = the region's render origin).
    localPos = vec3(float(w0 & 255u), float((w0 >> 8u) & 1023u), float((w0 >> 18u) & 255u)) + off;
    float u0 = float(orient & 1);
    float v0 = float((orient >> 1) & 1);
    bool swap = (orient & 4) != 0;
    vec2 du = swap ? vec2(0.0, 1.0 - 2.0 * v0) : vec2(1.0 - 2.0 * u0, 0.0);
    vec2 dv = swap ? vec2(1.0 - 2.0 * u0, 0.0) : vec2(0.0, 1.0 - 2.0 * v0);
    uv = vec2(u0, v0) + a * du + b * dv;
    nrm = QUAD_NORMAL[face];
    float light = float((w2 >> (uint(corner) * 8u)) & 255u) / 255.0;
    flags = vec4(0.0, float((w1 >> 7u) & 1u), float((w1 >> 8u) & 1u), light);
    layer = float((w1 >> 9u) & 65535u);
}

// FastLOD pulled quads (MmsLodQuadCodec): aOrigin.w < -1.5. Same corner tables;
// half-block y/w/h, and four octahedral corner normals when smooth. UVs tile
// once per block, anchored to the block grid (region-local position) and
// oriented like native chunk faces — see MmsLodQuadCodec.texCoord.
const float LOD_U_SIGN[6] = float[6](1.0, 1.0, -1.0, 1.0, -1.0, 1.0);
const float LOD_V_SIGN[6] = float[6](1.0, -1.0, -1.0, -1.0, -1.0, -1.0);
vec3 lodOctDecode(uint p) {
    vec2 e = vec2(float(p & 255u), float((p >> 8u) & 255u)) / 254.0 * 2.0 - 1.0;
    vec3 n = vec3(e.x, 1.0 - abs(e.x) - abs(e.y), e.y);
    if (n.y < 0.0) {
        vec2 s = vec2(n.x >= 0.0 ? 1.0 : -1.0, n.z >= 0.0 ? 1.0 : -1.0);
        n.xz = (1.0 - abs(n.zx)) * s;
    }
    return normalize(n);
}

void pullLodQuad(out vec3 localPos, out vec2 uv, out vec3 nrm, out vec4 flags, out float layer) {
    int qi = gl_VertexID >> 2;
    int corner = gl_VertexID & 3;
    uvec4 q = texelFetch(u_quads, qi);
    uint w0 = q.x;
    uint w1 = q.y;
    float x = float(w0 & 511u) - 8.0;
    float z = float((w0 >> 9u) & 511u) - 8.0;
    float y = float((w0 >> 18u) & 2047u) * 0.5;
    int face = int((w0 >> 29u) & 7u);
    if (face > 5) { face = 0; corner = 0; } // garbage record: collapse to a zero-area point
    float w = float(w1 & 63u) * 0.5;
    float h = float((w1 >> 6u) & 2047u) * 0.5;
    layer = float((w1 >> 17u) & 4095u);
    float alpha = float((w1 >> 29u) & 1u);
    bool smoothNormals = ((w1 >> 30u) & 1u) != 0u;
    float light = float(w1 >> 31u);
    vec3 c = QUAD_CORNER[face * 4 + corner];
    int ua = QUAD_UAXIS[face];
    int va = QUAD_VAXIS[face];
    float a = c[ua];
    float b = c[va];
    vec3 off = vec3(0.0); // LOD records hold the plane coordinate: no normal-axis offset
    off[ua] = a * w;
    off[va] = b * h;
    localPos = vec3(x, y, z) + off;
    uv = vec2(LOD_U_SIGN[face] * localPos[ua], LOD_V_SIGN[face] * localPos[va]);
    if (smoothNormals) {
        uint pairWord = corner < 2 ? q.z : q.w;
        nrm = lodOctDecode((pairWord >> (uint(corner & 1) * 16u)) & 65535u);
    } else {
        nrm = QUAD_NORMAL[face];
    }
    flags = vec4(0.0, alpha, 0.0, light);
}

// Octree LOD nodes (MmsLodQuadCodec NODE MODE, cv_lod): aOrigin.w = -(4 + level). Cell coordinates relative to
// the node origin (aOrigin.xyz, camera-relative), x/z biased by 8 and y by 1024 cells, w/h in whole cells, one
// cell = 2^level blocks. UVs tile once per block on the world grid (the node origin is block-aligned).
void pullLodNodeQuad(int level, out vec3 localPos, out vec2 uv, out vec3 nrm, out vec4 flags, out float layer) {
    int qi = gl_VertexID >> 2;
    int corner = gl_VertexID & 3;
    uvec4 q = texelFetch(u_quads, qi);
    uint w0 = q.x;
    uint w1 = q.y;
    float cs = float(1 << level);
    float x = float(int(w0 & 511u) - 8);
    float z = float(int((w0 >> 9u) & 511u) - 8);
    float y = float(int((w0 >> 18u) & 2047u) - 1024);
    int face = int((w0 >> 29u) & 7u);
    if (face > 5) { face = 0; corner = 0; } // garbage record: collapse to a zero-area point
    float w = float(w1 & 63u);
    float h = float((w1 >> 6u) & 2047u);
    layer = float((w1 >> 17u) & 4095u);
    float alpha = float((w1 >> 29u) & 1u);
    float light = float(w1 >> 31u);
    vec3 c = QUAD_CORNER[face * 4 + corner];
    int ua = QUAD_UAXIS[face];
    int va = QUAD_VAXIS[face];
    vec3 off = vec3(0.0); // the record holds the plane coordinate: no normal-axis offset
    off[ua] = c[ua] * w;
    off[va] = c[va] * h;
    localPos = (vec3(x, y, z) + off) * cs;
    uv = vec2(LOD_U_SIGN[face] * localPos[ua], LOD_V_SIGN[face] * localPos[va]);
    nrm = QUAD_NORMAL[face];
    flags = vec4(0.0, alpha, 0.0, light);
}

void main() {
    vec3 localPos;
    vec2 uv;
    vec3 nrm;
    vec4 flags;
    float layer;
    bool backFacing = false;
    if (aOrigin.w < -3.5) {
        pullLodNodeQuad(int(-aOrigin.w - 4.0 + 0.5), localPos, uv, nrm, flags, layer);
        localPos += aOrigin.xyz;
    } else if (aOrigin.w < -2.5) {
        // Unknown pulled tag (e.g. water's -3): never decode it as LOD.
        localPos = aOrigin.xyz;
        uv = vec2(0.0);
        nrm = vec3(0.0, 1.0, 0.0);
        flags = vec4(0.0);
        layer = 0.0;
    } else if (aOrigin.w < -1.5) {
        pullLodQuad(localPos, uv, nrm, flags, layer);
        localPos += aOrigin.xyz;
    } else if (aOrigin.w < 0.0) {
        pullQuad(localPos, uv, nrm, flags, layer);
        localPos += aOrigin.xyz;
        backFacing = u_cullBackQuads && flags.y < 0.5 && flags.z < 0.5
            && dot(nrm, u_viewPos - (modelMatrix * vec4(localPos, 1.0)).xyz) < 0.0;
    } else {
        localPos = aOrigin.xyz + position * aOrigin.w;
        uv = texCoord;
        nrm = normal;
        flags = aFlags;
        layer = aLayer;
        if (uv.x >= SWAY_MARK) {
            localPos += swayPlant(uv, position * aOrigin.w);
        }
    }
    gl_Position = projectionMatrix * viewMatrix * modelMatrix * vec4(localPos, 1.0);
    if (backFacing) {
        // All corners land outside the same clip plane: the rasterizer drops the quad.
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
    }
    if (u_transformUVsForItem) {
        outTexCoord = u_atlasUVOffset + uv * u_atlasUVScale;
    } else {
        outTexCoord = uv;
    }
    outNormal = nrm;
    fragPos = (modelMatrix * vec4(localPos, 1.0)).xyz;
    v_modelLinearPos = mat3(modelMatrix) * localPos;
    // Positive view-space distance — drives shadow cascade selection.
    v_viewDepth = -(viewMatrix * vec4(fragPos, 1.0)).z;
    v_isWater = flags.x;
    v_isAlphaTested = flags.y;
    v_isTranslucent = flags.z;
    v_light = flags.w;
    v_layer = layer;
}
