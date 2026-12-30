// The cloud's body, after Andrew Schneider's "Real-Time Volumetric Cloudscapes" (GPU Pro 7;
// SIGGRAPH 2015): low-frequency Perlin-Worley noise, shaped by a height profile for the kind of
// cloud and cut by the coverage, makes the billows; high-frequency Worley noise then eats into their
// edges, wispy at the base and billowy above it.
//
// The columns are cloud_field.glsl's. The march draws this; rain reads where its underside is, so it
// falls from the cloud that is drawn. Set by CloudUniforms.applyShapeTo.

#include "/shaders/clouds/cloud_field.glsl"

uniform sampler3D u_shapeNoise;     // Perlin-Worley: R = 4 billows a tile, G = 2
uniform sampler3D u_detailNoise;    // Worley fBm
uniform sampler2D u_curlNoise;      // 2D curl noise (x, z) in [-1, 1]
// How far each noise has moved through the clouds, blocks: up, so they slowly boil, and along the
// wind, so the billows never meet the pattern of the clouds the same way twice.
uniform vec2 u_shapeDrift;          // along x, and up
uniform float u_detailRise;
uniform float u_detailMean;         // the detail noise's mean, read in its place by DETAIL_MEAN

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

// What a sample is for: light samples need the density alone, with the detail noise's mean in its
// place; so do far ones, where a pixel spans several of its texels, but they are seen; or read it all.
const int DETAIL_LIGHT = 0;
const int DETAIL_MEAN = 1;
const int DETAIL_FULL = 2;

// Erosion leaves a cloud's fringe thin; this makes a crisp surface of it.
const float DENSITY_SCALE = 7.0;
// Noise above the coverage's floor that is full density: a crisp surface instead of a soft fog.
const float SHAPE_EDGE = 0.06;
// How deep the creases between puffs are cut into the billows, and the detail noise into the edges of
// what is left (0.1 is some ten blocks).
const float PUFF_CARVE = 1.00;
const float DETAIL_EROSION = 0.20;
// How far the billows of a closed deck and of rain cloud are filled up: nothing is cut through those.
const float CLOSED = 0.45;
// Rain cloud is closed only below: between these height fractions it parts into towers, which the noise
// shapes, down to this cover.
const vec2 TOWERS = vec2(0.20, 0.50);
const float TOWER_COVER = 0.62;
// The curl noise bends the lookups by this many blocks, so billows do not lie on the noise's
// lattice and wisps swirl like turbulent air.
const float SHAPE_CURL = 18.0;
const float DETAIL_CURL = 12.0;
// The cloud's base is this much thinner than its top (Schneider: less density at the base).
const float BASE_DENSITY = 0.45;
// The high clouds: altocumulus heads 48 blocks apart; cirrus fibres, along the wind and across it.
const float HIGH_TILE = 192.0;
const float HIGH_SIGMA = 0.020;
const float FIBRE_ALONG = 1536.0;
const float FIBRE_ACROSS = 192.0;
const float FIBRE_CURL = 24.0;
const float FIBRE_TRAIL = 3.0;
const float FIBRE_SIGMA = 0.004;
const float FIBRE_EDGE = 0.35;

struct CloudSample {
    float density;  // 0 = clear air
    float height;   // 0 at the cloud's base, 1 at its top
    float sigma;    // extinction per block at density 1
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
    float high;     // of a site up there: CloudColumn.high; 0 below
    vec2 xz;        // cloud-space position its noise is read at
    vec2 curl;
    vec2 at;        // render-space position whose ground cuts it off
};

CloudSite cloudSiteAt(vec2 u) {
    CloudColumn c = cloudColumnAt(u);
    CloudSite s;
    s.cover = c.cover;
    s.wet = c.wet;
    s.storm = c.storm;
    s.deck = c.deck;
    s.rain = c.rain;
    s.high = c.high;
    s.top = c.top;
    s.bottom = c.base;
    s.xz = u + u_cloudOffset;
    s.at = u;
    s.curl = textureLod(u_curlNoise, s.xz / CURL_TILE, 0.0).rg;
    return s;
}

// The site cache (CloudSiteCache): cloudSiteAt once a frame on two grids around the camera, side by
// side in one texture, near (fine) and far. Positions are at the shear's pivot.
uniform bool u_siteCacheOn;
uniform sampler2D u_siteCacheA;     // cover, bottom, top, rain cloud
uniform sampler2D u_siteCacheB;     // storm less deck (never both), high clouds, curl xz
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
    s.high = b.y;
    s.curl = b.zw;
    s.rain = 0.0;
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
    if (y > CLOUD_SLAB_TOP) {
        s.cover = abs(s.high);
        s.bottom = CLOUD_HIGH_BOTTOM;
        s.top = CLOUD_HIGH_TOP;
        s.wet = s.storm = s.deck = 0.0;
    } else {
        s.high = 0.0;
    }
    return s;
}

// How much of the noise there is at height fraction h (0 = base, 1 = top): the guide's three height
// gradients. Stratus is a thin even sheet, cumulus is widest low down and narrows into heads, and
// cumulonimbus keeps its body most of the way up.
float cloudProfile(CloudSite s, float h) {
    float heap = smoothstep(CLOUD_STRATUS, 0.6 * CLOUD_CUMULUS, s.top - s.bottom) * (1.0 - s.wet);
    float dome = mix(0.55, 0.18, heap);
    return smoothstep(0.0, mix(0.20, 0.12, heap), h) * (1.0 - max(h - dome, 0.0) / (1.0 - dome));
}

// Mip level that filters a noise volume down to `footprint` blocks. Explicit, because a raymarch has
// no usable screen derivatives.
float noiseLod(sampler3D noise, float tile, float footprint) {
    return log2(max(footprint * float(textureSize(noise, 0).x) / tile, 1.0));
}

// The billows at a point of a cloud, 0..1 with 1 the middle of one.
float cloudBillows(CloudSite s, float y, float footprint) {
    vec3 q = vec3(s.xz.x - u_shapeDrift.x, y - u_shapeDrift.y, s.xz.y)
            + vec3(s.curl.x, 0.5 * (s.curl.x - s.curl.y), s.curl.y) * SHAPE_CURL;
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

// The noise, 0..1, of the high clouds at a point: rows of small heads where s.high says altocumulus,
// long fibres combed by the wind where it says cirrus.
float highBillows(CloudSite s, float y, float footprint) {
    vec3 q = vec3(s.xz.x + u_shapeDrift.x, y, s.xz.y);
    if (s.high > 0.0) {
        q += vec3(s.curl.x, 0.0, s.curl.y) * SHAPE_CURL;
        return textureLod(u_shapeNoise, q / HIGH_TILE, noiseLod(u_shapeNoise, HIGH_TILE, footprint)).r;
    }
    // A fibre trails off downwind as it falls. Two sets of them cross, so they do not lie in parallel lines.
    q.xz += s.curl * FIBRE_CURL + (CLOUD_HIGH_TOP - y) * vec2(FIBRE_TRAIL, 0.0);
    float lod = noiseLod(u_shapeNoise, FIBRE_ACROSS, footprint);
    float a = textureLod(u_shapeNoise, vec3(q.x / FIBRE_ALONG, q.y / FIBRE_ACROSS, q.z / FIBRE_ACROSS), lod).r;
    float b = textureLod(u_shapeNoise, vec3((q.x + q.z) / (2.0 * FIBRE_ALONG), q.y / FIBRE_ACROSS + 0.5,
            (q.x - q.z) / (2.0 * FIBRE_ACROSS)), lod).r;
    return 0.5 * (a + b) + 0.1;
}

// The cloud at height y over `s`, one pixel `footprint` blocks across there. `covered` is false where
// there is no cloud near, so the march may stride.
CloudSample cloudBodyAt(CloudSite s, float y, float footprint, int detail, out bool covered) {
    CloudSample o;
    o.density = 0.0;
    bool high = s.high != 0.0;
    o.sigma = !high ? cloudSigma(s.wet, s.storm) : s.high > 0.0 ? HIGH_SIGMA : FIBRE_SIGMA;
    float h = (y - s.bottom) / (s.top - s.bottom);
    o.height = clamp(h, 0.0, 1.0);
    covered = false;
    if (s.cover <= 0.0 || h <= 0.0 || h >= 1.0) return o;
    float profile = high ? 4.0 * h * (1.0 - h) : cloudProfile(s, h);
    // The guide's steps: noise times the height gradient, and the coverage is the floor it must clear.
    float towers = s.wet * smoothstep(TOWERS.x, TOWERS.y, h);
    float closed = CLOSED * max(s.deck, s.wet - towers);
    float floorAt = 1.0 - mix(s.cover, min(s.cover, TOWER_COVER), towers);
    float carve = PUFF_CARVE * (high ? 0.15 : 1.0 - closed);
    if (profile * (1.0 + 0.5 * carve) <= floorAt) return o;
    float clip = cloudGroundClip(cloudGroundAt(s.at), y);
    if (clip <= 0.0) return o;
    float billows = high ? highBillows(s, y, footprint)
            : mix(cloudBillows(s, y, footprint), 1.0, closed);
    float d = billows * profile - floorAt;
    covered = d > -0.5 * carve * profile;
    if (!covered) return o;

    bool fibres = s.high < 0.0;
    // Too far inside the surface the puffs change nothing.
    if (!fibres && d < 0.6 * carve + DETAIL_EROSION + SHAPE_EDGE) {
        vec3 q = vec3(s.xz.x, y - u_detailRise, s.xz.y) + vec3(s.curl.x, 0.0, s.curl.y) * SHAPE_CURL;
        d += carve * profile * (puffs(textureLod(u_detailNoise, q / PUFF_TILE + 0.21,
                noiseLod(u_detailNoise, PUFF_TILE, footprint)).r) - puffs(u_detailMean));
    }
    if (d > 0.0 && d < DETAIL_EROSION + SHAPE_EDGE) {
        float n = u_detailMean;
        if (detail == DETAIL_FULL) {
            vec3 q = vec3(s.xz.x, y - u_detailRise, s.xz.y)
                    + vec3(s.curl.x, 0.0, s.curl.y) * (DETAIL_CURL * (1.0 - 0.7 * o.height));
            n = textureLod(u_detailNoise, q / DETAIL_TILE, noiseLod(u_detailNoise, DETAIL_TILE, footprint)).r;
        }
        // Wisps (the noise) at the very base, billows (its inverse) above.
        d -= DETAIL_EROSION * mix(n, 1.0 - puffs(n), fibres ? 0.0 : clamp(o.height * 6.0, 0.0, 1.0));
    }
    // Cirrus has no surface: it is a veil that thickens.
    d = clamp(d / (fibres ? FIBRE_EDGE : SHAPE_EDGE), 0.0, 1.0);
    o.density = clip * d * mix(BASE_DENSITY, 1.0, smoothstep(0.0, 0.4, o.height));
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
