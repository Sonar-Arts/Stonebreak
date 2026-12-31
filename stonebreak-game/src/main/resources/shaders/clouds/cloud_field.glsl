// The clouds' columns on the GPU: reads the maps the weather library fills (native/src/weather/)
// and applies the rule it shares with the CPU to them (cloud_column.glsl). For the cloud march, the
// rain and every receiver of cloud shadows. Set by CloudUniforms.applyTo.

#include "/shaders/clouds/cloud_column.glsl"

// The pattern: RGBA8, GL_REPEAT, one noise field per epoch of weather time (CloudField::cell). The
// sky turns from one field into the next, and no field is used twice, so no layout returns.
uniform sampler2D u_cloudMap;       // the field of the even epoch under way
uniform sampler2D u_cloudMapOdd;    // ...and of the odd one
uniform vec2 u_cloudEpoch;          // how much of each there is now; squares sum to 1
// Render-space XZ + this = cloud-space XZ (it rides the wind), wrapped to the map period so it stays
// small enough for float precision.
uniform vec2 u_cloudOffset;
// The local weather: CloudLocal, world-anchored texels, GL_REPEAT (WeatherMap).
uniform sampler2D u_weatherMap;     // lift, wet, deck, instability
uniform sampler2D u_weatherMapHigh; // base, grow, mid, high
// Render-space XZ + this = world XZ, wrapped to the maps' shared period.
uniform vec2 u_worldOffset;
// Height of the ground, world-anchored cells of CLOUD_CELL blocks (TerrainRelief); 0 where unknown.
uniform sampler2D u_terrainMap;
uniform vec2 u_cloudLean;           // blocks downwind per block of height (CLOUD_SHEAR)

const float CLOUD_PERIOD = CLOUD_CELL * CLOUD_MAP_CELLS;    // what the maps wrap at, blocks

// A map through a cubic B-spline, in texels: smooth in value AND slope, so clouds and their shadows
// have no cell steps and no creases (bilinear drew a vertical crease up every cloud wall). Four
// bilinear taps, weighted, make the 4x4 spline.
vec4 cloudMapCubic(sampler2D map, vec2 texel) {
    vec2 size = vec2(textureSize(map, 0));
    vec2 p = texel - 0.5;
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 f2 = f * f, f3 = f2 * f;
    vec2 w0 = (1.0 - 3.0 * f + 3.0 * f2 - f3) / 6.0;
    vec2 w1 = (4.0 - 6.0 * f2 + 3.0 * f3) / 6.0;
    vec2 w2 = (1.0 + 3.0 * f + 3.0 * f2 - 3.0 * f3) / 6.0;
    vec2 w3 = f3 / 6.0;
    vec2 g0 = w0 + w1, g1 = w2 + w3;
    vec2 h0 = (i - 0.5 + w1 / g0) / size;   // texel centres sit at i + 0.5
    vec2 h1 = (i + 1.5 + w3 / g1) / size;
    return g0.y * (g0.x * textureLod(map, vec2(h0.x, h0.y), 0.0) + g1.x * textureLod(map, vec2(h1.x, h0.y), 0.0))
         + g1.y * (g0.x * textureLod(map, vec2(h0.x, h1.y), 0.0) + g1.x * textureLod(map, vec2(h1.x, h1.y), 0.0));
}

// The local weather at a render-space position (WeatherMap::sample).
CloudLocal cloudWeatherAt(vec2 renderXZ) {
    vec2 uv = (renderXZ + u_worldOffset) / CLOUD_PERIOD;
    vec2 texel = uv * vec2(textureSize(u_weatherMap, 0));
    vec4 t = cloudMapCubic(u_weatherMap, texel), h = cloudMapCubic(u_weatherMapHigh, texel);
    CloudLocal w;
    w.lift = t.x;
    w.wet = t.y;
    w.deck = t.z;
    w.instability = t.w;
    w.base = h.x;
    w.grow = h.y;
    w.mid = h.z;
    w.high = h.w;
    return w;
}

// The cloud over a render-space column, at the shear's pivot: what rains there (CloudField::column).
CloudColumn cloudColumnAt(vec2 xz) {
    vec2 cell = (xz + u_cloudOffset) / CLOUD_CELL;
    vec4 sum = u_cloudEpoch.x * (cloudMapCubic(u_cloudMap, cell) - 0.5)
             + u_cloudEpoch.y * (cloudMapCubic(u_cloudMapOdd, cell) - 0.5);
    CloudPattern p;
    p.broad = sum.r;
    p.fine = sum.g;
    p.type = sum.b;
    p.high = sum.a;
    return cloudResolve(cloudWeatherAt(xz), p);
}

// How far the wind shear has carried the cloud at height y downwind (render-space XZ blocks).
vec2 cloudLeanAt(float y) {
    return u_cloudLean * (y - CLOUD_SHEAR_PIVOT);
}

// The terrain surface under render-space xz.
float cloudGroundAt(vec2 renderXZ) {
    return textureLod(u_terrainMap, (renderXZ + u_worldOffset) / CLOUD_PERIOD, 0.0).r;
}

// Blocks over which the ground cuts a cloud off.
const float CLOUD_GROUND_FADE = 6.0;

// How much of the cloud at height y is clear of ground at height `ground`.
float cloudGroundClip(float ground, float y) {
    return smoothstep(ground - CLOUD_GROUND_FADE, ground, y);
}

// Extinction per block of solid cloud, toward the eye: fair, raining, storming.
float cloudSigma(float wet, float storm) {
    return mix(mix(0.060, 0.085, wet), 0.120, storm);
}

// Share of it the light meets on its way in: what a droplet scatters aside is mostly not lost, so
// light gets deeper than sight. Rain clouds take in more of it, with cloudSigma 3.6 times as much and
// storms 5 (Schneider plots gains of 3 to 9), which is what darkens them and leaves fair cloud white.
float cloudAbsorption(float wet, float storm) {
    return mix(mix(0.14, 0.36, wet), 0.36, storm);
}
