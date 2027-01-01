// Cloud field on the GPU: the raw noise map plus the rule that resolves it
// into columns under the local weather, and the terrain that bends it. Shared
// by the cloud raymarch and every receiver of cloud shadows. The rules mirror
// those of libstonebreak (native/src/game/weather/clouds.cpp, relief.cpp) — change
// them together. Every number they use arrives as a uniform from
// CloudUniforms, so the tuning lives only in stonebreak/weather.h.

// RGBA8, GL_REPEAT, the noise of the sky, which depends on neither weather nor time. Texel (i, j)
// holds cloud-space cell (i, j) modulo the map size. The cumulus noise comes in three sizes, each
// a pair of fields that turn into each other as the clouds live and die (CloudField.Life).
uniform sampler2D u_cloudMap;       // R, B = heap pair, G = wetness, A = organisation (CloudField.raw)
uniform sampler2D u_cloudMapLife;   // R, G = cloud pair, B, A = puff pair (CloudField.rawLife)
uniform vec4 u_cloudLife;           // cos, sin of the heaps' turn, then of the clouds'
uniform vec2 u_cloudLifePuff;       // cos, sin of the puffs'
// Shares of heaps, clouds and puffs on a stable, an ordinary and an unstable day (CloudField.sizeMix).
uniform vec3 u_cloudSizesStable;
uniform vec3 u_cloudSizesOrdinary;
uniform vec3 u_cloudSizesUnstable;
uniform float u_cloudSizeSpread;
uniform vec2 u_cloudStature;        // height of fair-weather clouds on a stable and an unstable day
uniform vec4 u_cloudLift;           // of the base, blocks: least, most, per instability, per wetness bias
uniform float u_cloudLiftFairWetness;
uniform float u_cloudCeiling;       // no low cloud above this
// Render-space XZ + this = cloud-space XZ, wrapped to the map period so it
// stays small enough for float precision.
uniform vec2 u_cloudOffset;
uniform float u_cloudCell;          // blocks per cell
uniform float u_cloudVoxel;         // vertical quantum, blocks
uniform float u_cloudThreshold;     // coverage noise where cloud starts at zero coverage bias
uniform float u_cloudBiasSpan;      // how far one unit of coverage bias moves it
uniform float u_cloudEdge;          // noise range from wisp to full density
uniform float u_cloudDomeRamp;      // noise range over which a system masses
uniform vec2 u_cloudBuildRamp;      // noise range from flat to full height, on a stable and an unstable day
uniform float u_cloudOrganisation;  // share of the organisation (the A channel) in unorganised coverage
// Organised systems (CloudField.organised): x = organisation share when fully
// organised, y/z = organisation channel from scattered to organised, w = how
// far a fair-weather system organises.
uniform vec4 u_cloudOrganised;
uniform vec2 u_cloudOrganisedLift;  // coverage, wetness an organised storm gains
uniform float u_cloudCellWetness;   // share of the cumulus in a scattered system's wetness
uniform float u_cloudTowerRamp;     // wetness range from storm floor to full tower
uniform vec3 u_cloudWetSplits;      // stratus max, nimbostratus min, cumulonimbus min
// Per type, indexed by CloudType ordinal.
uniform vec4 u_cloudTypeBase;
uniform vec4 u_cloudTypeHeight;
uniform vec4 u_cloudTypeSigma;
uniform vec4 u_cloudTypeAlbedo;
uniform vec4 u_cloudTypeRain;       // rain or snow a full, grown column drops
uniform float u_cloudTypeBlend;     // wetness range over which one type fades into the next
uniform float u_cloudSmallRain;     // share of that the smallest cloud drops

// A temperature inversion's lid over the low clouds (Inversion.java), and the
// stratocumulus cells under it (CloudCells.java, R8, GL_REPEAT, bilinear).
uniform sampler2D u_cloudCells;
uniform float u_cloudCellsTile;     // blocks per repeat
uniform vec4 u_inversion;           // inversion: onset, full; moisture: where the lid starts to break, and has broken
uniform vec4 u_inversionShape;      // lid altitude, relief under it, coverage noise a full deck starts at, edge height share
uniform vec4 u_inversionOpen;       // inversion from which cells close, are closed; coverage bias: open below, closed above
uniform vec2 u_inversionHole;       // cell noise from which an open cell thins out, and is clear

// Local weather (WeatherMap): coverage, wetness and inversion bias, instability. World-anchored
// texels, GL_REPEAT, bilinear.
uniform sampler2D u_weatherMap;
uniform float u_weatherTexel;       // blocks per texel
// Render-space XZ + this = world XZ, wrapped to the maps' shared period.
uniform vec2 u_worldOffset;
// Terrain relief (TerrainRelief), world-anchored cells of u_cloudCell blocks:
// R = height; and RGBA = pile-up, baked steering shift x, z (blocks), steer.
uniform sampler2D u_terrainMap;
uniform sampler2D u_terrainFlowMap;
uniform float u_flowClipSink;
uniform vec2 u_flowCover;   // converge, pile-up coverage
uniform vec2 u_flowPass;    // mass from which cloud starts to ride over ground, and fully does
// Wind shear (CloudField.SHEAR): the cloud at height y is the field drawn
// downwind by u_cloudLean * (y - u_cloudLeanPivot) blocks, so towers lean with
// the wind and their tops trail ahead of their bases. The 2D column queries
// (cloudColumnAt, ClientWeather.columnAt on the CPU) are the cloud at the
// pivot altitude, the cumulus base, where rain and its fog start.
uniform vec2 u_cloudLean;       // blocks downwind per block of height
uniform float u_cloudLeanPivot; // altitude with no lean

struct CloudColumn {
    float density;  // 0 = clear
    float base;     // first block of cloud
    float top;      // block above the last
    float reach;    // top before snapping to voxels: smooth, for shadows
    float build;    // 0..1: how far the column has grown toward its type's height
    float sigma;    // extinction per block at this density
    float albedo;
    float wet;      // wetness with the weather bias applied
    float deck;     // 0..1: how far an inversion has levelled it into a stratocumulus deck
    float lid;      // altitude of that deck's top here
    float lift;     // how far its base sits from its type's, blocks (rain clouds only ever higher)
    float stature;  // height of fair-weather cloud here against its type's
    float growth;   // 0..1: the cloud here is fading (0), standing (0.5) or growing (1)
    int type;
};

// CloudType.weights: how much of each type a column holds, indexed by
// CloudType ordinal; sums to 1.
vec4 cloudTypeWeights(float wet) {
    float b = u_cloudTypeBlend;
    float cu = smoothstep(-b, b, wet - u_cloudWetSplits.x);
    float ns = smoothstep(-b, b, wet - u_cloudWetSplits.y);
    float cb = smoothstep(-b, b, wet - u_cloudWetSplits.z);
    return vec4(cu * (1.0 - ns), 1.0 - cu, ns * (1.0 - cb), cb);
}

int cloudTypeOf(float wetness) {
    if (wetness >= u_cloudWetSplits.z) return 3; // CUMULONIMBUS
    if (wetness >= u_cloudWetSplits.y) return 2; // NIMBOSTRATUS
    if (wetness < u_cloudWetSplits.x) return 1;  // STRATUS
    return 0;                                    // CUMULUS
}

// CloudField.storminess: 0 below rain, 1 at storm, from the large-scale moisture.
float cloudStorminess(vec4 raw, vec4 bias) {
    return smoothstep(u_cloudWetSplits.y, u_cloudWetSplits.z, raw.g + bias.y);
}

// CloudField.wetness: a column's own wetness, which picks its type (and so
// whether it rains). `organised` and `organisedStorm` as cloudResolve has them.
float cloudWetnessOf(vec4 raw, vec4 bias, float organised, float organisedStorm) {
    float cellular = mix(raw.g, raw.r, u_cloudCellWetness);
    return mix(cellular, raw.g, organised) + u_cloudOrganisedLift.y * organisedStorm + bias.y;
}

float cloudWetness(vec4 raw, vec4 bias) {
    float organisation = smoothstep(u_cloudOrganised.y, u_cloudOrganised.z, raw.a);
    float storminess = cloudStorminess(raw, bias);
    return cloudWetnessOf(raw, bias, organisation * mix(u_cloudOrganised.w, 1.0, storminess),
            organisation * storminess);
}

// Inversion.deck: how far the stratocumulus deck has formed here, 0..1, for a
// column of wetness `wet`. Rain and storms break through the lid: the large-scale
// moisture or the column's own, whichever is wetter.
float cloudInversionDeck(vec4 raw, vec4 bias, float wet) {
    if (bias.z <= u_inversion.x) return 0.0;
    return smoothstep(u_inversion.x, u_inversion.y, bias.z)
            * (1.0 - smoothstep(u_inversion.z, u_inversion.w, max(raw.g + bias.y, wet)));
}

// Inversion.openness: 0 = closed cells, 1 = open.
float cloudInversionOpen(vec4 bias) {
    return (1.0 - smoothstep(u_inversionOpen.x, u_inversionOpen.y, bias.z))
            * (1.0 - smoothstep(u_inversionOpen.z, u_inversionOpen.w, bias.x));
}

// Inversion.lid: altitude of the deck's top at cell noise `cell`.
float cloudInversionLid(float cell, float open) {
    float lump = cell + (1.0 - 2.0 * cell) * open;
    return u_inversionShape.x - u_inversionShape.y * (1.0 - lump);
}

// CloudCells.sample: the cell noise at a cloud-space position. An explicit
// level, because it is read inside branches.
float cloudCellAt(vec2 cloudXZ) {
    return textureLod(u_cloudCells, cloudXZ / u_cloudCellsTile, 0.0).r;
}

// CloudField.lift: how far the cloud base sits from its type's, blocks.
float cloudLift(vec4 bias) {
    return clamp(u_cloudLift.z * (bias.w - 0.5) - u_cloudLift.w * (bias.y - u_cloudLiftFairWetness),
            u_cloudLift.x, u_cloudLift.y);
}

// CloudField.stature: how tall fair-weather clouds grow against their type's height.
float cloudStature(vec4 bias) {
    return mix(u_cloudStature.x, u_cloudStature.y, clamp(bias.w, 0.0, 1.0));
}

// raw: the channels of a moment (cloudRawAt): cumulus, wetness, detail, organisation.
// bias: x = coverage, y = wetness, z = inversion, w = instability, as WeatherBias. `cell` is the
// cell noise there, read only under an inversion. Mirrors CloudField.resolve.
CloudColumn cloudResolve(vec4 raw, vec4 bias, float cell) {
    CloudColumn col;
    float organisation = smoothstep(u_cloudOrganised.y, u_cloudOrganised.z, raw.a);
    float storminess = cloudStorminess(raw, bias);
    float organised = organisation * mix(u_cloudOrganised.w, 1.0, storminess);
    float organisedStorm = organisation * storminess;
    // Organising only fills in, never clears what the cumulus grew (CloudField.coverage).
    float scattered = mix(raw.r, raw.a, u_cloudOrganisation);
    float merged = mix(raw.r, raw.a, u_cloudOrganised.x);
    float coverage = scattered + organised * max(0.0, merged - scattered)
            + u_cloudOrganisedLift.x * organisedStorm;
    // The column's own wetness picks its type, and whether it rains.
    float wet = cloudWetnessOf(raw, bias, organised, organisedStorm);
    float threshold = u_cloudThreshold - u_cloudBiasSpan * bias.x;
    // Under an inversion the cover fills in (Inversion.threshold), and its open
    // cells clear (Inversion.kept). Only the density changes. Columns that rain
    // stay out of the deck.
    float deck = cloudInversionDeck(raw, bias, wet);
    float open = cloudInversionOpen(bias);
    float filled = threshold + (min(threshold, u_inversionShape.z) - threshold) * deck;
    col.density = smoothstep(filled, filled + u_cloudEdge, coverage)
            * (1.0 - deck * open * smoothstep(u_inversionHole.x, u_inversionHole.y, cell));
    col.deck = deck;
    col.lid = cloudInversionLid(cell, open);
    col.wet = wet;
    col.type = cloudTypeOf(wet);
    bool rains = col.type >= 2;
    float lift = cloudLift(bias) * (1.0 - deck);
    col.base = u_cloudTypeBase[col.type] + (rains ? max(lift, 0.0) : lift);
    float height = u_cloudTypeHeight[col.type] * (rains ? 1.0 : cloudStature(bias));
    col.lift = lift;
    col.stature = cloudStature(bias);
    col.growth = 0.5;
    if (col.type == 3) {
        float floorH = u_cloudTypeHeight[2];
        height = floorH + (height - floorH)
                * smoothstep(u_cloudWetSplits.z, u_cloudWetSplits.z + u_cloudTowerRamp, wet);
    }
    float ramp = mix(u_cloudBuildRamp.x, u_cloudBuildRamp.y, clamp(bias.w, 0.0, 1.0));
    float dome = smoothstep(threshold, threshold + ramp, coverage);
    col.build = dome * dome * (0.75 + 0.25 * raw.b);
    // Inversion.height: from its own height to the deck's.
    float tall = min(height * col.build, u_cloudCeiling - col.base);
    float capped = (col.lid - col.base) * (u_inversionShape.w + (1.0 - u_inversionShape.w) * col.density);
    tall += (capped - tall) * deck;
    float voxels = max(1.0, floor(tall / u_cloudVoxel + 0.5));
    col.top = col.base + voxels * u_cloudVoxel;
    col.reach = col.base + max(u_cloudVoxel, tall);
    col.sigma = u_cloudTypeSigma[col.type] * col.density;
    col.albedo = u_cloudTypeAlbedo[col.type];
    return col;
}

// One texture of the cloud map at a cloud-space position through a cubic B-spline: smooth in
// value AND slope, so clouds and their shadows have no cell steps and no
// creases. (Bilinear filtering is only continuous in value; its slope breaks
// at every cell edge, which drew a vertical crease up every cloud wall.)
// Four bilinear taps, weighted, make the 4x4 B-spline.
vec4 cloudMapCubic(sampler2D map, vec2 cloudXZ) {
    vec2 size = vec2(textureSize(map, 0));
    vec2 p = cloudXZ / u_cloudCell - 0.5;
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
    return g0.y * (g0.x * texture(map, vec2(h0.x, h0.y)) + g1.x * texture(map, vec2(h1.x, h0.y)))
         + g1.y * (g0.x * texture(map, vec2(h0.x, h1.y)) + g1.x * texture(map, vec2(h1.x, h1.y)));
}

// CloudField.sizeMix: weights of the heap, cloud and puff noise on a day of this instability.
vec3 cloudSizeMix(float instability) {
    float u = clamp(instability, 0.0, 1.0) * 2.0;
    vec3 k = u < 1.0 ? mix(u_cloudSizesStable, u_cloudSizesOrdinary, u)
            : mix(u_cloudSizesOrdinary, u_cloudSizesUnstable, u - 1.0);
    return k * (u_cloudSizeSpread / length(k));
}

// CloudField.mix: the channels of this moment at a cloud-space position (cumulus, wetness,
// detail, organisation), from `map`, the first texture already read there. `growth` is the
// cumulus noise's pace: 0 falling, 1 rising, 0.5 standing still (the same turn a quarter ahead).
vec4 cloudRawAt(vec4 map, vec2 cloudXZ, float instability, out float growth) {
    vec4 life = cloudMapCubic(u_cloudMapLife, cloudXZ) - 0.5;
    vec2 heaps = map.rb - 0.5;
    vec3 k = cloudSizeMix(instability);
    vec3 now = vec3(dot(heaps, u_cloudLife.xy), dot(life.xy, u_cloudLife.zw), dot(life.zw, u_cloudLifePuff));
    vec3 ahead = vec3(dot(heaps, vec2(-u_cloudLife.y, u_cloudLife.x)),
            dot(life.xy, vec2(-u_cloudLife.w, u_cloudLife.z)), dot(life.zw, vec2(-u_cloudLifePuff.y, u_cloudLifePuff.x)));
    growth = clamp(0.5 + 1.5 * dot(k, ahead), 0.0, 1.0);
    return vec4(clamp(0.5 + dot(k, now), 0.0, 1.0), map.g, clamp(0.5 + now.z, 0.0, 1.0), map.a);
}

// The relief under a render-space position; flat (zero) where none is loaded.
struct CloudRelief {
    float height;   // surface
    float pileup;   // 0..1 windward face of high ground
    vec2 shift;     // where light cloud here is drawn from, blocks
    float steer;    // 0..1 how hard the ground steers light cloud here
};

CloudRelief cloudReliefAt(vec2 renderXZ) {
    vec2 uv = (renderXZ + u_worldOffset) / (u_cloudCell * vec2(textureSize(u_terrainMap, 0)));
    vec4 f = texture(u_terrainFlowMap, uv);
    CloudRelief r;
    r.height = texture(u_terrainMap, uv).r;
    r.pileup = f.r;
    r.shift = f.gb;
    r.steer = f.a;
    return r;
}

// TerrainFlow.pileup: coverage bias from cloud clumping on a windward face.
float cloudPileup(CloudRelief r) {
    return u_flowCover.y * r.pileup;
}

// CloudField.mass: how much the cloud system here has clumped up, 0..1. Reads
// only the smooth organisation channel (organising left out, as in Java), so a
// whole cloud mass rides over a mountain or goes around it together.
float cloudMass(vec4 raw, vec4 bias) {
    float threshold = u_cloudThreshold - u_cloudBiasSpan * bias.x;
    float c = u_cloudOrganisation * raw.a + (1.0 - u_cloudOrganisation) * 0.5;
    return smoothstep(threshold, threshold + u_cloudDomeRamp, c);
}

// TerrainFlow.around: how the ground steers a cloud of `mass`, the same at
// every altitude so the cloud moves as one piece. xy = shift of the cloud-map
// lookup (blocks), z = coverage bias added.
vec3 cloudTerrainFlow(CloudRelief r, float mass) {
    float hold = 1.0 - smoothstep(u_flowPass.x, u_flowPass.y, mass);
    if (hold <= 0.0 || r.steer <= 0.0) return vec3(0.0);
    return vec3(r.shift * hold, u_flowCover.x * r.steer * hold);
}

// TerrainFlow.clip: 0 in the ground, 1 above it.
float cloudTerrainClip(CloudRelief r, float y) {
    return smoothstep(r.height - u_flowClipSink, r.height, y);
}

// The local weather at a render-space position (WeatherMap.sample).
vec4 cloudWeatherAt(vec2 renderXZ) {
    vec2 uv = (renderXZ + u_worldOffset) / (u_weatherTexel * vec2(textureSize(u_weatherMap, 0)));
    return texture(u_weatherMap, uv);
}

// The cloud over render-space column xz, smoothly filtered (no cell steps),
// under the local weather, piled up and steered around the terrain `r` there
// (ClientWeather.columnAt). `shift` is how far the terrain moved the lookup:
// sample the cloud's noise there too, so a steered cloud keeps its own billows.
CloudColumn cloudColumnOver(vec2 xz, CloudRelief r, out vec2 shift) {
    vec4 bias = cloudWeatherAt(xz) + vec4(cloudPileup(r), 0.0, 0.0, 0.0);
    vec2 cloudXZ = xz + u_cloudOffset;
    vec4 map = cloudMapCubic(u_cloudMap, cloudXZ);
    vec3 flow = cloudTerrainFlow(r, cloudMass(map, bias));
    shift = flow.xy;
    if (flow.z > 0.0) {
        map = cloudMapCubic(u_cloudMap, cloudXZ + flow.xy);
        bias.x += flow.z;
    }
    // The cells steer around mountains with the rest of the cloud.
    float cell = bias.z > u_inversion.x ? cloudCellAt(cloudXZ + flow.xy) : 0.5;
    float growth;
    vec4 raw = cloudRawAt(map, cloudXZ + flow.xy, bias.w, growth);
    CloudColumn col = cloudResolve(raw, bias, cell);
    col.growth = growth;
    return col;
}

// How far the deck has formed over render-space xz (x), and the clouds' growth there (y), for a
// column drawn from `flow` blocks away (cloudColumnOver's shift): the same values it resolves.
vec2 cloudDeckAt(vec2 xz, vec2 flow) {
    vec4 bias = cloudWeatherAt(xz);
    float growth;
    vec2 cloudXZ = xz + u_cloudOffset + flow;
    vec4 raw = cloudRawAt(cloudMapCubic(u_cloudMap, cloudXZ), cloudXZ, bias.w, growth);
    float deck = bias.z <= u_inversion.x ? 0.0 : cloudInversionDeck(raw, bias, cloudWetness(raw, bias));
    return vec2(deck, growth);
}

CloudColumn cloudColumnAt(vec2 xz, out vec2 shift) {
    return cloudColumnOver(xz, cloudReliefAt(xz), shift);
}

// How far the wind shear has carried the cloud at height y downwind (render-space XZ blocks).
vec2 cloudLeanAt(float y) {
    return u_cloudLean * (y - u_cloudLeanPivot);
}

// The terrain surface under render-space xz (one tap; cloudReliefAt reads the flow too).
float cloudGroundAt(vec2 renderXZ) {
    vec2 uv = (renderXZ + u_worldOffset) / (u_cloudCell * vec2(textureSize(u_terrainMap, 0)));
    return texture(u_terrainMap, uv).r;
}

// The column of the cloud at render-space p (leaned with its height, see
// u_cloudLean), plus `clip`: how much of it survives the ground there
// (multiply it into density).
CloudColumn cloudColumnLocal(vec3 p, out float clip, out vec2 shift) {
    vec2 xz = p.xz - cloudLeanAt(p.y);
    CloudRelief r = cloudReliefAt(xz);
    clip = cloudTerrainClip(r, p.y);
    return cloudColumnOver(xz, r, shift);
}

// CloudColumn.precipitation: rain or snow falling from a column, 0..1.
float cloudPrecipitation(CloudColumn c) {
    if (c.density <= 0.0) return 0.0;
    return c.density * dot(cloudTypeWeights(c.wet), u_cloudTypeRain)
            * mix(u_cloudSmallRain, 1.0, c.build);
}
