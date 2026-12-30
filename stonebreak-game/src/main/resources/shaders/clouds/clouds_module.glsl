// Stonebreak's clouds as a module of the engine's volumetrics pass (Open Mason cx_volume_*,
// /shaders/volume/volume_common.glsl; CloudRenderer builds the pass from this file). The pass marches
// the slab of low clouds, bakes the light volume the samples are lit from, accumulates over frames
// and composites; this file says what the clouds are and how they look.
//
// Both follow Andrew Schneider's "Real-Time Volumetric Cloudscapes" (GPU Pro 7; SIGGRAPH 2015).
// The body is cloud_shape.glsl's. The light on it:
//  - Beer's law: sunlight dies away with the cloud it has crossed: samples of the carved cloud in a
//    cone toward the sun, and past them the pass's light volume as the guide's far one (sunDepth).
//    All the shading of billows and creases is this shadow; no noise tints the cloud;
//  - "powder": a cloud's thin edges have scattered little light toward you yet, so with the sun
//    behind you the creases between billows are the dark parts and the bulges the bright ones;
//  - Henyey-Greenstein: droplets scatter forward, so cloud before the sun glows and has a silver
//    lining;
//  - rain clouds take in more of it all, and skylight grows with height through a cloud.
//
// Each sample takes the sunlight that reaches its own height (sbw_weather_sunlight, a table per
// frame): a cloud kilometres up sees the sun for a while after it has set on the ground, lit from
// below in red, the high cloud last. In that golden hour the warm light is seen mostly toward the
// sun; opposite, the blue dusk sky lights the clouds instead (sunsetFalloff).

#include "/shaders/clouds/cloud_shape.glsl"
#include "/shaders/clouds/clouds_entry.glsl"

// VOL_QUALITY_LOW stands the detail noise's mean in for it once a pixel spans this many of its
// texels: nearer, they still carry real edges.
const float DETAIL_MEAN_TEXELS = 2.0;

uniform vec3 u_sunDir;          // the key light: the true sun (even below the horizon) or the moon

struct VolSite {
    CloudSite site;
    CloudSample cloud;
};

VolSite volSite(vec3 p) {
    VolSite v;
    v.site = cloudSiteAtHeight(p.xz, p.y);
    v.cloud = CloudSample(0.0, 0.0, 0.0);
    return v;
}

VolSample volSample(inout VolSite v, vec3 p, float footprint, int quality, out bool covered) {
    int detail = DETAIL_FULL;
    if (quality == VOL_QUALITY_LIGHT) {
        detail = DETAIL_LIGHT;
    } else if (quality == VOL_QUALITY_LOW && footprint * float(textureSize(u_detailNoise, 0).x) / DETAIL_TILE
            > DETAIL_MEAN_TEXELS * (0.75 + 0.5 * gVolDither)) {
        detail = DETAIL_MEAN;
    }
    v.cloud = cloudBodyAt(v.site, p.y, footprint, detail, covered);
    float ext = extinction(v.cloud);
    float light = ext * cloudAbsorption(v.site.wet, v.site.storm);
    return VolSample(ext, light, light);
}

float volLightEntry(vec3 p, vec3 dir, int light) {
    return 0.0;     // nothing above the slab
}

#ifndef VOL_LIGHT_BAKE

#include "/shaders/atmosphere/fog.glsl"

uniform vec3 u_sunColor;        // the key light on the highest cloud (its warmth gates sunsetFalloff)
uniform sampler2D u_keyLightLut; // the key light from CLOUD_SLAB_BOTTOM to CLOUD_HIGH_TOP
uniform vec3 u_ambientColor;    // the sky's light on the cloud where the sky is gold...
uniform vec3 u_ambientClear;    // ...and where it is not
uniform vec3 u_hazeColor;       // distant clouds fade toward this (the sky without the gold)
uniform float u_fadeStart;      // clouds thin out with horizontal distance...
uniform float u_fadeEnd;        // ...and are gone here (the terrain's horizon, inside the map's reach)
// Lightning: up to four live flashes, xyz = render-space light point inside the storm, w = intensity
// (0 = unused). Each lights only the cloud within FLASH_RADIUS of it.
uniform vec4 u_flashes[4];
uniform bool u_sunCone;         // samples of the carved cloud toward the sun (sunDepth), or the light volume alone
uniform bool u_cloudLodDebug;   // tints the quality levels (CloudLod)

const float MIN_TRANSMITTANCE = 0.01;

// Light scattered many times gets deeper into a cloud than Beer's law lets the first through: a
// second, slower and more even term. Without it thick cloud is black, not grey.
const float DEEP_SHARE = 0.60;
const float DEEP_ABSORPTION = 0.22;
// The two lobes of the phase: forward, and the weak glow of a cloud with the sun behind you.
const float FORWARD_G = 0.60;
const float BACK_G = -0.25;
const float FORWARD_SHARE = 0.55;
// How much of the powder effect shows with the sun behind you (none looking toward it).
const float POWDER = 0.75;
// The silver lining: a narrow lobe round the sun, past the exposure curve (which tops out at paper
// white), so thin cloud before the sun outshines the rest of the sky.
const float SILVER_G = 0.88;
const float SILVER = 0.012;
const float SILVER_MAX = 2.0;
// The cone of samples toward the sun: how far along each lies (the middle of the stretch it stands
// for), how long that stretch is, and how far aside it may lie, as a share of its distance.
const int CONE_SAMPLES = 5;
const float CONE_AT[CONE_SAMPLES] = float[](1.5, 5.0, 11.0, 21.5, 38.0);
const float CONE_SPAN[CONE_SAMPLES] = float[](3.0, 4.0, 8.0, 13.0, 20.0);
const float CONE_END = 48.0;
const float CONE_SPREAD = 0.25;
const vec3 CONE_ASIDE[CONE_SAMPLES] = vec3[](vec3(0.38, 0.92, -0.05), vec3(-0.70, -0.17, 0.69),
        vec3(0.55, -0.61, -0.57), vec3(-0.32, 0.45, -0.83), vec3(0.18, -0.40, 0.90));
// Samples nearest the point that read the finest noise: farther ones only add up.
const int CONE_FINE = 2;
// Skylight at a cloud's base against its top; how strongly the cloud above dims it, and at most.
const float SKY_AT_BASE = 0.32;
const float SKY_OCCLUSION = 0.5;
const float SKY_OCCLUSION_MAX = 0.6;
// Cloud light has an exposure curve of its own: sunlit tops approach white while the greys of shaded
// sides and bases survive. It tops out where the game's film curve shows white.
const float EXPOSURE = 1.7;
const float WHITE = 1.6;
const float HAZE = 0.65;        // share of the sky's colour a cloud at the end of sight takes

const float FLASH_RADIUS = 130.0;
const vec3 FLASH_COLOR = vec3(0.75, 0.8, 1.0);
// Golden-hour fall-off of the sunlight with the angle from the sun: a gaussian SUNSET_LOBE wide
// (radians) over a floor of SUNSET_BACK opposite it, complete at this warmth of the light (1 - blue
// over the brightest channel; SkyLight's GOLDEN_SUN).
const float SUNSET_LOBE = 1.222;
const float SUNSET_BACK = 0.25;
const float SUNSET_WARMTH = 0.48;

// What the light needs to know about a view ray, the same for all its samples.
struct VolHostRay {
    float phase;        // of light scattered once
    float deepPhase;    // ...and many times
    float powder;
    float silver;       // of the silver lining, before occlusion
    float falloff;      // sunsetFalloff
    vec3 ambient;       // the sky's light on cloud seen this way
    vec3 haze;          // the sky behind it
    float tFog;         // where rain and ground fog end: the first cloud
};

// The key light reaching height y.
vec3 keyLightAt(float y) {
    float n = float(textureSize(u_keyLightLut, 0).x);
    float u = clamp((y - CLOUD_SLAB_BOTTOM) / (CLOUD_HIGH_TOP - CLOUD_SLAB_BOTTOM), 0.0, 1.0);
    return textureLod(u_keyLightLut, vec2((u * (n - 1.0) + 0.5) / n, 0.5), 0.0).rgb;
}

// How much of the sunlight a cloud in view direction cosTheta from the sun shows: all toward it, 1
// everywhere outside the golden hour.
float sunsetFalloff(float cosTheta) {
    float warmth = 1.0 - u_sunColor.b / max(max(u_sunColor.r, u_sunColor.g), max(u_sunColor.b, 1e-4));
    float angle = acos(clamp(cosTheta, -1.0, 1.0));
    float lobe = mix(SUNSET_BACK, 1.0, exp(-0.5 * angle * angle / (SUNSET_LOBE * SUNSET_LOBE)));
    return mix(1.0, lobe, smoothstep(0.0, SUNSET_WARMTH, warmth));
}

// Henyey-Greenstein, scaled so isotropic scattering is 1.
float hg(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / pow(max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4), 1.5);
}

float cloudPhase(float cosTheta, float k) {
    return mix(hg(cosTheta, BACK_G * k), hg(cosTheta, FORWARD_G * k), FORWARD_SHARE);
}

// Sunlight sent to the eye by cloud with optical depth `od` between it and the sun: the guide's
// 2 e^-d (1 - e^-2d) HG where powder shows, e^-d HG where it does not, plus the deep light.
float sunScatter(VolHostRay host, float od) {
    float powder = mix(1.0, 1.0 - exp(-2.0 * od), host.powder);
    float once = exp(-od) * host.phase * mix(1.0, 2.0, host.powder);
    return (once + DEEP_SHARE * exp(-DEEP_ABSORPTION * od) * host.deepPhase * (1.0 + 0.5 * host.powder)) * powder;
}

// Optical depth of the cloud between p and the sun.
float sunDepth(vec3 p, float footprint, int quality) {
    float sum = 0.0;
    for (int i = 0; i < CONE_SAMPLES; i++) {
        vec3 q = p + CONE_AT[i] * (u_sunDir + CONE_SPREAD * CONE_ASIDE[i]);
        VolSite site = volSite(q);
        bool covered;
        sum += CONE_SPAN[i] * volSample(site, q, max(footprint, 0.5 * CONE_SPAN[i]),
                i < CONE_FINE && quality == VOL_QUALITY_FULL ? VOL_QUALITY_FULL : VOL_QUALITY_LIGHT, covered).shadow;
    }
    return sum + volLightDepth(p + CONE_END * u_sunDir).r;
}

vec3 exposed(vec3 lit) {
    return WHITE * (1.0 - exp(-EXPOSURE / WHITE * lit));
}

// Lightning light at p: each flash lights the cloud near it, not the whole storm.
float flashAt(vec3 p) {
    float sum = 0.0;
    for (int k = 0; k < 4; k++) {
        vec4 f = u_flashes[k];
        if (f.w > 0.0) sum += f.w * (1.0 - smoothstep(0.0, FLASH_RADIUS, distance(p, f.xyz)));
    }
    return sum;
}

VolHostRay volRayBegin(VolRay ray) {
    VolHostRay h;
    float cosTheta = dot(ray.dir, u_sunDir);
    h.phase = cloudPhase(cosTheta, 1.0);
    h.deepPhase = cloudPhase(cosTheta, 0.4);
    h.powder = POWDER * clamp(0.5 - 0.5 * cosTheta, 0.0, 1.0);
    h.silver = SILVER * hg(cosTheta, SILVER_G);
    h.falloff = sunsetFalloff(cosTheta);
    h.haze = masonFogHorizonFrom(u_hazeColor, ray.dir);
    h.ambient = mix(u_ambientClear, u_ambientColor, min(masonSunsetWeight(ray.dir), 1.0));
    h.tFog = cloudLayerEntry(ray.origin.y, ray.dir.y);
    return h;
}

// The light a sample sends to the eye. depth = the light volume's optical depth
// toward the sun, and toward the sky.
vec3 volShade(VolRay ray, VolHostRay host, VolSite v, VolSample vs, vec3 p, float t, vec3 depth, int quality) {
    CloudSample s = v.cloud;
    // The base of a cloud sees less of the sky than its top, and less still with cloud right above
    // it: in shade, skylight is the only light, and this is what shapes it.
    float sky = mix(SKY_AT_BASE, 1.0, sqrt(s.height)) * mix(1.0 - SKY_OCCLUSION_MAX, 1.0, exp(-SKY_OCCLUSION * depth.g));
    if (u_sunCone && quality != VOL_QUALITY_LOW) depth.r = sunDepth(p, t * ray.pixelAngle, quality);
    float albedo = mix(mix(1.0, 0.74, v.site.wet), 0.62, v.site.storm);
    vec3 key = keyLightAt(p.y);
    vec3 lit = exposed(albedo * (key * (host.falloff * sunScatter(host, depth.r)) + host.ambient * sky)
            + FLASH_COLOR * flashAt(p));
    lit += key * min(host.silver * exp(-depth.r), SILVER_MAX);
    if (u_cloudLodDebug && quality > VOL_QUALITY_FULL) {
        lit = mix(lit, quality == VOL_QUALITY_MEDIUM ? vec3(0.1, 0.9, 0.1) : vec3(0.9, 0.1, 0.1), 0.5);
    }
    return lit;
}

// All of it is in the slab.
void volBefore(VolRay ray, VolHostRay host, inout VolGathered g) {}
void volAfter(VolRay ray, VolHostRay host, inout VolGathered g) {}

// The air between the eye and the cloud: aerial perspective, like the terrain's distance fog. Mixed as the
// screen shows it, once for all the ray gathered (fog.glsl: a sky colour is a screen colour).
void haze(VolRay ray, VolHostRay host, inout VolGathered g) {
    if (g.opacitySum < 1e-4) return;
    float dist = g.distanceSum / g.opacitySum * ray.across;
    vec3 seen = masonFogToMix(g.light / g.opacitySum);
    g.light = g.opacitySum * masonFogFromMix(mix(seen, host.haze, HAZE * smoothstep(0.0, u_fadeEnd, dist)));
}

// Rain and snow between the eye and the cloud. The scene behind is already fogged along this whole
// stretch, and the composite gives scene * T + light: so the cloud's light is dimmed by the fog in
// front, and the fog's own light is added for the share of the scene the cloud hides. The Shade's
// ground fog the same way.
void volFinish(VolRay ray, VolHostRay host, inout VolGathered g) {
    haze(ray, host, g);
    vec4 fog = masonFogMedium(host.tFog);
    g.light = g.light * fog.a + fog.rgb * (1.0 - g.transmittance);
    fog = masonFogGround(ray.dir, host.tFog);
    g.light = g.light * fog.a + fog.rgb * (1.0 - g.transmittance);
}

#endif // VOL_LIGHT_BAKE
