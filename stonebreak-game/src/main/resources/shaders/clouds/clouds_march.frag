#version 330 core

// Volumetric clouds, sculpted after real ones. Each pixel's view ray is marched
// through the cloud slab, and at every step the density is built up in layers:
//  - the cloud map says where clouds are, which type and how far each has
//    grown (cloud_field.glsl), smoothly filtered so nothing follows the grid,
//    under the local weather and pushed by the terrain: cloud piles up on
//    windward faces and funnels around mountains unless it is massive enough
//    to ride over, and reaches down to the ground but never into it;
//  - a vertical profile per type: cumulus have flat bases and domed tops,
//    stratus are thin sheets, nimbostratus thick decks with ragged undersides,
//    and cumulonimbus are towers with near-vertical walls and flattened tops;
//  - 3D Perlin-Worley noise breaks the body into billows, and finer Worley
//    noise frays its edges: wisps at the base, cauliflower at the top.
// Lighting is a short march toward the sun (Beer-Lambert), a two-lobe
// Henyey-Greenstein phase (the silver lining toward the sun), octaves of
// multiple scattering (why thick cloud is white, not black) and "powder"
// darkening of creases. Light behind the cloud is kept by exp(-sigma * d), the
// rule cloud shadows and water use, so thin cloud is see-through.
//
// Each sample takes the sunlight that reaches its own height (CloudSunlight,
// baked per frame into u_keyLightLut): a cloud kilometres up sees the sun
// for a while after it has set on the ground, lit from below in red, the
// high cloud last, and its light has crossed a long slant of air.
//
// In the golden hour the warm sunlight is seen mostly toward the sun. Cloud
// droplets scatter forward, so the low, dim, reddened beam lines the clouds
// near the sun in gold, and the clouds opposite send back far less of it. There
// the blue dusk sky lights them instead, and they read pastel pink to grey. The
// change follows the angle from the sun smoothly (sunsetFalloff). Haze and
// skylight follow the sky behind each cloud, gold only where it is gold
// (sunset_fog.glsl).
//
// Above the slab hangs the mid deck (mid_deck.glsl, marchMidDeck): a thin band
// of altostratus and altocumulus with clear air between it and the low clouds.
// It stands higher than they do, so it keeps the sun longer: for a few minutes
// after sunset it is lit from below while they are grey. Pale trails of virga
// hang under its thick parts (virgaAt, marchVirga). Deck and virga are marched
// after the slab when seen from within or below it, and before it from above.
//
// Above both, a high cirrus layer (cirrusLayer): ice streaks combed out along
// the wind, far above the cumulus, for depth.
//
// CloudRenderer compiles this three ways, and draws with the cheapest that fits
// the sky. NO_INVERSION leaves out an inversion's deck, where the weather has
// none; DECK_FLIP adds the deck's sunset cross-fade, needed only near the
// horizon. A branch was not enough: merely holding the code for a second sun
// march slowed every cloud by about a fifth, deck or no deck.
//
// Output (half resolution): rgb = cloud light, premultiplied; a = how much of
// the scene behind survives. Composite with blend (ONE, SRC_ALPHA). Second
// output: how far along the ray the cloud a pixel shows sits, which the
// temporal pass reprojects it by.

#include "/shaders/clouds/cloud_field.glsl"
#include "/shaders/clouds/cloud_shape.glsl"
#include "/shaders/clouds/cloud_layers.glsl"
#include "/shaders/clouds/mid_deck.glsl"
#include "/shaders/weather/precip_fog.glsl"
#include "/shaders/world/ground_fog.glsl"
#include "/shaders/world/sunset_fog.glsl"

in vec2 vUv;
layout(location = 0) out vec4 fragColor;
// Distance to the pixel's cloud, weighted by how much light each sample adds;
// NO_CLOUD where the ray met none.
layout(location = 1) out float cloudDistance;

uniform sampler2D u_sceneDepth;
uniform mat4 u_invViewProj;     // render space
uniform vec3 u_camPos;          // render space
uniform vec3 u_sunDir;          // the key light: the true sun (even below the horizon) or the moon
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
// Frame counter: the step dither moves every frame and the temporal pass
// (clouds_temporal.frag) averages it away.
uniform int u_frame;
// Cloud LOD (CloudLod): ray distances, blocks, where levels C1 (x) and C2 (y)
// begin, from the player's LOD quality preset; and the tint that shows them.
uniform vec2 u_cloudLod;
uniform bool u_cloudLodDebug;

const int MAX_STEPS = 256;
const float MIN_TRANSMITTANCE = 0.01;
// cloudDistance where the ray met no cloud (clouds_temporal.frag reads it).
const float NO_CLOUD = -1.0;
// cloudDistance where scene geometry ends the ray before it reaches the first
// layer it would cross (slab or mid deck): not sky, so the temporal pass keeps
// it out of its history clamp.
const float OCCLUDED = -2.0;
// View steps grow with distance, from MIN_STEP blocks up to MAX_STEP...
const float MIN_STEP = 2.0;
const float MAX_STEP = 40.0;
const float STEP_PER_BLOCK = 0.01;
// A ray whose slab crossing needs more steps than MAX_STEPS has them all
// stretched to fit (see stepScale), so it never stops short of the far clouds.
// Inside cloud a step crosses at most this optical depth, so where a pixel's
// dithered first sample lands no longer decides its brightness (that drew the
// dither pattern on dense cloud). Cheap: dense cloud ends a ray in a few steps.
const float MAX_STEP_DEPTH = 0.35;
// ...and stride this much longer through clear sky.
const float EMPTY_STRIDE = 2.0;
// Sun march: LIGHT_STEPS steps, the first LIGHT_STEP0 blocks, each LIGHT_GROWTH longer.
const int LIGHT_STEPS = 4;
const float LIGHT_STEP0 = 3.0;
const float LIGHT_GROWTH = 1.9;
// One more, long sample beyond them (Schneider 2015), so a tall tower shades
// its own lower flanks: the four steps reach only ~40 blocks, this one ~130.
const float LIGHT_FAR_STEP = 90.0;
// Distant cloud (a pixel wider than this many blocks, the threshold dithered
// per pixel so the temporal pass hides it) takes three doubled steps over the
// same reach: its fine self-shadowing is far below a pixel, and the horizon's
// clouds are most of the pixels.
const float LIGHT_LOD_FOOTPRINT = 1.5;
// Cloud LOD (cloudLevel). Each level's sun march spans the same ~40 blocks
// before LIGHT_FAR_STEP, so brightness carries across the boundaries:
// C0 3 + 5.7 + 10.8 + 20.6, C1 6 + 12 + 24, C2 12 + 30.
const float LIGHT_GROWTH_C1 = 2.0;
const float LIGHT_GROWTH_C2 = 2.5;
// The boundaries move up to this share either way, per pixel and frame (the
// temporal pass averages it), so no ring shows where a level begins.
const float LOD_DITHER = 0.25;
// C2 strides this much longer (inside cloud MAX_STEP_DEPTH still caps a step).
const float C2_STEP = 1.5;
// C2 stands the detail noise's mean in for it once a pixel spans this many of
// its texels: nearer, its texels are still about a pixel and carry real edges.
const float DETAIL_MEAN_TEXELS = 2.0;
// Once a ray is this opaque, its sun samples skip the detail noise: what is
// left to see is dim (Schneider 2015: twice as fast, no visible change).
const float CHEAP_LIGHT_BELOW = 0.7;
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
// Sine of the light's elevation from which the deck's shadow on the low clouds
// is full. It fades out below, down to the horizon: near it the ray crosses the
// deck thousands of blocks away, and below it not at all.
const float MID_DECK_SHADOW_FULL = 0.1;
// Skylight occlusion: probe distance up, blocks; how strongly the cloud above
// dims it (skylight scatters in from all around, so less than the sun); and
// the most it may darken a point.
const float SKY_PROBE = 5.0;
const float SKY_OCCLUSION = 0.5;
const float SKY_OCCLUSION_MAX = 0.6;

// The scene is not tone-mapped, so cloud light gets its own exposure curve:
// sunlit tops approach white while the greys of shaded sides and bases survive
// instead of clipping into a flat white sheet.
const float EXPOSURE = 1.6;

const float FLASH_RADIUS = 110.0;
const vec3 FLASH_COLOR = vec3(0.75, 0.8, 1.0);
// The steepest the sun march may lie to the slab, as a sine, on either side: a
// march along a flat slab would read the same cloud for its whole length. With
// the sun below the horizon the march runs down, so cloud bases are lit from
// below; a sun above it lights them from above, as before.
const float MIN_SUN_SLOPE = 0.05;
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

// How much of the sky a point at height y over `site` sees: two short samples
// straight up the same column. In shade (inside a storm, under a deck)
// skylight is the only light, and without this every crease and bulge got the
// same amount, so the face read as a flat wall.
// From C1 on (`level` > 0) one probe stands for both: at their depth-weighted
// height (7/3 SKY_PROBE up), over their combined span (3 SKY_PROBE).
float skyVisibility(CloudSite site, float y, float footprint, int level) {
    bool covered;
    int probes = level > 0 ? 1 : 2;
    float od = 0.0;
    for (int i = 0; i < probes; i++) {
        float up = level > 0 ? 7.0 / 3.0 : (i == 0 ? 1.0 : 3.0);
        float span = level > 0 ? 3.0 : (i == 0 ? 1.0 : 2.0);
        // The anvil is left out: right under its overhang every point of a tower
        // wall would lose the same sky and the wall would read as banded.
        od += extinction(cloudBodyAnvil(site, y + up * SKY_PROBE, footprint, false, false, covered)) * span * SKY_PROBE;
    }
    return exp(-SKY_OCCLUSION * od);
}

// Optical depth from p toward the sun, through the cloud above (or, with the sun
// below the horizon, below) and around it.
// `detail`: the first step reads the detail noise (it shapes the lit rim).
// Anvil ice counts ANVIL_SHADOW of its depth: thin, forward-scattering, and a
// full-strength shadow under a flat overhang reads as a band across the wall.
// `level` is the sample's cloud LOD (cloudLevel): fewer, longer steps over the
// same reach.
float sunOpticalDepth(vec3 p, vec3 dir, float footprint, bool detail, int level) {
    int steps = LIGHT_STEPS - level;
    float growth = level == 0 ? LIGHT_GROWTH : (level == 1 ? LIGHT_GROWTH_C1 : LIGHT_GROWTH_C2);
    float od = 0.0;
    float t = 0.0;
    float ds = LIGHT_STEP0 * exp2(float(level));
    for (int i = 0; i <= steps; i++) {
        if (i == steps) ds = LIGHT_FAR_STEP;
        vec3 q = p + dir * (t + 0.5 * ds);
        if (q.y > u_slabTop || q.y < u_slabBottom) break;
        bool covered;
        CloudSample s = cloudAt(q, max(footprint, ds), detail && i == 0, covered);
        od += extinction(s) * mix(1.0, ANVIL_SHADOW, s.anvil) * ds;
        t += ds;
        ds *= growth;
    }
    return od;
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
                 float cosTheta, vec3 sunLight, vec3 ambient, vec3 haze, out float tc) {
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
    lit = mix(lit, haze, 0.65 * smoothstep(0.0, u_fadeEnd, dist));
    return vec4(lit * alpha, alpha);
}

// What the lighting needs to know about a view ray, the same for all its samples.
struct RayLight {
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

// How much powder darkening a sample of extinction `ext` keeps its light through (1 = none).
float powderAt(RayLight ray, float ext) {
    return mix(1.0, 1.0 - exp(-ext * 16.0), ray.powder);
}

// The light a cloud sample at p sends to the eye, exposed and hazed. The low
// clouds, the mid deck and its virga are lit by this one model. `sun` is
// sunScatter, `powder` is powderAt, `skyLit` the share of the skylight that
// reaches the sample, `far` how far out it is as a share of its layer's fade
// distance.
vec3 sampleLight(RayLight ray, vec3 p, float albedo, float powder, float sun, float skyLit, float far) {
    vec3 sunLight = keyLightAt(p.y) * ray.falloff;
    vec3 lit = albedo * (sunLight * sun * powder + ray.ambient * skyLit);
    lit += FLASH_COLOR * flashAt(p);
    lit = 1.0 - exp(-EXPOSURE * lit);
    // Aerial perspective, like the terrain's distance fog.
    return mix(lit, ray.haze, 0.65 * smoothstep(0.0, 1.0, far));
}

// What a ray has gathered so far, front to back.
struct Gathered {
    float transmittance;
    vec3 light;
    float distanceSum;  // of each sample's distance, weighted by the light it adds
    float opacitySum;
};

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
void gatherDeck(inout Gathered g, vec3 lit, float od, float t, float across, float level) {
    float fade = (1.0 - smoothstep(u_midDeckFade.x, u_midDeckFade.y, across))
            * mix(1.0, level, smoothstep(MID_DECK_LEVEL_NEAR, MID_DECK_LEVEL_FAR, across));
    float opacity = fade * (1.0 - exp(-od));
    float added = g.transmittance * opacity;
    g.light += added * lit;
    g.distanceSum += added * t;
    g.opacitySum += added;
    g.transmittance *= 1.0 - opacity;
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
                RayLight ray, inout Gathered g) {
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
        float shaded = sunScatter(ray, min(deckDepth / slope, u_midDeckShadow));
        vec3 lit = sampleLight(ray, p, u_virga.w, 1.0, mix(unshaded, shaded, fromAbove), deckSkyLight(deckDepth),
                t * across / u_midDeckFade.y);
        gatherDeck(g, lit, ext * ds, t, t * across, level);
        if (g.transmittance < MIN_TRANSMITTANCE) break;
    }
}

// Marches the mid deck between t0 and t1 along the ray.
void marchMidDeck(vec3 ro, vec3 rd, float t0, float t1, float across, float pixelAngle, float rayDither,
                  RayLight ray, inout Gathered g) {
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
        float sun = 0.0;
        if (fromAbove > 0.0) sun += fromAbove * sunScatter(ray, midDeckOpticalDepth(s, p, above, footprint));
        if (fromAbove < 1.0) sun += (1.0 - fromAbove) * sunScatter(ray, midDeckOpticalDepth(s, p, below, footprint));
        vec3 lit = sampleLight(ray, p, u_midDeckOptics.z, powderAt(ray, m.ext), sun, deckSkyLight(m.above),
                t * across / u_midDeckFade.y);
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
                      RayLight ray, inout Gathered g) {
    bool hasDeck = deck.x < deck.y, hasVirga = virga.x < virga.y;
    if (hasDeck && rd.y < 0.0) marchMidDeck(ro, rd, deck.x, deck.y, across, pixelAngle, rayDither, ray, g);
    if (hasVirga && g.transmittance >= MIN_TRANSMITTANCE) {
        marchVirga(ro, rd, virga.x, virga.y, across, pixelAngle, rayDither, ray, g);
    }
    if (hasDeck && rd.y >= 0.0 && g.transmittance >= MIN_TRANSMITTANCE) {
        marchMidDeck(ro, rd, deck.x, deck.y, across, pixelAngle, rayDither, ray, g);
    }
}

vec3 worldAt(vec2 uv, float depth) {
    vec4 p = u_invViewProj * vec4(vec3(uv, depth) * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

// Interleaved gradient noise: a per-pixel offset for the first step, so step
// banding turns into fine grain. Shifted by the golden ratio every frame, so
// each pixel's offsets fill [0, 1) evenly over the frames the temporal pass
// averages.
float dither(vec2 frag) {
    float ign = fract(52.9829189 * fract(dot(frag, vec2(0.06711056, 0.00583715))));
    return fract(ign + 0.61803399 * float(u_frame & 63));
}

// Farthest scene depth over the 2x2 full-resolution texels under half-res
// pixel `px`. clouds_composite.frag rebuilds it the same way.
float sceneDepthFarthest(ivec2 px) {
    ivec2 last = textureSize(u_sceneDepth, 0) - 1;
    ivec2 p = px * 2;
    return max(max(texelFetch(u_sceneDepth, min(p, last), 0).r,
                   texelFetch(u_sceneDepth, min(p + ivec2(1, 0), last), 0).r),
               max(texelFetch(u_sceneDepth, min(p + ivec2(0, 1), last), 0).r,
                   texelFetch(u_sceneDepth, min(p + ivec2(1, 1), last), 0).r));
}

// The cloud LOD at ray distance t (CloudLod): 0 = full, 1 = C1, 2 = C2. A pixel
// wider than LIGHT_LOD_FOOTPRINT is at least C1 whatever the preset (a high
// resolution or narrow field of view keeps its saving).
int cloudLevel(float t, float footprint, float lodDither) {
    float k = 1.0 + LOD_DITHER * (2.0 * lodDither - 1.0);
    int level = t >= u_cloudLod.y * k ? 2 : (t >= u_cloudLod.x * k ? 1 : 0);
    return max(level, footprint > LIGHT_LOD_FOOTPRINT * (0.75 + 0.5 * lodDither) ? 1 : 0);
}

float stepAt(float t) {
    return clamp(t * STEP_PER_BLOCK, MIN_STEP, MAX_STEP);
}

// Steps stepAt takes from t0 to t1 (no clear-air striding): MIN_STEP up close,
// then growing geometrically, then MAX_STEP.
float stepsNeeded(float t0, float t1) {
    float near = MIN_STEP / STEP_PER_BLOCK, far = MAX_STEP / STEP_PER_BLOCK;
    float n = max(min(t1, near) - t0, 0.0) / MIN_STEP;
    float g0 = max(t0, near), g1 = min(t1, far);
    if (g1 > g0) n += log(g1 / g0) / STEP_PER_BLOCK;
    n += max(t1 - max(t0, far), 0.0) / MAX_STEP;
    return n;
}

// How much to stretch every step so the crossing fits in MAX_STEPS. Without
// it a ray grazing the slab ran out of steps a few hundred blocks out, and the
// clouds beyond popped in along a hard line where rays began to fit.
float stepScale(float t0, float t1) {
    return max(1.0, stepsNeeded(t0, t1) / float(MAX_STEPS - 8));
}

void main() {
    vec3 ro = u_camPos;
    vec3 rd = normalize(worldAt(vUv, 1.0) - ro);
    // Radians one pixel spans: a pixel at distance t covers t * this blocks.
    // Taken here, in uniform control flow, where derivatives are defined.
    float pixelAngle = max(length(dFdx(rd)), length(dFdy(rd)));

    // How far the ray may go: the opaque scene, or the fade-out distance. The
    // scene depth is the FARTHEST of this pixel's 2x2 full-resolution texels: a
    // pixel straddling a block's silhouette then marches the sky behind it, and
    // the depth-aware composite keeps that cloud off the block. Taking one texel
    // let the block's depth stop the ray short, and the cloud-free pixel drew a
    // clear rim of sky around every block edge.
    float depth = sceneDepthFarthest(ivec2(gl_FragCoord.xy));
    // The fade is measured across the ground, as the terrain's distance fog
    // is, so the clouds end over the last terrain drawn: a ray reaches it
    // farther along the ray the steeper it climbs.
    float across = length(rd.xz);
    float tReach = across > 1e-5 ? u_fadeEnd / across : 1e9;
    float tScene = depth < 1.0 ? length(worldAt(vUv, depth) - ro) : 1e9;
    float tLimit = min(tReach, tScene);

    // Clip to the cloud slab.
    float tNear = 0.0, tFar = tReach;
    bool slab = true;
    if (abs(rd.y) < 1e-5) {
        if (ro.y < u_slabBottom || ro.y > u_slabTop) slab = false;
    } else {
        float ta = (u_slabBottom - ro.y) / rd.y;
        float tb = (u_slabTop - ro.y) / rd.y;
        tNear = max(tNear, min(ta, tb));
        tFar = min(tFar, max(ta, tb));
    }
    if (tNear >= tFar) slab = false;

    // And to the mid deck and its virga, which have their own reach. A level ray
    // never leaves the layer it starts in, so there its span is the whole ray.
    vec2 deck = vec2(1.0, 0.0), virga = vec2(1.0, 0.0);
    if (u_midDeckOn) {
        float deckReach = across > 1e-5 ? u_midDeckFade.y / across : 1e9;
        deck = heightSpan(ro.y, rd.y, u_midDeckBottom, u_midDeckTop, deckReach);
        virga = heightSpan(ro.y, rd.y, u_virgaBottom, 0.5 * (u_midDeckBottom + u_midDeckTop), deckReach);
    }
    bool hasDeck = deck.x < deck.y;
    // From above the slab, all a ray meets of the deck and virga lies in front of it.
    bool upperFirst = ro.y > u_slabTop;

    // Hidden by the scene before the first layer the ray would have crossed. The
    // virga is left out: most of its space is clear air, and an eye in it would
    // never count as hidden. Where there is virga, the ray gathers it, and this
    // does not apply.
    float tCloud = hasDeck ? (slab ? min(tNear, deck.x) : deck.x) : tNear;
    bool occluded = (slab || hasDeck) && tScene <= tCloud;
    // Rain and ground fog end at the first cloud, though, virga included.
    float tFog = virga.x < virga.y ? min(tCloud, virga.x) : tCloud;
    if (tLimit <= tNear) slab = false;
    tFar = min(tFar, tLimit);
    deck.y = min(deck.y, tScene);
    virga.y = min(virga.y, tScene);

    float sunSlope = u_sunDir.y >= 0.0 ? max(u_sunDir.y, MIN_SUN_SLOPE) : min(u_sunDir.y, -MIN_SUN_SLOPE);
    vec3 sunMarch = normalize(vec3(u_sunDir.x, sunSlope, u_sunDir.z));
    float cosTheta = dot(rd, u_sunDir);
    // Multiple scattering (Wrenninge's octaves): each order is weaker, reaches
    // deeper into the cloud and scatters more evenly.
    RayLight ray;
    ray.phase = vec3(cloudPhase(cosTheta, 1.0), cloudPhase(cosTheta, 0.5), cloudPhase(cosTheta, 0.25));
    // Powder: seen with the sun behind you, a cloud's thin edges and creases
    // have gathered less scattered light than its body, so they read darker.
    // Gone when looking toward the sun.
    ray.powder = 0.6 * (0.5 - 0.5 * cosTheta);
    ray.falloff = sunsetFalloff(cosTheta);
    // The sky behind the cloud, and the light it casts on it.
    ray.haze = horizonFogColor(u_hazeColor, rd);
    ray.ambient = mix(u_ambientClear, u_ambientColor, min(sunsetFogWeight(rd), 1.0));
    // How much of the mid deck's shadow reaches the low clouds (gone as the sun sets).
    float deckShadow = smoothstep(0.0, MID_DECK_SHADOW_FULL, u_sunDir.y);

    float scale = slab ? stepScale(tNear, tFar) : 1.0;
    float rayDither = dither(gl_FragCoord.xy);
    float t = tNear + scale * stepAt(tNear) * rayDither;
    Gathered g = Gathered(1.0, vec3(0.0), 0.0, 0.0);

    if (upperFirst) marchUpperLayers(ro, rd, deck, virga, across, pixelAngle, rayDither, ray, g);
    if (g.transmittance < MIN_TRANSMITTANCE) slab = false;

    // Extra distance the last clear-air stride took beyond a plain step.
    float overshoot = 0.0;
    for (int i = 0; slab && i < MAX_STEPS && t < tFar; i++) {
        float footprint = t * pixelAngle;
        int level = cloudLevel(t, footprint, rayDither);
        float ds = scale * stepAt(t) * (level == 2 ? C2_STEP : 1.0);
        vec3 p = ro + rd * t;
        bool covered;
        CloudSite site = cloudSiteAtHeight(p.xz, p.y);
        bool detailMean = level == 2 && footprint * float(textureSize(u_detailNoise, 0).x) / u_detailTile
                > DETAIL_MEAN_TEXELS * (0.75 + 0.5 * rayDither);
        CloudSample s = cloudBodyAnvilMode(site, p.y, footprint, detailMean ? DETAIL_MEAN : DETAIL_FULL, true, covered);
        // A stride out of clear air landed in cloud: back up to a plain step
        // past the clear sample, or how deep a pixel enters the cloud depends
        // on its dither and the grain shows through as light.
        if (covered && overshoot > 0.0) {
            t -= overshoot;
            overshoot = 0.0;
            continue;
        }
        if (s.density > 0.0) {
            float ext = extinction(s);
            ds = min(ds, max(MAX_STEP_DEPTH / ext, MIN_STEP * 0.25));
            float od = sunOpticalDepth(p, sunMarch, footprint, g.transmittance > CHEAP_LIGHT_BELOW, level);
            // The mid deck overhead, if there is one, takes its share of the light first.
            if (deckShadow > 0.0) od += deckShadow * midDeckShadow(p, sunMarch);
            float sun = sunScatter(ray, od);
#ifdef DECK_FLIP
            if (site.deck > 0.0 && abs(u_sunDir.y) < MID_DECK_FLIP) {
                vec3 otherSide = vec3(sunMarch.x, -sunMarch.y, sunMarch.z);
                float other = sunScatter(ray, sunOpticalDepth(p, otherSide, footprint,
                        g.transmittance > CHEAP_LIGHT_BELOW, level));
                // The marched side is the sun's: above while it is up, below once it has set.
                float marched = smoothstep(-MID_DECK_FLIP, MID_DECK_FLIP, abs(u_sunDir.y));
                sun = mix(sun, mix(other, sun, marched), site.deck);
            }
#endif
            // An anvil is thin ice, so like the cirrus it takes no powder darkening.
            // Skylight: the base of a cloud sees less of the sky than its top.
            float skyLit = mix(0.35, 1.0, sqrt(clamp(s.height, 0.0, 1.0)))
                    * mix(1.0 - SKY_OCCLUSION_MAX, 1.0, skyVisibility(site, p.y, footprint, level));
            vec3 lit = sampleLight(ray, p, s.albedo, mix(powderAt(ray, ext), 1.0, s.anvil), sun, skyLit, t * across / u_fadeEnd);
            if (u_cloudLodDebug && level > 0) lit = mix(lit, level == 1 ? vec3(0.1, 0.9, 0.1) : vec3(0.9, 0.1, 0.1), 0.5);
            // Clouds thin out toward the fade distance instead of ending in a wall.
            float fade = 1.0 - smoothstep(u_fadeStart, u_fadeEnd, t * across);
            float stepT = exp(-ext * fade * min(ds, tFar - t));
            float added = g.transmittance * (1.0 - stepT);
            g.light += added * lit;
            g.distanceSum += added * t;
            g.opacitySum += added;
            g.transmittance *= stepT;
            if (g.transmittance < MIN_TRANSMITTANCE) break;
        }
        overshoot = covered ? 0.0 : ds * (EMPTY_STRIDE - 1.0);
        t += ds + overshoot;
    }

    // Seen from within or below the slab, the mid deck and its virga lie behind it.
    if (!upperFirst && g.transmittance >= MIN_TRANSMITTANCE) {
        marchUpperLayers(ro, rd, deck, virga, across, pixelAngle, rayDither, ray, g);
    }

    // The cirrus, behind the slab and the mid deck (it hangs far above both).
    if (g.transmittance >= MIN_TRANSMITTANCE && ro.y < CIRRUS_Y) {
        float tc;
        vec4 ci = cirrusLayer(ro, rd, tLimit, across, pixelAngle, cosTheta, keyLightAt(CIRRUS_Y) * ray.falloff,
                ray.ambient, ray.haze, tc);
        if (ci.a > 0.0) {
            float added = g.transmittance * ci.a;
            g.light += g.transmittance * ci.rgb;
            g.distanceSum += added * tc;
            g.opacitySum += added;
            g.transmittance *= 1.0 - ci.a;
        }
    }
    if (g.transmittance >= 1.0) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        cloudDistance = occluded ? OCCLUDED : NO_CLOUD;
        return;
    }

    // Rain and snow below the cloud, between it and the eye. The scene behind
    // is already fogged along this whole stretch (terrain itself, the sky by
    // precip_fog_sky.frag), and the composite gives scene * T + light. So the
    // cloud's light is dimmed by the fog in front, and the fog's own light is
    // added here for the share of the scene the cloud hides. Above the clouds
    // there is no fog (WeatherEffects), so the rain stays behind the cloud.
    // The Shade's ground fog the same way, so cloud seen from inside it is fogged
    // like the sky around it (ground_fog_sky.frag).
    if (g.transmittance < 1.0) {
        vec4 fog = precipFog(ro, rd, tFog);
        g.light = g.light * fog.a + fog.rgb * (1.0 - g.transmittance);
        fog = groundFog(ro, rd, tFog);
        g.light = g.light * fog.a + fog.rgb * (1.0 - g.transmittance);
    }

    fragColor = vec4(g.light, g.transmittance);
    cloudDistance = g.opacitySum > 1e-4 ? g.distanceSum / g.opacitySum : NO_CLOUD;
}
