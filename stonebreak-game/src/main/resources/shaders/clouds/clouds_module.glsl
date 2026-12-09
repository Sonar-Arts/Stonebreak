// Stonebreak's clouds as a module of the engine's volumetrics pass (Open Mason cx_volume_*,
// /shaders/volume/volume_common.glsl; CloudRenderer builds the pass from this file). The pass
// marches the slab of low clouds, bakes the light volume the samples are lit from, accumulates
// over frames and composites; this file says what the clouds are and how they look.
//
// The density is built up in layers:
//  - the cloud map says where clouds are, which type and how far each has grown
//    (cloud_field.glsl), smoothly filtered so nothing follows the grid, under the local
//    weather and pushed by the terrain;
//  - a vertical profile per type: cumulus have flat bases and domed tops, stratus are thin
//    sheets, nimbostratus thick decks with ragged undersides, and cumulonimbus are towers with
//    near-vertical walls and flattened tops;
//  - 3D Perlin-Worley noise breaks the body into billows, and finer Worley noise frays its
//    edges: wisps at the base, cauliflower at the top (cloud_shape.glsl).
// Light: the optical depth toward the sun and toward the sky comes from the pass's light
// volume (it was a short march toward the sun and two probes upward at every sample; the
// volume carries a shadow across the whole slab, so a tower shades the clouds far downstream
// of it). On it: a two-lobe Henyey-Greenstein phase (the silver lining toward the sun),
// octaves of multiple scattering (why thick cloud is white, not black) and "powder" darkening
// of creases.
//
// Each sample takes the sunlight that reaches its own height (CloudSunlight, baked per frame
// into u_keyLightLut): a cloud kilometres up sees the sun for a while after it has set on the
// ground, lit from below in red, the high cloud last.
//
// In the golden hour the warm sunlight is seen mostly toward the sun. Cloud droplets scatter
// forward, so the low, dim, reddened beam lines the clouds near the sun in gold, and the
// clouds opposite send back far less of it. There the blue dusk sky lights them instead, and
// they read pastel pink to grey (sunsetFalloff). Haze and skylight follow the sky behind each
// cloud, gold only where it is gold (sunset_fog.glsl).
//
// Above the slab hangs the mid deck (mid_deck.glsl, marchMidDeck): a thin band of altostratus
// and altocumulus with clear air between it and the low clouds, and pale trails of virga under
// its thick parts. Deck and virga are this module's own layers (volBefore / volAfter): marched
// after the slab when seen from within or below it, and before it from above. Above both, a
// high cirrus layer (cirrusLayer).
//
// The pass links this three ways (CloudRenderer), and draws with the cheapest that fits the
// sky. NO_INVERSION leaves out an inversion's deck, where the weather has none; DECK_FLIP adds
// the deck's sunset cross-fade (a second light in the light volume), needed only near the
// horizon.

#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shape.glsl"
#include "/shaders/clouds/clouds_entry.glsl"
#include "/shaders/clouds/mid_deck.glsl"

// C2 (VOL_QUALITY_LOW) stands the detail noise's mean in for it once a pixel spans this many
// of its texels: nearer, its texels are still about a pixel and carry real edges.
const float DETAIL_MEAN_TEXELS = 2.0;
// Sine of the light's elevation from which the deck's shadow on the low clouds is full. It
// fades out below, down to the horizon: near it the ray crosses the deck thousands of blocks
// away, and below it not at all.
const float MID_DECK_SHADOW_FULL = 0.1;

uniform vec3 u_sunDir;          // the key light: the true sun (even below the horizon) or the moon

// A sample position's column, and the cloud found there (volShade reads its height, albedo
// and anvil share).
struct VolSite {
    CloudSite site;
    CloudSample cloud;
};

VolSite volSite(vec3 p) {
    VolSite v;
    v.site = cloudSiteAtHeight(p.xz, p.y);
    v.cloud = CloudSample(0.0, 0.0, 0.0, 0.0, 0.0);
    return v;
}

VolSample volSample(inout VolSite v, vec3 p, float footprint, int quality, out bool covered) {
    int mode = DETAIL_FULL;
    if (quality == VOL_QUALITY_LIGHT) {
        mode = DETAIL_OFF;
    } else if (quality == VOL_QUALITY_LOW && footprint * float(textureSize(u_detailNoise, 0).x) / u_detailTile
            > DETAIL_MEAN_TEXELS * (0.75 + 0.5 * gVolDither)) {
        mode = DETAIL_MEAN;
    }
    v.cloud = cloudBodyAnvilMode(v.site, p.y, footprint, mode, true, covered);
    float ext = extinction(v.cloud);
    // Anvil ice counts ANVIL_SHADOW of its depth toward the sun: thin, forward-scattering, and
    // a full-strength shadow under a flat overhang reads as a band across the wall. It is left
    // out of what hides the sky: right under its overhang every point of a tower wall would
    // lose the same sky and the wall would read as banded.
    return VolSample(ext, ext * mix(1.0, ANVIL_SHADOW, v.cloud.anvil), ext * (1.0 - v.cloud.anvil));
}

// The mid deck overhead, if there is one, takes its share of the sunlight before it enters
// the slab (gone as the sun sets). The mirrored light of the DECK_FLIP cross-fade comes from
// below, where there is no deck.
float volLightEntry(vec3 p, vec3 dir, int light) {
    if (light != 0 || dir.y <= 0.0) return 0.0;
    float deckShadow = smoothstep(0.0, MID_DECK_SHADOW_FULL, u_sunDir.y);
    return deckShadow > 0.0 ? deckShadow * midDeckShadow(p, dir) : 0.0;
}

#ifndef VOL_LIGHT_BAKE

#include "/shaders/weather/precip_fog.glsl"
#include "/shaders/world/ground_fog.glsl"
#include "/shaders/world/sunset_fog.glsl"

uniform vec3 u_sunColor;        // the key light on the cirrus, the highest cloud (its warmth gates sunsetFalloff)
// The key light by height (CloudSunlight): u_keyLutBottom..u_keyLutTop in
// blocks, texel centres at the ends.
uniform sampler1D u_keyLightLut;
uniform float u_keyLutBottom;
uniform float u_keyLutTop;
uniform vec3 u_ambientColor;    // the sky's light on the cloud where the sky is gold...
uniform vec3 u_ambientClear;    // ...and where it is not
uniform vec3 u_hazeColor;       // distant clouds fade toward this (the sky without the gold)
uniform float u_fadeStart;      // clouds thin out with horizontal distance...
uniform float u_fadeEnd;        // ...and are gone here (the terrain's horizon, inside the map's reach)
uniform vec2 u_midDeckFade;     // the same two for the mid deck, which reaches past the terrain (MidDeck.FADE_END)
// Lightning: up to four live flashes, xyz = render-space light point inside
// the storm cloud, w = intensity (0 = unused). Each lights only the cloud
// within FLASH_RADIUS of it.
uniform vec4 u_flashes[4];
// Cloud LOD (CloudLod): tints the quality levels.
uniform bool u_cloudLodDebug;

const float MIN_TRANSMITTANCE = 0.01;

// High cirrus layer (cirrusLayer). Tiles are blocks and divide the map period,
// so the pattern never jumps when u_cloudOffset wraps.
const float CIRRUS_Y = 560.0;         // CloudSunlight.CIRRUS_Y
const float CIRRUS_ALONG = 1536.0;  // streak noise tile along x (the wind runs mostly +x)...
const float CIRRUS_ACROSS = 192.0;  // ...and across: fibres ~8x longer than wide
const float CIRRUS_PATCH = 3072.0;  // where the cirrus is: patches ~800 blocks across
const float CIRRUS_CURL = 24.0;     // fibres bend a little
const float CIRRUS_OD = 0.9;        // optical depth at full density: always see-through
const float CIRRUS_ALBEDO = 0.95;
// Mid deck march (marchMidDeck). It is thin, so a fixed, small number of steps
// crosses it. They are spread evenly in log(t + MID_DECK_NEAR): all but even
// across a distant crossing, but packed close to the eye when the ray starts
// in the deck or skims into it, where one long step would show as grain. The
// spacing changes smoothly as the camera enters the deck, so nothing pops.
const int MID_DECK_STEPS = 12;
const float MID_DECK_NEAR = 16.0;
// Virga hangs in the clear air under the deck (marchVirga), spaced as the
// deck's steps are. More of them: its shafts are narrow, and a ray to one near
// the horizon crosses the space below the deck at a long slant.
const int VIRGA_STEPS = 20;
// The deck's sun march: three steps, each twice the last, out of the band or
// this far. A low sun's ray runs through hundreds of blocks of a level band,
// and over that distance a real deck has breaks that let light back in.
const int MID_DECK_LIGHT_STEPS = 3;
const float MID_DECK_LIGHT_REACH = 160.0;
// The shallowest the deck's sun march may run to the level, as a sine. The deck
// is level as drawn, but the underside of a real one rolls and bulges, so parts
// of it tilt several degrees toward a low sun and catch it. At MIN_SUN_SLOPE the
// light would climb only a block in twenty, and the glow from below would be a
// skin too thin to see.
const float MID_DECK_SUN_SLOPE = 0.15;
// Seen from near its own height, the deck squeezes its whole distance fade into
// a tenth of a degree, and it ended in a ruled line along the horizon. So far
// deck also fades out as the view ray nears the level (up to this sine), as
// real cloud dissolves into the haze there. Only past MID_DECK_LEVEL_NEAR
// blocks, and fully by MID_DECK_LEVEL_FAR: close up, a level ray is inside the
// deck, and fading it would open a clear slot at eye height.
const float MID_DECK_LEVEL = 0.1;
const float MID_DECK_LEVEL_NEAR = 256.0;
const float MID_DECK_LEVEL_FAR = 1536.0;
// As the sun crosses the horizon its light on the deck changes from the top
// face to the underside. The two are cross-faded over this sine of elevation
// either side (about 1 degree): the whole deck is one flat face, so a switch
// would flash across the sky in a single frame. An inversion's level deck in
// the slab takes the same cross-fade; separate low clouds switch, as ever.
const float MID_DECK_FLIP = 0.02; // mirrored by CloudRenderer.DECK_FLIP
// Skylight occlusion: how strongly the cloud above dims it (skylight scatters in from all
// around, so less than the sun), and the most it may darken a point. The depth itself is the
// light volume's sky channel.
const float SKY_OCCLUSION = 0.5;
const float SKY_OCCLUSION_MAX = 0.6;

// The corona: cloud between the eye and the sun. Droplets scatter most of their light within
// a few degrees of straight on, so thin cloud in front of the sun does not just dim its disc,
// it glows: a glare round the sun that softens the disc's edge, and a silver lining along the
// rim of a thick cloud, where the light has little cloud left to cross. Thick cloud hides the
// sun outright (the pass ends an opaque ray at zero transmittance).
//
// Modelled as Unreal Engine's volumetric clouds light theirs (Hillaire 2020, after Wrenninge
// 2013): a forward-peaked Henyey-Greenstein phase, and multiple scattering as octaves of single
// scattering, each adding CORONA_CONTRIBUTION of the last, dimmed by CORONA_OCCLUSION of its
// optical depth and CORONA_ECCENTRICITY as forward-peaked (0.5 each, Unreal's defaults). The
// first octave is the sharp glare of light scattered once, gone after an optical depth or so;
// the later ones still mark where the sun stands behind a thicker veil.
//
// Unreal sums all its cloud light in scene units and lets the tone map roll it off. Here the
// cloud's body keeps its own exposure curve (below), which tops out at paper white, so the
// corona is the part of that light added past the curve, as light: without it the brightest
// thing in the sky after the sun was a grey disc of cloud across it.
const float CORONA_G = 0.9;             // the first octave's asymmetry: a lobe ~15 degrees across
const float CORONA = 0.007;             // strength, in scene units per unit of key light
const float CORONA_CONTRIBUTION = 0.5;
const float CORONA_OCCLUSION = 0.5;
const float CORONA_ECCENTRICITY = 0.5;
// Most a sample's corona may add: through a thin veil dead centre the first octave's peak would
// otherwise outshine the disc it surrounds.
const float CORONA_MAX = 2.0;

// The scene is not tone-mapped, so cloud light gets its own exposure curve:
// sunlit tops approach white while the greys of shaded sides and bases survive
// instead of clipping into a flat white sheet.
const float EXPOSURE = 1.6;

const float FLASH_RADIUS = 110.0;
const vec3 FLASH_COLOR = vec3(0.75, 0.8, 1.0);
// CloudSunlight.TEXELS.
const float KEY_LUT_TEXELS = 32.0;
// Golden-hour fall-off of the sunlight with the angle from the sun: a gaussian
// in the angle, as wide as SUNSET_LOBE (radians, 70 degrees), over a floor of
// SUNSET_BACK opposite the sun.
const float SUNSET_LOBE = 1.222;
const float SUNSET_BACK = 0.25;
// Sunlight warmth (1 - blue / brightest channel) at which the fall-off is
// complete: SkyLight's GOLDEN_SUN. White noon sun and the blue moon have none.
const float SUNSET_WARMTH = 0.48;

// The key light reaching height y (blocks), from the table.
vec3 keyLightAt(float y) {
    float u = clamp((y - u_keyLutBottom) / (u_keyLutTop - u_keyLutBottom), 0.0, 1.0);
    return textureLod(u_keyLightLut, (u * (KEY_LUT_TEXELS - 1.0) + 0.5) / KEY_LUT_TEXELS, 0.0).rgb;
}

// How much of the sunlight a cloud in view direction cosTheta from the sun shows.
// Full toward the sun, about 0.6 at 90 degrees, SUNSET_BACK opposite; 1 outside
// the golden hour, when the bright beam saturates every cloud to white.
float sunsetFalloff(float cosTheta) {
    float warmth = 1.0 - u_sunColor.b / max(max(u_sunColor.r, u_sunColor.g), max(u_sunColor.b, 1e-4));
    float golden = smoothstep(0.0, SUNSET_WARMTH, warmth);
    float angle = acos(clamp(cosTheta, -1.0, 1.0));
    float lobe = mix(SUNSET_BACK, 1.0, exp(-0.5 * angle * angle / (SUNSET_LOBE * SUNSET_LOBE)));
    return mix(1.0, lobe, golden);
}

// Henyey-Greenstein, scaled so isotropic scattering is 1.
float hg(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / pow(max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4), 1.5);
}

// Strong forward lobe (the silver lining) plus a weaker back lobe (the
// glow of a cloud with the sun behind the viewer). k < 1 flattens it for
// higher scattering orders.
float cloudPhase(float cosTheta, float k) {
    return mix(hg(cosTheta, -0.25 * k), hg(cosTheta, 0.65 * k), 0.6);
}

// Lightning light at p: each flash lights the cloud near it, not the whole deck.
float flashAt(vec3 p) {
    float sum = 0.0;
    for (int k = 0; k < 4; k++) {
        vec4 f = u_flashes[k];
        if (f.w > 0.0) sum += f.w * (1.0 - smoothstep(0.0, FLASH_RADIUS, distance(p, f.xyz)));
    }
    return sum;
}

// The high cirrus layer: one thin sheet of ice at CIRRUS_Y, far above the
// cumulus, read once per pixel where the ray crosses it. Fibres combed along
// the wind (the shape noise stretched 8:1, two octaves), bent by the curl
// noise, in patches; more of it the cloudier the local weather. Visual only:
// it rains nothing and casts no shadow, so nothing on the CPU mirrors it.
// Returns rgb = light (premultiplied), a = opacity.
vec4 cirrusLayer(vec3 ro, vec3 rd, float tLimit, float across, float pixelAngle,
                 float cosTheta, vec3 sunLight, vec3 ambient, vec3 haze, float corona, out float tc) {
    tc = (CIRRUS_Y - ro.y) / rd.y;
    if (rd.y <= 1e-4 || tc <= 0.0 || tc >= tLimit) return vec4(0.0);
    float dist = tc * across;
    float fade = 1.0 - smoothstep(u_fadeStart, u_fadeEnd, dist);
    if (fade <= 0.0) return vec4(0.0);
    vec2 xz = (ro + rd * tc).xz;
    vec2 c = xz + u_cloudOffset;
    // A gentle bend, not a swirl: strong curl combed the fibres into whorls.
    vec2 curl = textureLod(u_curlNoise, c / (u_curlTile * 4.0), 0.0).rg;
    vec2 w = c + curl * CIRRUS_CURL;
    float lod = noiseLod(u_shapeNoise, CIRRUS_ACROSS, tc * pixelAngle);
    // Fibres along x and along the x+z diagonal (a + b and a - b shift by whole
    // tiles when the offset wraps), so they cross and fray instead of lying in
    // one regular set of parallel lines.
    float f1 = textureLod(u_shapeNoise, vec3(w.x / CIRRUS_ALONG, 0.31, w.y / CIRRUS_ACROSS), lod).g;
    vec2 diag = vec2(w.x + w.y, w.x - w.y);
    float f2 = textureLod(u_shapeNoise, vec3(diag.x / (2.0 * CIRRUS_ALONG), 0.67, diag.y / (2.0 * CIRRUS_ACROSS)),
            lod).r;
    float patch = textureLod(u_shapeNoise, vec3(c.x / CIRRUS_PATCH, 0.83, c.y / CIRRUS_PATCH), 0.0).g;
    float tilt = textureLod(u_shapeNoise, vec3(c.x / CIRRUS_PATCH, 0.17, c.y / CIRRUS_PATCH), 0.0).r;
    float bias = cloudWeatherAt(xz).x;
    float cover = smoothstep(0.6 - 0.2 * bias, 0.9 - 0.2 * bias, patch);
    // Which fibre direction a patch combs, so neighbouring patches differ.
    float fibre = mix(f1, f2, smoothstep(0.35, 0.65, tilt));
    float d = cover * smoothstep(0.42, 0.88, fibre);
    if (d <= 0.0) return vec4(0.0);
    float alpha = (1.0 - exp(-CIRRUS_OD * d)) * fade;
    // Ice scatters strongly forward: bright toward the sun, faint away from it.
    vec3 lit = CIRRUS_ALBEDO * (sunLight * cloudPhase(cosTheta, 1.0) * 0.8 + ambient * 1.1);
    lit = 1.0 - exp(-EXPOSURE * lit);
    float hazed = 0.65 * smoothstep(0.0, u_fadeEnd, dist);
    // Ice in front of the sun glows round it, as the cloud below does (`corona` is coronaAt).
    lit = mix(lit, haze, hazed) + sunLight * (corona * (1.0 - hazed));
    return vec4(lit * alpha, alpha);
}

// What the lighting needs to know about a view ray, the same for all its samples.
struct RayLight {
    vec3 corona;        // the corona's three octaves toward the eye, before occlusion (coronaAt)
    vec3 phase;         // of the three scattering orders
    float powder;       // how strongly powder darkens
    float falloff;      // sunsetFalloff
    vec3 ambient;       // the sky's light on cloud seen this way
    vec3 haze;          // the sky behind it
};

// Sunlight scattered toward the eye after optical depth `od` on its way in: the
// three orders of multiple scattering.
float sunScatter(RayLight ray, float od) {
    return ray.phase.x * exp(-od) + 0.5 * ray.phase.y * exp(-0.35 * od) + 0.25 * ray.phase.z * exp(-0.12 * od);
}

// The corona a sample sends to the eye, per unit of key light, with optical depth `od` of
// cloud between it and the light (see CORONA_G).
float coronaAt(RayLight ray, float od) {
    float o = CORONA_OCCLUSION;
    return min(ray.corona.x * exp(-od) + ray.corona.y * exp(-o * od) + ray.corona.z * exp(-o * o * od), CORONA_MAX);
}

// How much powder darkening a sample of extinction `ext` keeps its light through (1 = none).
float powderAt(RayLight ray, float ext) {
    return mix(1.0, 1.0 - exp(-ext * 16.0), ray.powder);
}

// The light a cloud sample at p sends to the eye, exposed and hazed. The low
// clouds, the mid deck and its virga are lit by this one model. `sun` is
// sunScatter, `powder` is powderAt, `skyLit` the share of the skylight that
// reaches the sample, `far` how far out it is as a share of its layer's fade
// distance, `corona` is coronaAt.
vec3 sampleLight(RayLight ray, vec3 p, float albedo, float powder, float sun, float skyLit, float far,
                 float corona) {
    vec3 key = keyLightAt(p.y);
    vec3 sunLight = key * ray.falloff;
    vec3 lit = albedo * (sunLight * sun * powder + ray.ambient * skyLit);
    lit += FLASH_COLOR * flashAt(p);
    lit = 1.0 - exp(-EXPOSURE * lit);
    // Aerial perspective, like the terrain's distance fog; the haze dims the corona too.
    float hazed = 0.65 * smoothstep(0.0, 1.0, far);
    return mix(lit, ray.haze, hazed) + key * (corona * (1.0 - hazed));
}

// Optical depth of the mid deck from p along unit direction `dir`, reusing the
// view sample's slow part `s`.
float midDeckOpticalDepth(MidDeckSite s, vec3 p, vec3 dir, float footprint) {
    float face = dir.y > 0.0 ? u_midDeckTop : u_midDeckBottom;
    float reach = min((face - p.y) / dir.y, MID_DECK_LIGHT_REACH);
    float ds = reach / float((1 << MID_DECK_LIGHT_STEPS) - 1);
    float t = 0.0, od = 0.0;
    for (int i = 0; i < MID_DECK_LIGHT_STEPS; i++) {
        od += midDeckAt(s, p + dir * (t + 0.5 * ds), max(footprint, ds), false).ext * ds;
        t += ds;
        ds *= 2.0;
    }
    return od;
}

// Adds one sample of the mid deck or its virga, `across` blocks away over the
// ground, to what the ray has gathered. The fades take opacity, not density: a
// ray this near the level crosses hundreds of blocks of deck, which stay
// opaque however thin they get. `level` is 0 on a level ray (see MID_DECK_LEVEL).
void gatherDeck(inout VolGathered g, vec3 lit, float od, float t, float across, float level) {
    float fade = (1.0 - smoothstep(u_midDeckFade.x, u_midDeckFade.y, across))
            * mix(1.0, level, smoothstep(MID_DECK_LEVEL_NEAR, MID_DECK_LEVEL_FAR, across));
    volGather(g, lit, fade * (1.0 - exp(-od)), t);
}

// Skylight left after coming down through optical depth `above` of the deck:
// the slab's rule, without its probes.
float deckSkyLight(float above) {
    return mix(1.0 - SKY_OCCLUSION_MAX, 1.0, exp(-SKY_OCCLUSION * above));
}

// Marches the virga between t0 and t1 along the ray. Its ice is too sparse to
// shade itself, so there is no sun march: light from above has come through
// the deck it hangs from, and light from below (the set sun's) reaches it
// freely. Powder is left out, as it is for the cirrus: it stands for crowded
// droplets, and would turn the trails grey away from the sun.
void marchVirga(vec3 ro, vec3 rd, float t0, float t1, float across, float pixelAngle, float rayDither,
                RayLight ray, inout VolGathered g) {
    float slope = max(abs(u_sunDir.y), MID_DECK_SUN_SLOPE);
    float fromAbove = smoothstep(-MID_DECK_FLIP, MID_DECK_FLIP, u_sunDir.y);
    float unshaded = sunScatter(ray, 0.0);
    float level = smoothstep(0.0, MID_DECK_LEVEL, abs(rd.y));
    float ratio = (t1 + MID_DECK_NEAR) / (t0 + MID_DECK_NEAR);
    float from = t0;
    for (int i = 1; i <= VIRGA_STEPS; i++) {
        float to = (t0 + MID_DECK_NEAR) * pow(ratio, float(i) / float(VIRGA_STEPS)) - MID_DECK_NEAR;
        float t = mix(from, to, rayDither);
        float ds = to - from;
        from = to;
        vec3 p = ro + rd * t;
        float deckDepth;
        float ext = virgaAt(p, rd * ds, t * pixelAngle, deckDepth);
        if (ext <= 0.0) continue;
        float above = min(deckDepth / slope, u_midDeckShadow);
        float shaded = sunScatter(ray, above);
        vec3 lit = sampleLight(ray, p, u_virga.w, 1.0, mix(unshaded, shaded, fromAbove), deckSkyLight(deckDepth),
                t * across / u_midDeckFade.y, coronaAt(ray, fromAbove * above));
        gatherDeck(g, lit, ext * ds, t, t * across, level);
        if (g.transmittance < MIN_TRANSMITTANCE) break;
    }
}

// Marches the mid deck between t0 and t1 along the ray.
void marchMidDeck(vec3 ro, vec3 rd, float t0, float t1, float across, float pixelAngle, float rayDither,
                  RayLight ray, inout VolGathered g) {
    // The light's direction from either side of the deck.
    float slope = max(abs(u_sunDir.y), MID_DECK_SUN_SLOPE);
    vec3 above = normalize(vec3(u_sunDir.x, slope, u_sunDir.z));
    vec3 below = normalize(vec3(u_sunDir.x, -slope, u_sunDir.z));
    float fromAbove = smoothstep(-MID_DECK_FLIP, MID_DECK_FLIP, u_sunDir.y);
    // A pixel covers more of a level deck the more it is seen edge-on. The noise
    // is filtered the same in every direction, so take the middle of the two sizes.
    float slant = inversesqrt(max(abs(rd.y), 0.05));
    float level = smoothstep(0.0, MID_DECK_LEVEL, abs(rd.y));
    float ratio = (t1 + MID_DECK_NEAR) / (t0 + MID_DECK_NEAR);
    float from = t0;
    for (int i = 1; i <= MID_DECK_STEPS; i++) {
        float to = (t0 + MID_DECK_NEAR) * pow(ratio, float(i) / float(MID_DECK_STEPS)) - MID_DECK_NEAR;
        float t = mix(from, to, rayDither);
        float ds = to - from;
        from = to;
        vec3 p = ro + rd * t;
        MidDeckSite s = midDeckSite(p.xz);
        if (s.amount <= 0.0) continue;
        float footprint = t * pixelAngle * slant;
        MidDeckSample m = midDeckAt(s, p, footprint, true);
        if (m.ext <= 0.0) continue;
        float sun = 0.0, corona = 0.0;
        if (fromAbove > 0.0) {
            float od = midDeckOpticalDepth(s, p, above, footprint);
            sun += fromAbove * sunScatter(ray, od);
            corona += fromAbove * coronaAt(ray, od);
        }
        if (fromAbove < 1.0) {
            float od = midDeckOpticalDepth(s, p, below, footprint);
            sun += (1.0 - fromAbove) * sunScatter(ray, od);
            corona += (1.0 - fromAbove) * coronaAt(ray, od);
        }
        vec3 lit = sampleLight(ray, p, u_midDeckOptics.z, powderAt(ray, m.ext), sun, deckSkyLight(m.above),
                t * across / u_midDeckFade.y, corona);
        gatherDeck(g, lit, m.ext * ds, t, t * across, level);
        if (g.transmittance < MIN_TRANSMITTANCE) break;
    }
}

// The part of the ray, as (from, to), between heights `bottom` and `top`,
// ahead of the eye and no farther than `reach`. Empty when from >= to.
vec2 heightSpan(float y, float dirY, float bottom, float top, float reach) {
    if (abs(dirY) < 1e-5) return y < bottom || y > top ? vec2(1.0, 0.0) : vec2(0.0, reach);
    float ta = (bottom - y) / dirY;
    float tb = (top - y) / dirY;
    return vec2(max(0.0, min(ta, tb)), min(reach, max(ta, tb)));
}

// Marches the mid deck and the virga under it, in the order the ray meets them.
// The virga's span (xy) runs up into the deck's lower half, where its trails
// start. They are so thin there that sorting them against the deck would not show.
void marchUpperLayers(vec3 ro, vec3 rd, vec2 deck, vec2 virga, float across, float pixelAngle, float rayDither,
                      RayLight ray, inout VolGathered g) {
    bool hasDeck = deck.x < deck.y, hasVirga = virga.x < virga.y;
    if (hasDeck && rd.y < 0.0) marchMidDeck(ro, rd, deck.x, deck.y, across, pixelAngle, rayDither, ray, g);
    if (hasVirga && g.transmittance >= MIN_TRANSMITTANCE) {
        marchVirga(ro, rd, virga.x, virga.y, across, pixelAngle, rayDither, ray, g);
    }
    if (hasDeck && rd.y >= 0.0 && g.transmittance >= MIN_TRANSMITTANCE) {
        marchMidDeck(ro, rd, deck.x, deck.y, across, pixelAngle, rayDither, ray, g);
    }
}

// What this module needs to know about a view ray.
struct VolHostRay {
    RayLight light;
    vec2 deck;          // the ray's span of the mid deck (from, to); empty when from >= to
    vec2 virga;         // ... and of the virga under it
    float cosTheta;     // to the key light
    bool upperFirst;    // from above the slab, deck and virga lie in front of it
    float tFog;         // where rain and ground fog end: the first cloud
};

VolHostRay volRayBegin(VolRay ray) {
    VolHostRay h;
    vec3 ro = ray.origin, rd = ray.dir;
    float tReach = ray.across > 1e-5 ? u_fadeEnd / ray.across : 1e9;
    vec2 slab = heightSpan(ro.y, rd.y, u_slabBottom, u_slabTop, tReach);
    // The mid deck and its virga have their own reach. A level ray never leaves the layer it
    // starts in, so there its span is the whole ray.
    h.deck = vec2(1.0, 0.0);
    h.virga = vec2(1.0, 0.0);
    if (u_midDeckOn) {
        float deckReach = ray.across > 1e-5 ? u_midDeckFade.y / ray.across : 1e9;
        h.deck = heightSpan(ro.y, rd.y, u_midDeckBottom, u_midDeckTop, deckReach);
        h.virga = heightSpan(ro.y, rd.y, u_virgaBottom, 0.5 * (u_midDeckBottom + u_midDeckTop), deckReach);
    }
    bool hasDeck = h.deck.x < h.deck.y;
    h.upperFirst = ro.y > u_slabTop;
    // Rain and ground fog end at the first cloud, virga included.
    float tCloud = hasDeck ? (slab.x < slab.y ? min(slab.x, h.deck.x) : h.deck.x) : slab.x;
    h.tFog = h.virga.x < h.virga.y ? min(tCloud, h.virga.x) : tCloud;
    h.deck.y = min(h.deck.y, ray.tScene);
    h.virga.y = min(h.virga.y, ray.tScene);

    h.cosTheta = dot(rd, u_sunDir);
    // Multiple scattering (Wrenninge's octaves): each order is weaker, reaches deeper into the
    // cloud and scatters more evenly.
    h.light.phase = vec3(cloudPhase(h.cosTheta, 1.0), cloudPhase(h.cosTheta, 0.5), cloudPhase(h.cosTheta, 0.25));
    float e = CORONA_ECCENTRICITY, c = CORONA_CONTRIBUTION;
    h.light.corona = CORONA * vec3(hg(h.cosTheta, CORONA_G), c * hg(h.cosTheta, CORONA_G * e),
            c * c * hg(h.cosTheta, CORONA_G * e * e));
    // Powder: seen with the sun behind you, a cloud's thin edges and creases have gathered less
    // scattered light than its body, so they read darker. Gone when looking toward the sun.
    h.light.powder = 0.6 * (0.5 - 0.5 * h.cosTheta);
    h.light.falloff = sunsetFalloff(h.cosTheta);
    // The sky behind the cloud, and the light it casts on it.
    h.light.haze = horizonFogColor(u_hazeColor, rd);
    h.light.ambient = mix(u_ambientClear, u_ambientColor, min(sunsetFogWeight(rd), 1.0));
    return h;
}

// The light a sample of the low clouds sends to the eye. depth = the light volume's optical
// depth toward the sun, toward the sky, and (DECK_FLIP) toward the sun's mirror image below.
vec3 volShade(VolRay ray, VolHostRay host, VolSite v, VolSample vs, vec3 p, float t, vec3 depth, int quality) {
    CloudSample s = v.cloud;
    float sun = sunScatter(host.light, depth.r);
#ifdef DECK_FLIP
    // As the sun crosses the horizon its light on an inversion's level deck changes from the
    // top face to the underside: cross-faded, or the switch would flash across the sky.
    if (v.site.deck > 0.0 && abs(u_sunDir.y) < MID_DECK_FLIP) {
        float other = sunScatter(host.light, depth.b);
        // The first light is the sun's side: above while it is up, below once it has set.
        float marched = smoothstep(-MID_DECK_FLIP, MID_DECK_FLIP, abs(u_sunDir.y));
        sun = mix(sun, mix(other, sun, marched), v.site.deck);
    }
#endif
    // Skylight: the base of a cloud sees less of the sky than its top, and less still with
    // cloud right above it. In shade (inside a storm, under a deck) skylight is the only light,
    // and without the second term every crease and bulge got the same amount, so the face read
    // as a flat wall.
    float skyLit = mix(0.35, 1.0, sqrt(clamp(s.height, 0.0, 1.0)))
            * mix(1.0 - SKY_OCCLUSION_MAX, 1.0, exp(-SKY_OCCLUSION * depth.g));
    // An anvil is thin ice, so like the cirrus it takes no powder darkening.
    vec3 lit = sampleLight(host.light, p, s.albedo, mix(powderAt(host.light, vs.extinction), 1.0, s.anvil), sun,
            skyLit, t * ray.across / u_fadeEnd, coronaAt(host.light, depth.r));
    if (u_cloudLodDebug && quality > VOL_QUALITY_FULL) {
        lit = mix(lit, quality == VOL_QUALITY_MEDIUM ? vec3(0.1, 0.9, 0.1) : vec3(0.9, 0.1, 0.1), 0.5);
    }
    return lit;
}

void volBefore(VolRay ray, VolHostRay host, inout VolGathered g) {
    if (host.upperFirst) {
        marchUpperLayers(ray.origin, ray.dir, host.deck, host.virga, ray.across, ray.pixelAngle, ray.dither,
                host.light, g);
    }
}

void volAfter(VolRay ray, VolHostRay host, inout VolGathered g) {
    // Seen from within or below the slab, the mid deck and its virga lie behind it.
    if (!host.upperFirst && g.transmittance >= MIN_TRANSMITTANCE) {
        marchUpperLayers(ray.origin, ray.dir, host.deck, host.virga, ray.across, ray.pixelAngle, ray.dither,
                host.light, g);
    }
    // The cirrus, behind the slab and the mid deck (it hangs far above both).
    if (g.transmittance >= MIN_TRANSMITTANCE && ray.origin.y < CIRRUS_Y) {
        float tc;
        vec4 ci = cirrusLayer(ray.origin, ray.dir, ray.tLimit, ray.across, ray.pixelAngle, host.cosTheta,
                keyLightAt(CIRRUS_Y) * host.light.falloff, host.light.ambient, host.light.haze,
                coronaAt(host.light, 0.0), tc);
        if (ci.a > 0.0) {
            float added = g.transmittance * ci.a;
            g.light += g.transmittance * ci.rgb;
            g.distanceSum += added * tc;
            g.opacitySum += added;
            g.transmittance *= 1.0 - ci.a;
        }
    }
}

// Rain and snow below the cloud, between it and the eye. The scene behind is already fogged
// along this whole stretch (terrain itself, the sky by precip_fog_sky.frag), and the composite
// gives scene * T + light. So the cloud's light is dimmed by the fog in front, and the fog's own
// light is added here for the share of the scene the cloud hides. Above the clouds there is no
// fog (WeatherEffects), so the rain stays behind the cloud. The Shade's ground fog the same
// way, so cloud seen from inside it is fogged like the sky around it (ground_fog_sky.frag).
void volFinish(VolRay ray, VolHostRay host, inout VolGathered g) {
    vec4 fog = precipFog(ray.origin, ray.dir, host.tFog);
    g.light = g.light * fog.a + fog.rgb * (1.0 - g.transmittance);
    fog = groundFog(ray.origin, ray.dir, host.tFog);
    g.light = g.light * fog.a + fog.rgb * (1.0 - g.transmittance);
}

#endif // VOL_LIGHT_BAKE
