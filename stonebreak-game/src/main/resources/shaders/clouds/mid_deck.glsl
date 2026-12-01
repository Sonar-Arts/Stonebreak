// The mid deck: altostratus and altocumulus, a thin band of cloud above the
// low clouds (MidDeck.java). Include after cloud_field.glsl, cloud_shape.glsl
// and cloud_layers.glsl. Visual only: it rains nothing and casts no shadow on
// the ground, so nothing on the CPU mirrors it. Its uniforms come from
// CloudUniforms.applyMidDeckTo.
//
// Two kinds of cloud, mixed by a noise kilometres across:
//  - altostratus, a smooth sheet. It forms where a whole layer of air is lifted
//    gently, so it has no billows, only slow changes in thickness and a ragged
//    underside;
//  - altocumulus, a field of cloudlets. A thin layer cooled from above turns
//    over in small cells, with cloud where the air rises and gaps where it
//    sinks. Wind shear lines the cells up into rolls across the wind.
// Each kind has its own thickness and density, and only the finished densities
// are mixed. Mixing their heights would tilt one sheet into the other, the
// smear the low clouds once had.
//
// Virga (virgaAt): pale trails of ice that fall from the thick parts of the
// deck and sublimate before they reach the ground.

uniform vec4 u_midDeckOptics;   // altostratus and altocumulus extinction per block, albedo, thinnest deck (blocks)
uniform vec3 u_midDeckCover;    // threshold with no bias, shift per unit of coverage bias, edge
uniform vec4 u_midDeckTiles;    // cover, patches (cloud-space blocks); cloudlets, rolls across the wind (wind frame)
uniform vec2 u_midDeckSlice;    // wind-frame distance over which the noise slice moves one tile
uniform float u_midDeckShadow;  // most optical depth it adds to a low cloud's sun ray
uniform vec4 u_virga;           // shortest and longest trail (blocks), extinction per block in a streak, albedo
uniform vec2 u_virgaWet;        // moisture from which it forms; how far short of rain it has gone
uniform float u_virgaHook;      // blocks the lowest point of a trail is swept upwind, beyond the lean

// The underside of altostratus rises and sinks by up to this share of its
// thickness, in tufts this many blocks across.
const float MID_DECK_RAGGED = 0.35;
const float MID_DECK_RAGGED_TILE = 192.0;
// A cloudlet at its full size is this many blocks thick, about half its width:
// altocumulus are flattened.
const float MID_DECK_CLOUDLET = 24.0;
// Finer puffs raise and lower the cell noise by half this much, so a cloudlet
// is a small heap with a frayed rim instead of one smooth pebble. Added both
// ways, so it changes their shape and not how much sky they cover. The puffs
// repeat over this many blocks, which the larger cells hide.
const float MID_DECK_FRAY = 0.45;
const float MID_DECK_FRAY_TILE = 96.0;
// Cell noise above the gaps at which a cloudlet is solid.
const float MID_DECK_CELL_EDGE = 0.35;
// Cell noise below which the air between cloudlets is clear, where the deck is
// thinnest and where it is fullest: the cloudlets grow together as it fills in.
const float MID_DECK_GAP_THIN = 0.62;
const float MID_DECK_GAP_FULL = 0.22;
// Curl noise bends the rows (blocks at full curl, over a tile four times the
// low clouds'), so they wander like real ones instead of lying on a lattice.
const float MID_DECK_CURL = 28.0;
// How much of its area a cloudlet field covers, for the shadow's average.
const float MID_DECK_CELL_FILL = 0.55;
// The average of either kind's vertical profile over its thickness.
const float MID_DECK_PROFILE_MEAN = 0.6;

// How thick the deck must be (MidDeckSite.thick) to drop virga at all, and for
// it to be full.
const float VIRGA_THICK_LO = 0.35;
const float VIRGA_THICK_HI = 0.55;
// Moisture over which it fades in.
const float VIRGA_WET_EDGE = 0.05;
// It falls in shafts some 50 to 100 blocks across with clear air between them,
// where this noise is high. A deck that rained down everywhere at once would
// be an even haze, with no trails to see.
const float VIRGA_SHAFT_TILE = 384.0;
const float VIRGA_SHAFT_LO = 0.5;
const float VIRGA_SHAFT_HI = 0.62;
// Shafts repeat with that tile, so their slice through the noise drifts a tile
// over this distance (it divides the map period, like every tile here).
const float VIRGA_SHAFT_DRIFT = 3072.0;
// Each shaft is combed into streaks a few blocks wide: the cirrus's fibres,
// turned upright. Two sets, one of them laid out on the diagonal, cross and
// fray each other, so neither one's lattice shows.
const float VIRGA_FIBRE_TILE = 48.0;
const float VIRGA_FIBRE_DIAGONAL = 96.0;
// A streak keeps its place this far down before the noise along it repeats.
const float VIRGA_FIBRE_LENGTH = 384.0;
// Fibre noise above which there is ice, at the top of a trail and at its tip:
// the streaks thin out, then end, as they sublimate.
const float VIRGA_FIBRE_TOP = 0.38;
const float VIRGA_FIBRE_TIP = 0.66;
const float VIRGA_FIBRE_EDGE = 0.14;
// Share of a shaft that streaks fill at its top. Once a pixel is wider than a
// streak (from VIRGA_BLUR_LO to VIRGA_BLUR_HI blocks), the shaft takes this
// average: thresholding noise already blurred to its mean would change how
// long and dense the trails look with distance.
const float VIRGA_FIBRE_FILL = 0.6;
const float VIRGA_BLUR_LO = 3.0;
const float VIRGA_BLUR_HI = 10.0;
// A march step can span many streaks. One reading per step would make a pixel
// hit or miss them by its dither, and the dither pattern showed as a mesh over
// the trails. So the streaks, the only part this fine, are read this many times
// along each step and averaged.
const int VIRGA_FIBRE_TAPS = 4;
// Trails start this far up inside the cloud, so none begins at a visible edge.
const float VIRGA_ROOT = 12.0;

// What varies slowly across the deck: read once per march step, then reused by
// the step's short sun march, whose samples are close by.
struct MidDeckSite {
    float amount;   // 0..1: how much cloud; 0 = clear, and the rest is not filled in
    float thick;    // 0..1: from the thinnest deck to the whole band
    float cells;    // 0 = altostratus, 1 = altocumulus
    float rolls;    // 0 = round cloudlets, 1 = rolls across the wind
    vec2 warp;      // bend of the cloudlets' lookup (blocks)
};

// One slice of the shape noise at cloud-space c, spread over `tile` blocks, as
// turrets and billows (its G and R), through a cubic B-spline (four bilinear
// taps, as cloudMapCubic). Spread this wide a texel is tens of blocks across,
// and plain filtering changes slope at every texel's edge. Altostratus is so
// smooth that those edges drew straight lines across it.
vec2 midDeckBroad(vec2 c, float tile, float slice) {
    float n = float(textureSize(u_shapeNoise, 0).x);
    vec2 p = c / tile * n - 0.5;
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 f2 = f * f, f3 = f2 * f;
    vec2 w0 = (1.0 - 3.0 * f + 3.0 * f2 - f3) / 6.0;
    vec2 w1 = (4.0 - 6.0 * f2 + 3.0 * f3) / 6.0;
    vec2 w2 = (1.0 + 3.0 * f + 3.0 * f2 - 3.0 * f3) / 6.0;
    vec2 w3 = f3 / 6.0;
    vec2 g0 = w0 + w1, g1 = w2 + w3;
    vec2 h0 = (i - 0.5 + w1 / g0) / n;   // texel centres sit at i + 0.5
    vec2 h1 = (i + 1.5 + w3 / g1) / n;
    return g0.y * (g0.x * textureLod(u_shapeNoise, vec3(h0.x, slice, h0.y), 0.0).gr
                 + g1.x * textureLod(u_shapeNoise, vec3(h1.x, slice, h0.y), 0.0).gr)
         + g1.y * (g0.x * textureLod(u_shapeNoise, vec3(h0.x, slice, h1.y), 0.0).gr
                 + g1.x * textureLod(u_shapeNoise, vec3(h1.x, slice, h1.y), 0.0).gr);
}

// Cover of the deck over render-space xz, and the two large-scale noises it was
// made from (rg = turrets and billows of the cover tile, ba = of the patch tile).
float midDeckCover(vec2 xz, out vec4 broad) {
    vec2 c = xz + u_cloudOffset;
    broad.rg = midDeckBroad(c, u_midDeckTiles.x, 0.43);
    broad.ba = midDeckBroad(c, u_midDeckTiles.y, 0.79);
    float noise = 0.6 * broad.r + 0.4 * broad.b;
    float threshold = u_midDeckCover.x - u_midDeckCover.y * cloudWeatherAt(xz).x;
    return smoothstep(threshold, threshold + u_midDeckCover.z, noise);
}

// How thick the deck is, 0..1 of the way from its thinnest to the whole band:
// thickest in its heart, and never the same over a whole sky.
float midDeckThick(float amount, vec4 broad) {
    return amount * mix(0.35, 1.0, broad.a);
}

// Which kind it is: 0 = altostratus, 1 = altocumulus.
float midDeckKind(vec4 broad) {
    return smoothstep(0.4, 0.6, broad.g);
}

// How much extinction of a full-density cloudlet a deck of `amount` gives its
// cloudlets: they thin out only at its very edge.
float midDeckCloudletShare(float amount) {
    return smoothstep(0.0, 0.3, amount);
}

MidDeckSite midDeckSite(vec2 xz) {
    MidDeckSite s;
    vec4 broad;
    s.amount = midDeckCover(xz, broad);
    s.thick = 0.0;
    s.cells = 0.0;
    s.rolls = 0.0;
    s.warp = vec2(0.0);
    if (s.amount <= 0.0) return s;
    s.thick = midDeckThick(s.amount, broad);
    s.cells = midDeckKind(broad);
    s.rolls = smoothstep(0.45, 0.7, broad.b);
    if (s.cells > 0.0) {
        s.warp = textureLod(u_curlNoise, (xz + u_cloudOffset) / (u_curlTile * 4.0), 0.0).rg * MID_DECK_CURL;
    }
    return s;
}

// Cell noise (1 at a cell's heart, 0 between cells) over render-space xz.
float midDeckCells(MidDeckSite s, vec2 xz, float footprint) {
    vec2 c = xz + u_cloudOffset + s.warp;
    vec2 w = vec2(u_windFrame.x * c.x + u_windFrame.y * c.y, u_windFrame.x * c.y - u_windFrame.y * c.x);
    float slice = w.x / u_midDeckSlice.x + w.y / u_midDeckSlice.y;
    float tile = u_midDeckTiles.z;
    float lod = noiseLod(u_detailNoise, tile / u_windFrame.z, footprint);
    // Two lookups blended, never one lookup whose stretch is blended: the
    // coordinates run to thousands, so a changing stretch would sweep the
    // pattern through whole tiles.
    float v = 0.0;
    if (s.rolls < 1.0) v += (1.0 - s.rolls) * textureLod(u_detailNoise, vec3(w.x / tile, slice, w.y / tile), lod).r;
    if (s.rolls > 0.0) {
        v += s.rolls * textureLod(u_detailNoise, vec3(w.x / tile, slice + 0.5, w.y / u_midDeckTiles.w), lod).r;
    }
    return v;
}

// How solid a cloudlet is (0..1) where the cell noise is `cell`.
float midDeckFill(MidDeckSite s, float cell) {
    float gap = mix(MID_DECK_GAP_THIN, MID_DECK_GAP_FULL, s.amount);
    return clamp((cell - gap) / MID_DECK_CELL_EDGE, 0.0, 1.0);
}

// Half the thickness of altostratus, blocks: it is centred on the band.
float midDeckSheetHalf(MidDeckSite s) {
    return 0.5 * mix(u_midDeckOptics.w, u_midDeckTop - u_midDeckBottom, s.thick);
}

// Optical depth straight down through a deck of these parts, on average: the
// cover without its cloudlets.
float midDeckDepth(float amount, float thick, float cells) {
    float sheet = u_midDeckOptics.x * amount * mix(u_midDeckOptics.w, u_midDeckTop - u_midDeckBottom, thick);
    float cloudlets = u_midDeckOptics.y * midDeckCloudletShare(amount) * MID_DECK_CELL_FILL * MID_DECK_CLOUDLET;
    return mix(sheet, cloudlets, cells) * MID_DECK_PROFILE_MEAN;
}

struct MidDeckSample {
    float ext;      // extinction per block
    float above;    // optical depth of the deck straight above, for skylight
};

// The deck at render-space p, whose slow part is `s`. `detail` adds the ragged
// underside and the cloudlets' puffs, which the sun march does without.
MidDeckSample midDeckAt(MidDeckSite s, vec3 p, float footprint, bool detail) {
    MidDeckSample o;
    o.ext = 0.0;
    o.above = 0.0;
    float band = u_midDeckTop - u_midDeckBottom;
    float y = p.y - 0.5 * (u_midDeckBottom + u_midDeckTop);
    if (s.amount <= 0.0 || abs(y) > 0.5 * band) return o;

    if (s.cells < 1.0) {
        float top = midDeckSheetHalf(s);
        float base = -top;
        if (detail) {
            vec2 c = p.xz + u_cloudOffset;
            float tuft = textureLod(u_detailNoise, vec3(c.x, p.y, c.y) / MID_DECK_RAGGED_TILE,
                    noiseLod(u_detailNoise, MID_DECK_RAGGED_TILE, footprint)).r;
            base += MID_DECK_RAGGED * 2.0 * top * (1.0 - tuft);
        }
        float h = (y - base) / (top - base);
        float density = smoothstep(0.0, 0.35, h) * (1.0 - smoothstep(0.65, 1.0, h));
        float ext = (1.0 - s.cells) * u_midDeckOptics.x * s.amount;
        o.ext += ext * density;
        o.above += ext * MID_DECK_PROFILE_MEAN * clamp(top - y, 0.0, 2.0 * top);
    }
    if (s.cells > 0.0) {
        float cell = midDeckCells(s, p.xz, footprint);
        if (detail) {
            vec2 c = p.xz + u_cloudOffset + s.warp;
            cell += MID_DECK_FRAY * (textureLod(u_detailNoise, vec3(c.x, p.y, c.y) / MID_DECK_FRAY_TILE,
                    noiseLod(u_detailNoise, MID_DECK_FRAY_TILE, footprint)).r - 0.5);
        }
        float fill = midDeckFill(s, cell);
        if (fill > 0.0) {
            // A lens: the square root rounds its rim as a real cloudlet's is.
            float top = 0.5 * mix(u_midDeckOptics.w, MID_DECK_CLOUDLET, sqrt(fill));
            float density = fill * (1.0 - smoothstep(0.4, 1.0, abs(y) / top));
            float ext = s.cells * u_midDeckOptics.y * midDeckCloudletShare(s.amount);
            o.ext += ext * density;
            o.above += ext * fill * MID_DECK_PROFILE_MEAN * clamp(top - y, 0.0, 2.0 * top);
        }
    }
    return o;
}

// Optical depth the deck puts between a low cloud at p and the light along
// unit direction `dir`. One reading of the deck where the ray crosses it,
// spread over the slant through it. Only the cover is read, not the cloudlets:
// the sun's half-degree disc and the light scattered through the deck blur its
// shadow by far more than a cloudlet over the gap between the layers.
float midDeckShadow(vec3 p, vec3 dir) {
    if (!u_midDeckOn || dir.y <= 0.0 || p.y >= u_midDeckBottom) return 0.0;
    float middle = 0.5 * (u_midDeckBottom + u_midDeckTop);
    vec4 broad;
    float amount = midDeckCover((p + dir * ((middle - p.y) / dir.y)).xz, broad);
    if (amount <= 0.0) return 0.0;
    return min(midDeckDepth(amount, midDeckThick(amount, broad), midDeckKind(broad)) / dir.y, u_midDeckShadow);
}

// Virga at render-space p, whose pixel is `footprint` blocks across, averaged
// over the march step `stride` (a vector along the ray): its extinction per
// block. `deckDepth` is the optical depth straight up through
// the deck it hangs from.
//
// Everything is read at the point in the middle of the deck the ice fell from.
// A trail therefore bends as one piece, and always hangs from cloud that is
// there. That point lies downwind of p: below the deck the wind is slower, so
// falling ice lags behind its cloud. First comes the lean every cloud has, then
// a hook that grows with the square of the fall (MidDeck.VIRGA_HOOK).
float virgaAt(vec3 p, vec3 stride, float footprint, out float deckDepth) {
    deckDepth = 0.0;
    float middle = 0.5 * (u_midDeckBottom + u_midDeckTop);
    float fallen = middle - p.y;
    if (fallen <= 0.0) return 0.0;
    float hook = fallen / (middle - u_virgaBottom);
    vec2 root = p.xz + cloudLeanAt(middle) - cloudLeanAt(p.y) + u_cloudWindDir * (u_virgaHook * hook * hook);
    vec2 c = root + u_cloudOffset;

    // Moist enough, but not enough to rain. Read first: most of the sky is
    // neither, and stops here. The moisture is the one storms form from
    // (cloudStorminess), not u_weatherMap's alone, which is only the bias.
    float wet = textureLod(u_cloudMap, c / (u_cloudCell * vec2(textureSize(u_cloudMap, 0))), 0.0).g
            + cloudWeatherAt(root).y;
    float rain = u_cloudWetSplits.y;
    float formed = smoothstep(u_virgaWet.x, u_virgaWet.x + VIRGA_WET_EDGE, wet)
            * (1.0 - smoothstep(rain - u_virgaWet.y, rain, wet));
    if (formed <= 0.0) return 0.0;
    float shaftNoise = textureLod(u_shapeNoise, vec3(c.x / VIRGA_SHAFT_TILE, (c.x + c.y) / VIRGA_SHAFT_DRIFT,
            c.y / VIRGA_SHAFT_TILE), 0.0).r;
    float shaft = smoothstep(VIRGA_SHAFT_LO, VIRGA_SHAFT_HI, shaftNoise);
    if (shaft <= 0.0) return 0.0;
    // Longer the moister the air, and shorter at a shaft's edge: its tips end
    // at different heights instead of along one level.
    float reach = clamp((wet - u_virgaWet.x) / (rain - u_virgaWet.y - u_virgaWet.x), 0.0, 1.0);
    float trail = max(mix(u_virga.x, u_virga.y, reach) * mix(0.7, 1.0, shaft), u_virga.x);
    // Every underside is at or above the band's, so no trail this long gets lower than this.
    if (u_midDeckBottom - p.y > trail) return 0.0;

    MidDeckSite s = midDeckSite(root);
    float thick = smoothstep(VIRGA_THICK_LO, VIRGA_THICK_HI, s.thick);
    if (thick <= 0.0) return 0.0;
    float underside = middle - mix(midDeckSheetHalf(s), 0.5 * MID_DECK_CLOUDLET, s.cells);
    float down = (underside - p.y) / trail;      // 0 at the underside, 1 at the tip
    if (down >= 1.0 || underside - p.y < -VIRGA_ROOT) return 0.0;
    // Altocumulus drops its trails from the cloudlets, not from the gaps between them.
    float source = s.cells > 0.0
            ? mix(1.0, smoothstep(0.0, 0.4, midDeckFill(s, midDeckCells(s, root, footprint))), s.cells) : 1.0;
    if (source <= 0.0) return 0.0;

    float t = max(down, 0.0);
    // The streaks fall: the detail noise's own rise carries them down. It wraps
    // once per detail tile, so dividing by that tile keeps the wrap whole.
    float along = p.y / VIRGA_FIBRE_LENGTH + u_detailRise / u_detailTile;
    float lod = noiseLod(u_detailNoise, VIRGA_FIBRE_TILE, footprint);
    float floorAt = mix(VIRGA_FIBRE_TOP, VIRGA_FIBRE_TIP, t);
    // How the point in the deck moves along the step: across with the ray, and
    // along the bend of the trail as the ray climbs.
    vec2 bend = u_cloudLean + u_cloudWindDir * (2.0 * u_virgaHook * hook / (middle - u_virgaBottom));
    vec2 move = stride.xz - bend * stride.y;
    float streak = 0.0;
    for (int i = 0; i < VIRGA_FIBRE_TAPS; i++) {
        vec2 q = c + move * ((float(i) + 0.5) / float(VIRGA_FIBRE_TAPS) - 0.5);
        float fibres = 0.5 * (textureLod(u_detailNoise, vec3(q.x / VIRGA_FIBRE_TILE, along, q.y / VIRGA_FIBRE_TILE), lod).r
                + textureLod(u_detailNoise, vec3((q.x + q.y) / VIRGA_FIBRE_DIAGONAL, along + 0.5,
                        (q.x - q.y) / VIRGA_FIBRE_DIAGONAL), lod).r);
        // Two independent noises averaged bunch up around the middle, which would
        // leave every streak half-formed: the spread is restored, as for the turrets.
        fibres = 0.5 + (fibres - 0.5) * 1.414;
        streak += smoothstep(floorAt, floorAt + VIRGA_FIBRE_EDGE, fibres);
    }
    streak /= float(VIRGA_FIBRE_TAPS);
    streak = mix(streak, VIRGA_FIBRE_FILL * (1.0 - t), smoothstep(VIRGA_BLUR_LO, VIRGA_BLUR_HI, footprint));

    deckDepth = midDeckDepth(s.amount, s.thick, s.cells);
    return u_virga.z * formed * shaft * thick * source * streak * (1.0 - t * t)
            * smoothstep(-VIRGA_ROOT, 0.0, underside - p.y);
}
