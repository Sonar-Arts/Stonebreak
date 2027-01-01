// The cloud's body, after Andrew Schneider's "Real-Time Volumetric Cloudscapes" (GPU Pro 7;
// SIGGRAPH 2015): low-frequency Perlin-Worley noise, shaped by a height profile for the kind of
// cloud and cut by the coverage, makes the billows; high-frequency Worley noise then eats into their
// edges, wispy at the base and billowy above it.
//
// The columns are cloud_field.glsl's. The march draws this; rain reads where its underside is, so it
// falls from the cloud that is drawn. Set by CloudUniforms.applyShapeTo.

#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_layers.glsl"

uniform sampler3D u_shapeNoise;     // Perlin-Worley: R = 4 billows a tile, G = 2
uniform sampler3D u_detailNoise;    // Worley fBm
uniform sampler2D u_curlNoise;      // 2D curl noise (x, z) in [-1, 1]
// How far each noise has moved through the clouds, blocks: up, so they slowly boil, and along the
// wind, so the billows never meet the pattern of the clouds the same way twice.
uniform vec2 u_shapeDrift;          // along x, and up
uniform float u_detailRise;
uniform float u_detailMean;         // the detail noise's mean, read in its place by DETAIL_MEAN
uniform vec2 u_cloudSpan;           // heights between which all low cloud lies this frame (WeatherMap::span)

// Blocks a tile of each noise spans. All divide the maps' period (12288), so nothing jumps where the
// offset wraps. The turned one lies along the wind, WIND_FRAME units a block (small integers, so it
// too wraps with the maps): about 370 blocks a tile. The two together repeat nowhere in sight.
const float SHAPE_TILE = 512.0;
const float SHAPE_TILE_TURNED = 1536.0;
const vec2 WIND_FRAME = vec2(4.0, 1.0);
const float DETAIL_TILE = 32.0;
// The detail noise once more, larger: the guide's three finer Worley octaves of the base noise, puffs
// of 32, 16 and 8 blocks on billows of a hundred and fifty.
const float PUFF_TILE = 128.0;
const float CURL_TILE = 384.0;
// The puffs are read no finer than this, blocks: the noise's creases are sharp as a knife, and showed as bright hairlines.
const float PUFF_SOFT = 7.0;

// What a sample is for: light samples need the density alone, with the detail noise's mean in its
// place; so do far ones, where a pixel spans several of its texels, but they are seen; or read it all.
const int DETAIL_LIGHT = 0;
const int DETAIL_MEAN = 1;
const int DETAIL_FULL = 2;

// Erosion leaves a cloud's fringe thin; this makes a crisp surface of it.
const float DENSITY_SCALE = 7.0;
// Noise above the coverage's floor that is full density: a surface instead of a fog, but a soft one.
const float SHAPE_EDGE = 0.12;
// A cloud's surface is mist one sees into: this share of its density at the very edge, all of it this deep in (0.1 is some
// ten blocks). For the eye alone: the light meets the whole of it, so no cloud is lit or shades otherwise for it. A size in
// blocks, so from afar the same edge is sharp.
const float MIST = 0.12;
const float MIST_DEPTH = 0.32;
// ...and of a storm's cloud, which is heavier.
const float MIST_STORM = 0.30;
const float MIST_STORM_DEPTH = 0.20;
// How deep the creases between puffs are cut into the billows, and the detail noise into the edges of
// what is left (0.1 is some ten blocks).
const float PUFF_CARVE = 1.10;
const float DETAIL_EROSION = 0.20;
// A cloud's base goes from none to all of it within a few blocks, too steep for the carving to move: it hangs by so many
// blocks less in the creases between puffs, and between the detail noise's.
const float BASE_LUMPS = 12.0;
const float BASE_LUMPS_FINE = 2.0;
// The billows' noise over the coverage's floor at the rim of their round bodies, out where the puffs stand on them,
// and in the thick of one.
const float BILLOW_RIM = -0.30;
const float BILLOW_CORE = 0.30;
// How far the billows of a closed deck are filled up: nothing is cut through it.
const float CLOSED = 0.45;
// The least floor the noise must clear at the foot of rain cloud, however full its cover, and the height fraction by
// which it is gone: only the billows reach down to its base, so it hangs in lobes, not as a flat ceiling.
const float LOBES = 0.35;
const float LOBES_TOP = 0.30;
// Rain cloud is one body only below: between these height fractions it parts into towers, which the noise
// shapes, down to this cover.
const vec2 TOWERS = vec2(0.20, 0.50);
const float TOWER_COVER = 0.62;
// The curl noise bends the lookups by this many blocks, so billows do not lie on the noise's
// lattice and wisps swirl like turbulent air.
const float SHAPE_CURL = 18.0;
const float DETAIL_CURL = 12.0;
// The cloud's base is this much thinner than its top (Schneider: less density at the base).
const float BASE_DENSITY = 0.45;
// The thin layers: altocumulus heads 64 blocks apart, which altostratus fuses into a veil; cirrus fibres,
// along the wind and across it.
const float HEADS_TILE = 256.0;
// ...which gather into groups, the same noise larger: this much of a head's noise is its group's.
const float HEAD_GROUPS_TILE = 768.0;
const float HEAD_GROUPS = 0.60;
const float HEADS_SIGMA = 0.020;
const float SHEET_SIGMA = 0.008;
const float SHEET_CLOSED = 0.70;
const float FIBRE_ALONG = 1536.0;
const float FIBRE_ACROSS = 192.0;
const float FIBRE_CURL = 24.0;
const float FIBRE_TRAIL = 3.0;
const float FIBRE_SIGMA = 0.004;
const float FIBRE_EDGE = 0.35;
// Their noise is read this much finer than other cloud's: so thin, they fade away when it is blurred.
const float FIBRE_SHARP = 0.4;
// The wind is stronger up there: they run ahead of the low clouds, this many times u_shapeDrift.
const float HIGH_WIND = 2.0;

struct CloudSample {
    float density;  // 0 = clear air
    float height;   // 0 at the cloud's base, 1 at its top
    float sigma;    // extinction per block at density 1
    float wet;      // what it is made of: rain cloud, thundercloud
    float storm;
    float inside;   // how deep in the billow it is, 0 = outside its round body, 1 = in the thick of it: the guide's
                    // density at a low level of detail
    float solid;    // the share of its density the eye meets: less near its surface (MIST)
    float bulge;        // 1 where it bulges out, 0 in a crease: how much of the sky it sees (told of a storm's cloud only)
};

// What does not change up a column: resolved once for every sample along it.
struct CloudSite {
    float cover;
    float bottom;
    float top;
    float wet;
    float storm;
    float deck;
    float rain;
    float mid;      // cover of the thin layers over it
    float high;
    float storms;   // which storms may stand over it (stormsAt)
    vec2 xz;        // cloud-space position its noise is read at
    vec2 at;        // render-space position whose ground cuts it off
};

// The storms (cloud_storm.glsl).
uniform int u_stormCount;           // 0 where a shader has no use for them
float stormsAt(vec2 u);
float stormClear(vec3 p, vec3 dir, float bend);

CloudSite cloudSiteAt(vec2 u) {
    CloudColumn c = cloudColumnAt(u);
    CloudSite s;
    s.cover = c.cover;
    s.wet = c.wet;
    s.storm = c.storm;
    s.deck = c.deck;
    s.rain = c.rain;
    s.mid = c.mid;
    s.high = c.high;
    s.top = c.top;
    s.bottom = c.base;
    s.storms = stormsAt(u);
    s.xz = u + u_cloudOffset;
    s.at = u;
    return s;
}

// The site cache (CloudSiteCache): cloudSiteAt once a frame on two grids around the camera, side by
// side in one texture, near (fine) and far. Positions are at the shear's pivot.
uniform bool u_siteCacheOn;
uniform sampler2D u_siteCacheA;     // cover, bottom, top, rain cloud
uniform sampler2D u_siteCacheB;     // storm less deck (never both), the thin layers' covers, storms
uniform vec4 u_siteCacheOrigin;     // xy = the near grid's (0, 0) corner, zw = the far one's (render space)
uniform vec2 u_siteCacheSpan;       // blocks a side: near, far
uniform float u_siteCacheTexels;    // texels a side
// Share of the near grid, in from its edge, over which it fades into the far one.
const float SITE_CACHE_BLEND = 0.05;

bool cloudSiteCached(vec2 u, out CloudSite s) {
    float h = 0.5 / u_siteCacheTexels;
    vec2 f = (u - u_siteCacheOrigin.zw) / u_siteCacheSpan.y;
    if (min(min(f.x, f.y), min(1.0 - f.x, 1.0 - f.y)) < h) return false;
    vec2 n = (u - u_siteCacheOrigin.xy) / u_siteCacheSpan.x;
    float edge = min(min(n.x, n.y), min(1.0 - n.x, 1.0 - n.y));
    vec2 uvFar = vec2(0.5 + 0.5 * clamp(f.x, h, 1.0 - h), clamp(f.y, h, 1.0 - h));
    vec2 uv = uvFar;
    float w = 0.0;
    if (edge >= h) {
        uv = vec2(0.5 * clamp(n.x, h, 1.0 - h), clamp(n.y, h, 1.0 - h));
        w = smoothstep(h, SITE_CACHE_BLEND, edge);
    }
    bool blend = w > 0.0 && w < 1.0;
    vec4 a = textureLod(u_siteCacheA, uv, 0.0), b;
    if (blend) a = mix(textureLod(u_siteCacheA, uvFar, 0.0), a, w);
    b = textureLod(u_siteCacheB, uv, 0.0);
    if (blend) b = mix(textureLod(u_siteCacheB, uvFar, 0.0), b, w);
    s.cover = a.x;
    s.bottom = a.y;
    s.top = a.z;
    s.wet = a.w;
    s.storm = max(b.x, 0.0);
    s.deck = max(-b.x, 0.0);
    s.mid = b.y;
    s.high = b.z;
    s.rain = 0.0;
    // A number of storms, not an amount: never filtered.
    s.storms = u_stormCount > 0 ? texelFetch(u_siteCacheB, ivec2(uv * vec2(textureSize(u_siteCacheB, 0))), 0).a : 0.0;
    s.xz = u + u_cloudOffset;
    s.at = u;
    return true;
}

// The site of the cloud at height y over render-space column xz: where the wind shear carried it
// from. The ground that cuts it off is the one under xz.
CloudSite cloudSiteAtHeight(vec2 xz, float y) {
    vec2 u = xz - cloudLeanAt(y);
    CloudSite s;
    if (!u_siteCacheOn || !cloudSiteCached(u, s)) s = cloudSiteAt(u);
    s.at = xz;
    return s;
}

// Blocks s along p + s * dir + (0, bend * s * s, 0) with certainly no cloud in them: the air under the lowest base, between the tops and the
// thin layers, and over those, clear of the storms. 0 where there may be some.
float cloudClear(vec3 p, vec3 dir, float bend) {
    float lo = -1e5, hi = 1e5;
    if (p.y < u_cloudSpan.x) {
        hi = u_cloudSpan.x;
    } else if (p.y <= u_cloudSpan.y) {
        return 0.0;
    } else if (p.y < CLOUD_MID_BOTTOM) {
        lo = u_cloudSpan.y;
        hi = CLOUD_MID_BOTTOM;
    } else if (p.y <= CLOUD_MID_TOP) {
        return 0.0;
    } else if (p.y < CLOUD_HIGH_BOTTOM) {
        lo = max(u_cloudSpan.y, CLOUD_MID_TOP);
        hi = CLOUD_HIGH_BOTTOM;
    } else if (p.y <= CLOUD_HIGH_TOP) {
        return 0.0;
    } else {
        lo = max(u_cloudSpan.y, CLOUD_HIGH_TOP);
    }
    float clear = min(min(cloudRise(hi - p.y, dir.y, bend), cloudFall(p.y - lo, dir.y, bend)), 1e5);
    return u_stormCount > 0 ? min(clear, stormClear(p, dir, bend)) : clear;
}

// Which way the curl noise bends the lookups at a cloud-space position.
vec2 cloudCurl(vec2 xz) {
    return textureLod(u_curlNoise, xz / CURL_TILE, 0.0).rg;
}

// Height fraction over which a flat cloud's base is whole; a heap's sooner.
const float BASE_RAMP = 0.20;

// How much of the noise there is at height fraction h (0 = base, 1 = top): the guide's three height
// gradients. Stratus is a thin even sheet, cumulus is widest low down and narrows into heads, and
// cumulonimbus keeps its body most of the way up. foot = the height fraction its base is taken at (baseFoot).
float cloudProfile(CloudSite s, float h, float foot) {
    float heap = smoothstep(CLOUD_STRATUS, 0.6 * CLOUD_CUMULUS, s.top - s.bottom) * (1.0 - s.wet);
    float tower = smoothstep(CLOUD_CUMULUS, CLOUD_CUMULUS + CLOUD_TOWERING, s.top - s.bottom);
    float dome = mix(0.55, mix(0.18, 0.34, tower), heap);
    return smoothstep(0.0, mix(BASE_RAMP, 0.12, heap), foot) * (1.0 - max(h - dome, 0.0) / (1.0 - dome));
}

// Mip level that filters a noise volume down to `footprint` blocks. Explicit, because a raymarch has
// no usable screen derivatives.
float noiseLod(sampler3D noise, float tile, float footprint) {
    return log2(max(footprint * float(textureSize(noise, 0).x) / tile, 1.0));
}

// How solid cloud is to the eye where its carved noise stands d over its surface.
float solidAt(float d, float storm) {
    return mix(mix(MIST, MIST_STORM, storm), 1.0, smoothstep(0.0, mix(MIST_DEPTH, MIST_STORM_DEPTH, storm), d));
}

// The billows at a point of a cloud, 0..1 with 1 the middle of one.
float cloudBillows(vec2 xz, vec2 curl, float y, float footprint) {
    vec3 q = vec3(xz.x - u_shapeDrift.x, y - u_shapeDrift.y, xz.y)
            + vec3(curl.x, 0.5 * (curl.x - curl.y), curl.y) * SHAPE_CURL;
    float small = textureLod(u_shapeNoise, q / SHAPE_TILE, noiseLod(u_shapeNoise, SHAPE_TILE, footprint)).r;
    // A second lattice, turned with the wind and of another size.
    vec3 w = vec3(WIND_FRAME.x * q.x + WIND_FRAME.y * q.z, WIND_FRAME.x * q.y,
            WIND_FRAME.x * q.z - WIND_FRAME.y * q.x) / SHAPE_TILE_TURNED;
    float big = textureLod(u_shapeNoise, w + 0.37, noiseLod(u_shapeNoise, SHAPE_TILE_TURNED / WIND_FRAME.x, footprint)).g;
    // Two independent noises mixed crowd toward the middle: their spread is restored.
    return clamp(0.5 + (0.5 * (small + big) - 0.5) * 1.414, 0.0, 1.0);
}

// Worley noise as round puffs with sharp creases between them, 0..1: a cone round each point made a dome.
float puffs(float worley) {
    return worley * (2.0 - worley);
}

// The noise, 0..1, of altocumulus at a point: small heads, in groups.
float headBillows(vec3 q, vec2 curl, float footprint) {
    q.xz += curl * SHAPE_CURL;
    float head = textureLod(u_shapeNoise, q / HEADS_TILE, noiseLod(u_shapeNoise, HEADS_TILE, footprint)).r;
    float group = textureLod(u_shapeNoise, q / HEAD_GROUPS_TILE + 0.43, noiseLod(u_shapeNoise, HEAD_GROUPS_TILE, footprint)).r;
    // As in cloudBillows, the spread the mix loses is restored: 1 / length(0.6, 0.4).
    return clamp(0.5 + (mix(head, group, HEAD_GROUPS) - 0.5) * 1.39, 0.0, 1.0);
}

// ...and of cirrus: long fibres combed by the wind.
float fibreBillows(vec3 q, vec2 curl, float footprint) {
    // A fibre trails off downwind as it falls. Two sets of them cross, so they do not lie in parallel lines.
    q.xz += curl * FIBRE_CURL + (CLOUD_HIGH_TOP - q.y) * vec2(FIBRE_TRAIL, 0.0);
    float lod = noiseLod(u_shapeNoise, FIBRE_ACROSS, footprint);
    float a = textureLod(u_shapeNoise, vec3(q.x / FIBRE_ALONG, q.y / FIBRE_ACROSS, q.z / FIBRE_ACROSS), lod).r;
    float b = textureLod(u_shapeNoise, vec3((q.x + q.z) / (2.0 * FIBRE_ALONG), q.y / FIBRE_ACROSS + 0.5,
            (q.x - q.z) / (2.0 * FIBRE_ACROSS)), lod).r;
    return 0.5 * (a + b) + 0.1;
}

// The height fraction at which the base of the cloud over `s` is taken at height y: lower than its own where the base
// is drawn up into a crease.
float baseFoot(CloudSite s, vec2 curl, float y, float footprint, int detail) {
    float height = s.top - s.bottom, up = y - s.bottom;
    if (detail == DETAIL_LIGHT || up > BASE_RAMP * height + BASE_LUMPS + BASE_LUMPS_FINE) return up / height;
    vec3 q = vec3(s.xz.x, 0.5 * y - u_detailRise, s.xz.y) + vec3(curl.x, 0.0, curl.y) * SHAPE_CURL;
    float puff = textureLod(u_detailNoise, q / PUFF_TILE + 0.21, noiseLod(u_detailNoise, PUFF_TILE, max(footprint, PUFF_SOFT))).r;
    float fine = detail == DETAIL_FULL
            ? textureLod(u_detailNoise, q / DETAIL_TILE + 0.67, noiseLod(u_detailNoise, DETAIL_TILE, footprint)).r : u_detailMean;
    return max(up - BASE_LUMPS * (1.0 - puffs(puff)) - BASE_LUMPS_FINE * (1.0 - puffs(fine)), 0.0) / height;
}

// d less what the high-frequency noise eats out of the cloud's edge: wisps (the noise) at its very base,
// billows (its inverse) above. h = height through the cloud, wisps = 1 where it is wisps all through.
float cloudErode(float d, vec2 xz, vec2 curl, float y, float h, float wisps, float footprint, int detail) {
    float n = u_detailMean;
    if (detail == DETAIL_FULL) {
        vec3 q = vec3(xz.x, y - u_detailRise, xz.y) + vec3(curl.x, 0.0, curl.y) * (DETAIL_CURL * (1.0 - 0.7 * h));
        n = textureLod(u_detailNoise, q / DETAIL_TILE, noiseLod(u_detailNoise, DETAIL_TILE, footprint)).r;
    }
    return d - DETAIL_EROSION * mix(n, 1.0 - puffs(n), (1.0 - wisps) * clamp(h * 6.0, 0.0, 1.0));
}

// d with the creases between puffs cut in, `carve` deep where the profile is whole, and then its edge eroded.
float cloudCarve(float d, float carve, float profile, vec2 xz, vec2 curl, float y, float h, float footprint, int detail) {
    // Too far inside the surface the puffs change nothing.
    if (d < 0.6 * carve + DETAIL_EROSION + SHAPE_EDGE) {
        vec3 q = vec3(xz.x, y - u_detailRise, xz.y) + vec3(curl.x, 0.0, curl.y) * SHAPE_CURL;
        d += carve * profile * (puffs(textureLod(u_detailNoise, q / PUFF_TILE + 0.21,
                noiseLod(u_detailNoise, PUFF_TILE, max(footprint, PUFF_SOFT))).r) - puffs(u_detailMean));
    }
    if (d > 0.0 && d < DETAIL_EROSION + SHAPE_EDGE) d = cloudErode(d, xz, curl, y, h, 0.0, footprint, detail);
    return d;
}

#include "/shaders/clouds/cloud_storm.glsl"

// A thin layer between two heights at height y over `s`; its density goes into o.
void thinBodyAt(CloudSite s, float y, float cover, float bottom, float top, bool fibres, float footprint, int detail,
        inout CloudSample o, inout bool covered) {
    if (cover <= 0.0 || y <= bottom || y >= top) return;
    float h = (y - bottom) / (top - bottom);
    float profile = 4.0 * h * (1.0 - h);
    float floorAt = 1.0 - cover;
    if (profile <= floorAt) return;
    vec2 curl = cloudCurl(s.xz);
    vec3 q = vec3(s.xz.x - HIGH_WIND * u_shapeDrift.x, y, s.xz.y);
    float sheet = smoothstep(CLOUD_HEADS_COVER, CLOUD_SHEET_COVER, cover);
    float billows = fibres ? fibreBillows(q, curl, FIBRE_SHARP * footprint) : mix(headBillows(q, curl, footprint), 1.0, SHEET_CLOSED * sheet);
    float d = billows * profile - floorAt;
    if (d <= -0.05) return;
    covered = true;
    o.inside = smoothstep(BILLOW_RIM, BILLOW_CORE, d);
    if (d > 0.0 && d < DETAIL_EROSION + SHAPE_EDGE) d = cloudErode(d, s.xz, curl, y, h, fibres ? 1.0 : 0.0, footprint, detail);
    // Cirrus has no surface: it is a veil that thickens.
    d = clamp(d / (fibres ? FIBRE_EDGE : SHAPE_EDGE), 0.0, 1.0) * cloudGroundClip(cloudGroundAt(s.at), y);
    if (d <= 0.0) return;
    o.density = d * mix(BASE_DENSITY, 1.0, smoothstep(0.0, 0.4, h));
    o.height = h;
    o.sigma = fibres ? FIBRE_SIGMA : mix(HEADS_SIGMA, SHEET_SIGMA, sheet);
    o.wet = o.storm = 0.0;
}

// The low cloud at height y over `s`.
void lowBodyAt(CloudSite s, float y, float footprint, int detail, inout CloudSample o, inout bool covered) {
    float h = (y - s.bottom) / (s.top - s.bottom);
    if (s.cover <= 0.0 || h <= 0.0 || h >= 1.0) return;
    float profile = cloudProfile(s, h, h);
    // The guide's steps: noise times the height gradient, and the coverage is the floor it must clear.
    float towers = s.wet * smoothstep(TOWERS.x, TOWERS.y, h);
    float closed = CLOSED * s.deck;
    float floorAt = 1.0 - mix(s.cover, min(s.cover, TOWER_COVER), towers);
    floorAt = max(floorAt, LOBES * s.wet * (1.0 - smoothstep(0.0, LOBES_TOP, h)));
    float carve = PUFF_CARVE * (1.0 - closed);
    if (profile * (1.0 + 0.5 * carve) <= floorAt) return;
    float clip = cloudGroundClip(cloudGroundAt(s.at), y);
    if (clip <= 0.0) return;
    vec2 curl = cloudCurl(s.xz);
    profile = cloudProfile(s, h, baseFoot(s, curl, y, footprint, detail));
    float d = mix(cloudBillows(s.xz, curl, y, footprint), 1.0, closed) * profile - floorAt;
    if (d <= -0.5 * carve * profile) return;
    covered = true;
    float inside = smoothstep(BILLOW_RIM, BILLOW_CORE, d);
    d = cloudCarve(d, carve, profile, s.xz, curl, y, h, footprint, detail);
    if (d <= 0.0) return;
    o.density = clip * min(d / SHAPE_EDGE, 1.0) * mix(BASE_DENSITY, 1.0, smoothstep(0.0, 0.4, h));
    o.height = h;
    o.sigma = cloudSigma(s.wet, s.storm);
    o.solid = solidAt(d, s.storm);
    o.inside = inside;
    o.wet = s.wet;
    o.storm = s.storm;
}

// The cloud at height y over `s`, one pixel `footprint` blocks across there. `covered` is false where
// there is no cloud near, so the march may stride.
CloudSample cloudBodyAt(CloudSite s, float y, float footprint, int detail, out bool covered) {
    CloudSample o = CloudSample(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0);
    covered = false;
    lowBodyAt(s, y, footprint, detail, o, covered);
    if (o.density > 0.0) return o;
    if (s.storms > 0.0) stormBodyAt(s.storms, s.xz - u_cloudOffset, y, footprint, detail, o, covered);
    if (o.density > 0.0) return o;
    if (y < CLOUD_HIGH_BOTTOM) thinBodyAt(s, y, s.mid, CLOUD_MID_BOTTOM, CLOUD_MID_TOP, false, footprint, detail, o, covered);
    else thinBodyAt(s, y, s.high, CLOUD_HIGH_BOTTOM, CLOUD_HIGH_TOP, true, footprint, detail, o, covered);
    return o;
}

// Extinction per block at a sample.
float extinction(CloudSample s) {
    return s.sigma * s.density * DENSITY_SCALE;
}

// Density from which a cloud reads as its underside: below it, rain hangs in clear air.
const float UNDERSIDE_DENSITY = 0.1;
// Blocks between the samples that look for it, before bisection refines them.
const float UNDERSIDE_STEP = 5.0;
const int UNDERSIDE_MAX_STEPS = 48;
const int UNDERSIDE_REFINE = 3;
// cloudUnderside where no cloud is drawn over the column.
const float NO_UNDERSIDE = -1.0;

// Altitude of the underside of the cloud over `s`: the lowest point where it is drawn solid.
// NO_UNDERSIDE where the noise carved the column clear, as at a cloud's thin fringe: nothing is
// drawn there for rain to fall from.
float cloudUnderside(CloudSite s, float footprint) {
    if (s.cover <= 0.0) return NO_UNDERSIDE;
    int steps = min(int(ceil((s.top - s.bottom) / UNDERSIDE_STEP)), UNDERSIDE_MAX_STEPS);
    bool covered;
    for (int i = 0; i <= steps; i++) {
        float y = min(s.bottom + float(i) * UNDERSIDE_STEP, s.top);
        if (cloudBodyAt(s, y, footprint, DETAIL_FULL, covered).density < UNDERSIDE_DENSITY) continue;
        if (i == 0) return y;
        float below = y - UNDERSIDE_STEP, above = y;
        for (int k = 0; k < UNDERSIDE_REFINE; k++) {
            float mid = 0.5 * (below + above);
            if (cloudBodyAt(s, mid, footprint, DETAIL_FULL, covered).density < UNDERSIDE_DENSITY) below = mid;
            else above = mid;
        }
        return above;
    }
    return NO_UNDERSIDE;
}
