// Stonebreak's clouds as a module of the engine's volumetrics pass (Open Mason cx_volume_*,
// /shaders/volume/volume_common.glsl; CloudRenderer builds the pass from this file). The pass marches
// the slab of the clouds, bakes the light volume the samples are lit from, accumulates over frames
// and composites; this file says what the clouds are and how they look.
//
// Both follow Andrew Schneider's "Real-Time Volumetric Cloudscapes" (GPU Pro 7; SIGGRAPH 2015).
// The body is cloud_shape.glsl's. The light on it:
//  - Beer's law: sunlight dies away with the cloud it has crossed: samples of the carved cloud in a
//    cone toward the sun, and past them the pass's light volume as the guide's far one (sunDepth).
//    All the shading of billows and creases is this shadow; no noise tints the cloud;
//  - in-scattering: a cloud is lit by the cloud round it, so the thin rims of its billows and its base, with little
//    about them, are its dark parts, and the creases between billows its bright ones (inScatter);
//  - Henyey-Greenstein: droplets scatter forward, so cloud before the sun glows and has a silver
//    lining;
//  - close by, the light that is left in a cloud's shade comes mostly from the bright horizon under the sun, and rakes
//    over it: samples of the carved cloud that way show each lump of an underside by its own shadow (rakedLight). Not the
//    guide's, whose clouds are never this near;
//  - rain clouds take in more of it all, which alone darkens them (no grey is mixed in), and skylight grows with
//    height through a cloud.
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

#define VOL_MODULE_CLEAR 1
float volClear(vec3 p, vec3 dir, float bend) {
    return cloudClear(p, dir, bend);
}

struct VolSite {
    CloudSite site;
    CloudSample cloud;
};

VolSite volSite(vec3 p) {
    VolSite v;
    v.site = cloudSiteAtHeight(p.xz, p.y);
    v.cloud = CloudSample(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0);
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
    float light = ext * cloudAbsorption(v.cloud.wet, v.cloud.storm);
    return VolSample(ext * v.cloud.solid, light, light);
}

float volLightEntry(vec3 p, vec3 dir, int light) {
    return 0.0;     // nothing above the slab
}

#ifndef VOL_LIGHT_BAKE

#include "/shaders/atmosphere/fog.glsl"

uniform vec3 u_sunColor;        // the key light on the highest cloud (its warmth gates sunsetFalloff)
uniform sampler2D u_keyLightLut; // the key light from CLOUD_SLAB_BOTTOM to CLOUD_SLAB_TOP
uniform vec3 u_ambientColor;    // the sky's light on the cloud where the sky is gold...
uniform vec3 u_ambientClear;    // ...and where it is not
uniform vec3 u_glowColor;       // the sunset's gold and red, which come from the horizon
uniform vec3 u_ambientRain;     // times this on rain cloud and storms, which stay a slate grey
uniform vec3 u_hazeColor;       // distant clouds fade toward this (the sky without the gold)
uniform float u_fadeStart;      // clouds thin out with horizontal distance...
uniform float u_fadeEnd;        // ...and are gone here
// Lightning: up to four live flashes, xyz = render-space light point inside the storm, w = intensity
// (0 = unused). Each lights only the cloud near it.
uniform vec4 u_flashes[4];
uniform vec3 u_eye;             // render space
uniform bool u_sunCone;         // samples of the carved cloud toward the sun (sunDepth), or the light volume alone
uniform bool u_cloudLodDebug;   // tints the quality levels (CloudLod)

const float MIN_TRANSMITTANCE = 0.01;

// Light scattered many times gets deeper into a cloud than Beer's law lets the first through: a
// second, slower and more even term. Without it thick cloud is black, not grey.
const float DEEP_SHARE = 0.60;
const float DEEP_ABSORPTION = 0.22;
const float IN_SCATTER_DEPTH = 2.0;
// The phase's eccentricity: a little more light goes on forward than comes back (GPU Pro 7, p. 112)...
const float PHASE_G = 0.20;
// ...and the light many times scattered has forgotten most of that.
const float DEEP_PHASE_G = 0.08;
// With the sun behind it, a cloud glows round its rims well away from the sun: a wider lobe of light scattered once, which
// no longer comes through where the cloud is thick.
const float RIM_G = 0.60;
const float RIM_GLOW = 0.24;
// The guide's factor for what the dark edges take (p. 116).
const float EDGE_GAIN = 2.0;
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
const float CONE_SPREAD = 0.25;
const vec3 CONE_ASIDE[CONE_SAMPLES] = vec3[](vec3(0.38, 0.92, -0.05), vec3(-0.70, -0.17, 0.69),
        vec3(0.55, -0.61, -0.57), vec3(-0.32, 0.45, -0.83), vec3(0.18, -0.40, 0.90));
// Samples nearest the point that read the finest noise: farther ones only add up.
const int CONE_FINE = 2;
// ...and of a storm this many: it is so thick that the light volume has the rest right, and each costs more.
const int CONE_STORM = 3;
// Behind cloud that lets less than this through, those are the only ones: the light volume says the rest.
const float CONE_HIDDEN = 0.75;
// Past its near cascade the light volume's texels are so wide that the sunlit face of a tower reads the dark inside of
// it: the volume is asked this much nearer the sun there. Far samples look at the cloud on the way just once, and only
// a storm's: smaller cloud has no such inside.
const float LIGHT_BLUR = 40.0;
const float FAR_LOOK = 40.0;
// ...and each of those texels is one sample of the cloud, unlike its neighbours: the mean of four taps, this far apart.
const float BLUR_TAPS = 22.0;
// Skylight at a cloud's base against its top; how strongly the cloud above dims it, and at most.
const float SKY_AT_BASE = 0.32;
const float SKY_OCCLUSION = 0.5;
const float SKY_OCCLUSION_MAX = 0.6;
// ...and at a billow's rim against its middle, as the sunlight's inScatter. Not the guide's, but in a storm's shade there
// is no other light to show its billows by. Fair cloud is small: the sky gets into it from all sides.
const float SKY_AT_RIM = 0.8;
const float SKY_AT_RIM_WET = 0.4;
// ...and in the creases between a storm's billows, against where they bulge: a tower stands in its own anvil's shade.
const float SKY_IN_CREASE = 0.45;
// The light that rakes over cloud close by: how far under the horizon it comes from (a slope), where the two samples of
// the cloud in its way lie, blocks, how much of it cloud takes in, its share of the light in the shade, and how much of it
// gets to an average place, which stays as bright as it was.
const float RAKE_SLOPE = 0.35;
const vec2 RAKE_AT = vec2(3.0, 9.0);
const float RAKE_ABSORPTION = 0.5;
const float RAKE_SHARE = 0.25;
const float RAKE_MEAN = 0.65;
// It fades out between these widths of a pixel, in blocks.
const vec2 RAKE_FADE = vec2(0.40, 1.00);
// Behind cloud that lets less than this through, a sample takes the last one's.
const float RAKE_HIDDEN = 0.5;
float gRaked = 1.0;
// Cloud light has an exposure curve of its own: sunlit tops approach white while the greys of shaded
// sides and bases survive. It tops out where the game's film curve shows white.
const float EXPOSURE = 1.7;
const float WHITE = 1.6;
// Share of the sky's colour the farthest clouds take, and the share of the way there from which they take any.
const float HAZE = 0.55;
const float HAZE_FROM = 0.10;
// The haze lies low: cloud at the second height keeps this share of it.
const vec2 HAZE_HEIGHTS = vec2(260.0, 800.0);
const float HAZE_HIGH = 0.45;

const float FLASH_RADIUS = 130.0;
const float FLASH_FAR = 0.08;
const vec3 FLASH_COLOR = vec3(0.75, 0.8, 1.0);
// Golden-hour fall-off of the sunlight with the angle from the sun: a gaussian SUNSET_LOBE wide
// (radians) over a floor of SUNSET_BACK opposite it, complete at this warmth of the light (1 - blue
// over the brightest channel; SkyLight's GOLDEN_SUN).
// The sunset's horizon lights a cloud from below: what its top gets of that, and dark rain cloud.
const float GLOW_AT_TOP = 0.35;
const float GLOW_ON_RAIN = 0.4;
const float SUNSET_LOBE = 1.222;
const float SUNSET_BACK = 0.25;
const float SUNSET_WARMTH = 0.48;

// What the light needs to know about a view ray, the same for all its samples.
struct VolHostRay {
    float phase;        // of light scattered once
    float deepPhase;    // ...and many times
    float silver;       // of the silver lining, before occlusion
    float rim;          // ...and of the wider glow of the rims
    float falloff;      // sunsetFalloff
    vec3 glow;          // the sunset horizon's light on cloud seen this way
    vec3 ambient;       // the sky's light on cloud seen this way
    vec3 haze;          // the sky behind it
    float tFog;         // where rain and ground fog end: the first cloud
};

// The key light reaching height y.
vec3 keyLightAt(float y) {
    float n = float(textureSize(u_keyLightLut, 0).x);
    float u = clamp((y - CLOUD_SLAB_BOTTOM) / (CLOUD_SLAB_TOP - CLOUD_SLAB_BOTTOM), 0.0, 1.0);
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

// The share of the light round a sample that finds its way into it (the guide's in-scatter probability, SIGGRAPH 2017):
// little at the rim of a billow, with hardly any cloud about to send it on, so creases are light and bulges have dark
// edges; and little at the base, with nothing under it. Once light has come through some cloud (od) it is even.
float inScatter(CloudSample s, float od) {
    float depth = 0.05 + pow(s.inside, mix(0.5, 2.0, smoothstep(0.3, 0.85, s.height)));
    float base = pow(mix(0.1, 1.0, clamp((s.height - 0.07) / 0.07, 0.0, 1.0)), 0.8);
    return mix(depth, 1.0, clamp(od / IN_SCATTER_DEPTH, 0.0, 1.0)) * base;
}

// Sunlight sent to the eye by cloud with optical depth `od` between it and the sun: Beer's law and the phase for light
// scattered once, the deep light, of which `raked` gets here, for the rest, and what finds its way in of both.
float sunScatter(VolHostRay host, CloudSample s, float od, float raked) {
    float once = EDGE_GAIN * exp(-od) * host.phase;
    float deep = DEEP_SHARE * exp(-DEEP_ABSORPTION * od) * host.deepPhase * raked;
    return (once + deep) * inScatter(s, od);
}

// What the light in a cloud's shade is at p, against the average, by the carved cloud in the way of the bright horizon.
float rakedLight(vec3 p, float footprint) {
    float shown = 1.0 - smoothstep(RAKE_FADE.x, RAKE_FADE.y, footprint);
    if (shown <= 0.0) return 1.0;
    float level = length(u_sunDir.xz);
    vec2 side = level > 1e-3 ? u_sunDir.xz / level : vec2(1.0, 0.0);
    vec3 dir = normalize(vec3(side.x, -RAKE_SLOPE, side.y));
    VolSite column = volSite(p);
    float od = 0.0;
    for (int i = 0; i < 2; i++) {
        vec3 q = p + RAKE_AT[i] * dir;
        VolSite site = column;
        site.site.xz += q.xz - p.xz;
        site.site.at = q.xz;
        bool covered;
        float span = i == 0 ? 0.5 * (RAKE_AT.x + RAKE_AT.y) : RAKE_AT.y - RAKE_AT.x;
        volSample(site, q, max(footprint, 0.25 * RAKE_AT[i]), VOL_QUALITY_FULL, covered);
        od += span * extinction(site.cloud);
    }
    return mix(1.0, exp(-RAKE_ABSORPTION * od) / RAKE_MEAN, RAKE_SHARE * shown);
}

// Optical depth of the cloud between the sun and the point `away` blocks nearer to it than p.
float sunDepthFrom(vec3 p, float away) {
    float far = 1.0 - volLightWeight(p.xz, 0);
    vec3 q = p + (away + LIGHT_BLUR * far) * u_sunDir;
    if (far <= 0.0 || gVolTransmittance < CONE_HIDDEN) return volLightDepth(q).r;
    float a = BLUR_TAPS * far;
    return 0.25 * (volLightDepth(q + a * vec3(1.0, 1.0, 1.0)).r + volLightDepth(q + a * vec3(-1.0, 1.0, -1.0)).r
            + volLightDepth(q + a * vec3(1.0, -1.0, -1.0)).r + volLightDepth(q + a * vec3(-1.0, -1.0, 1.0)).r);
}

// Optical depth of the cloud between p and the sun.
float sunDepth(vec3 p, float footprint, int quality, bool storm) {
    if (quality == VOL_QUALITY_LOW || storm && quality != VOL_QUALITY_FULL) {
        if (!storm) return volLightDepth(p).r;
        if (gVolTransmittance < CONE_HIDDEN) return sunDepthFrom(p, FAR_LOOK);
        bool covered;
        VolSite column = volSite(p);
        vec3 q = p + 0.5 * FAR_LOOK * u_sunDir;
        column.site.xz += q.xz - p.xz;
        column.site.at = q.xz;
        return FAR_LOOK * volSample(column, q, max(footprint, 0.5 * FAR_LOOK), VOL_QUALITY_LIGHT, covered).shadow
                + sunDepthFrom(p, FAR_LOOK);
    }
    // The clouds' columns change over a hundred blocks: p's own serves the whole cone.
    VolSite column = volSite(p);
    int samples = gVolTransmittance < CONE_HIDDEN ? CONE_FINE : storm ? CONE_STORM : CONE_SAMPLES;
    float sum = 0.0;
    for (int i = 0; i < samples; i++) {
        vec3 q = p + CONE_AT[i] * (u_sunDir + CONE_SPREAD * CONE_ASIDE[i]);
        VolSite site = column;
        site.site.xz += q.xz - p.xz;
        site.site.at = q.xz;
        bool covered;
        sum += CONE_SPAN[i] * volSample(site, q, max(footprint, 0.5 * CONE_SPAN[i]),
                i < CONE_FINE && quality == VOL_QUALITY_FULL ? VOL_QUALITY_FULL : VOL_QUALITY_LIGHT, covered).shadow;
    }
    float end = CONE_AT[samples - 1] + 0.5 * CONE_SPAN[samples - 1];
    return sum + sunDepthFrom(p, end);
}

// By its brightest channel, the others in step: each on a curve of its own, a sunset's gold and red would wash out to beige.
vec3 exposed(vec3 lit) {
    float most = max(max(lit.r, lit.g), max(lit.b, 1e-4));
    return lit * (WHITE * (1.0 - exp(-EXPOSURE / WHITE * most)) / most);
}

// Lightning light at p: each flash lights the cloud near it, not the whole storm.
float flashAt(vec3 p) {
    float sum = 0.0;
    for (int k = 0; k < 4; k++) {
        vec4 f = u_flashes[k];
        if (f.w > 0.0) {
            // A far one lights a wider part of its storm, or it would not be seen.
            float reach = max(FLASH_RADIUS, FLASH_FAR * distance(f.xyz, u_eye));
            sum += f.w * (1.0 - smoothstep(0.0, reach, distance(p, f.xyz)));
        }
    }
    return sum;
}

VolHostRay volRayBegin(VolRay ray) {
    VolHostRay h;
    float cosTheta = dot(ray.dir, u_sunDir);
    h.phase = hg(cosTheta, PHASE_G);
    h.deepPhase = hg(cosTheta, DEEP_PHASE_G);
    h.silver = SILVER * hg(cosTheta, SILVER_G);
    // Even light has its share already.
    h.rim = RIM_GLOW * max(hg(cosTheta, RIM_G) - 1.0, 0.0);
    h.falloff = sunsetFalloff(cosTheta);
    h.glow = u_glowColor * h.falloff;
    h.haze = masonFogHorizonFrom(u_hazeColor, ray.dir);
    h.ambient = mix(u_ambientClear, u_ambientColor, min(masonSunsetWeight(ray.dir), 1.0));
    h.tFog = ray.entry;
    return h;
}

// The light a sample sends to the eye. depth = the light volume's optical depth
// toward the sun, and toward the sky.
vec3 volShade(VolRay ray, VolHostRay host, VolSite v, VolSample vs, vec3 p, float t, vec3 depth, int quality) {
    CloudSample s = v.cloud;
    // The base of a cloud sees less of the sky than its top, and less still with cloud right above
    // it: in shade, skylight is the only light, and this is what shapes it.
    float sky = mix(SKY_AT_BASE, 1.0, sqrt(s.height)) * mix(1.0 - SKY_OCCLUSION_MAX, 1.0, exp(-SKY_OCCLUSION * depth.g))
            * mix(mix(SKY_AT_RIM, SKY_AT_RIM_WET, s.wet), 1.0, s.inside)
            * mix(SKY_IN_CREASE, 1.0, s.bulge);
    float raked = 1.0;
    if (u_sunCone) {
        depth.r = sunDepth(p, t * ray.pixelAngle, quality, s.storm > 0.0);
        if (quality == VOL_QUALITY_FULL) {
            if (gVolTransmittance > RAKE_HIDDEN) gRaked = rakedLight(p, t * ray.pixelAngle);
            raked = gRaked;
        }
    }
    vec3 key = keyLightAt(p.y);
    // A storm's tower is as pale as fair cloud (STORM_PALE_WET), and its shade is still a storm's.
    vec3 ambient = host.ambient * mix(vec3(1.0), u_ambientRain, max(s.wet, min(4.0 * s.storm, 0.6)));
    vec3 lit = exposed(key * (host.falloff * sunScatter(host, s, depth.r, raked)) + ambient * (sky * raked)
            + host.glow * (raked * mix(1.0, GLOW_AT_TOP, s.height) * mix(1.0, GLOW_ON_RAIN, s.wet))
            + key * (host.falloff * host.rim * exp(-depth.r)) + FLASH_COLOR * flashAt(p));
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
    float t = g.distanceSum / g.opacitySum;
    float dist = t * ray.across;
    float y = ray.origin.y + (ray.dir.y + ray.bend * t) * t;
    float amount = HAZE * smoothstep(HAZE_FROM * u_fadeEnd, u_fadeEnd, dist) * mix(1.0, HAZE_HIGH, smoothstep(HAZE_HEIGHTS.x, HAZE_HEIGHTS.y, y));
    vec3 seen = masonFogToMix(g.light / g.opacitySum);
    g.light = g.opacitySum * masonFogFromMix(mix(seen, host.haze, amount));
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
