// What cloud stands over a place: the one rule for it, compiled twice. The shaders include this
// file, and so does the weather library (native/src/weather/cloud_field.cpp), which answers rain,
// lightning and sound with it. So the rain falls from the cloud that is drawn, and there is no
// second copy to keep in step.
//
// Written in what GLSL and C++ have in common: floats with an f suffix, structs filled member by
// member, plain functions, and clamp / mix / smoothstep / min / max / sqrt. No vectors, no `out`.
//
// The guide is Andrew Schneider, "Real-Time Volumetric Cloudscapes" (GPU Pro 7; SIGGRAPH 2015).
// A place has a coverage (is there cloud), a type (how tall, how dark) and a precipitation, and
// 3D noise carves the body from them (cloud_shape.glsl).
#ifndef CLOUD_COLUMN_GLSL
#define CLOUD_COLUMN_GLSL

#ifdef __cplusplus
#define CLOUD_CONST inline constexpr float
#define CLOUD_FUNCTION inline
#else
#define CLOUD_CONST const float
#define CLOUD_FUNCTION
#endif

// The slab every low cloud lies in, blocks.
CLOUD_CONST CLOUD_SLAB_BOTTOM = 152.0f;
CLOUD_CONST CLOUD_SLAB_TOP = 400.0f;
// The high clouds above it: altocumulus and cirrus, as solid as the low ones.
CLOUD_CONST CLOUD_HIGH_BOTTOM = 440.0f;
CLOUD_CONST CLOUD_HIGH_TOP = 490.0f;
CLOUD_CONST CLOUD_HIGH_COVER = 0.52f;

// Blocks a cell of the pattern maps spans, and their cells a side.
CLOUD_CONST CLOUD_CELL = 12.0f;
CLOUD_CONST CLOUD_MAP_CELLS = 1024.0f;

// Wind shear: the upper parts of a cloud are carried downwind of its base, this many blocks per
// block above the pivot. The columns below are the cloud at the pivot, so rain falls from where
// the base is drawn.
CLOUD_CONST CLOUD_SHEAR = 0.25f;
CLOUD_CONST CLOUD_SHEAR_PIVOT = 176.0f;

// Coverage: how much of the 3D noise shows as cloud, 0 where the lift and the pattern (about 0) together
// are below CLOUD_COVER_NONE, 1 above CLOUD_COVER_FULL. It is broad: it says how cloudy a place is, never
// where one cloud ends. The noise does that.
CLOUD_CONST CLOUD_COVER_NONE = -0.25f;
CLOUD_CONST CLOUD_COVER_FULL = 0.75f;
// Heaped cloud never closes: the noise must stand out of it as separate heads.
CLOUD_CONST CLOUD_HEAP_COVER = 0.68f;

// Type: 0 = stratus, a thin level sheet .. 1 = cumulus, heaps this tall at most; rain and storm go on from
// there to cumulonimbus.
CLOUD_CONST CLOUD_FAIR_BASE = 176.0f;
CLOUD_CONST CLOUD_STRATUS = 28.0f;
CLOUD_CONST CLOUD_CUMULUS = 200.0f;
// Rain cloud: a deck this tall...
CLOUD_CONST CLOUD_RAIN_BASE = 164.0f;
CLOUD_CONST CLOUD_RAIN_TOP = 270.0f;
// ...and where it storms, towers through the whole slab.
CLOUD_CONST CLOUD_STORM_BASE = 152.0f;
CLOUD_CONST CLOUD_STORM_TOP = 394.0f;

// Moisture from which it rains and rains fully, and storms and storms fully.
CLOUD_CONST CLOUD_WET_RAIN = 0.64f;
CLOUD_CONST CLOUD_WET_RAIN_FULL = 0.80f;
CLOUD_CONST CLOUD_WET_STORM = 0.91f;
CLOUD_CONST CLOUD_WET_STORM_FULL = 1.05f;
// How much the pattern moves a column's own moisture: storm towers stand up as separate cells.
CLOUD_CONST CLOUD_WET_CELLS = 0.26f;
// Cover of raining cloud: precipitation makes its own (at least 70%, Schneider).
CLOUD_CONST CLOUD_RAIN_COVER = 0.94f;

// Sea of clouds: a temperature inversion's lid spreads the cloud out under it into a level, closed deck.
CLOUD_CONST CLOUD_DECK_TOP = 210.0f;

// The weather over a place, smooth over a hundred blocks (WeatherMap).
struct CloudLocal {
    float lift;         // added to the pattern before the threshold: how cloudy it is
    float wet;          // moisture: rain, storm
    float deck;         // 0..1: how far an inversion has levelled the cloud
    float instability;  // 0..1: calm day of small flat puffs .. day of tall heaps
};

// The pattern over a place, each -0.5 .. 0.5 about 0 (CloudField's noise, two epochs mixed).
struct CloudPattern {
    float broad;        // more and less cloud, over 700 blocks...
    float fine;         // ...and over 300
    float type;
    float high;
};

struct CloudColumn {
    float cover;        // 0 = clear .. 1 = overcast
    float base;         // blocks
    float top;          // the highest its clouds may grow
    float rain;         // rain or snow falling, 0..1
    float wet;          // 0..1: rain cloud
    float storm;        // 0..1: thundercloud
    float deck;
    float high;         // the high clouds: 0 = none, above = altocumulus, below = cirrus
};

CLOUD_FUNCTION CloudColumn cloudResolve(CloudLocal w, CloudPattern p) {
    CloudColumn col;
    float n = 0.9f * p.broad + 0.7f * p.fine;
    // Its own moisture: storms stand out of a rain area as cells.
    float wet = w.wet + CLOUD_WET_CELLS * n;
    float cover = smoothstep(CLOUD_COVER_NONE, CLOUD_COVER_FULL, w.lift + n);
    // Moist air rains only where there is cloud to begin with.
    float cloudy = smoothstep(0.15f, 0.45f, cover);
    float rain = cloudy * smoothstep(CLOUD_WET_RAIN, CLOUD_WET_RAIN_FULL, wet);
    float storm = cloudy * smoothstep(CLOUD_WET_STORM, CLOUD_WET_STORM_FULL, wet);
    float deck = w.deck * (1.0f - rain);
    col.wet = rain;
    col.storm = storm;
    col.deck = deck;

    // Unsettled air heaps cloud up; an overcast sky is mostly sheets.
    float type = clamp(0.42f + 0.75f * w.instability + 1.5f * p.type - 0.25f * smoothstep(0.6f, 1.0f, cover), 0.0f, 1.0f);
    cover = min(cover, mix(1.0f, CLOUD_HEAP_COVER, type));
    col.cover = mix(mix(cover, 1.0f, deck), CLOUD_RAIN_COVER, rain);
    float top = CLOUD_FAIR_BASE + mix(CLOUD_STRATUS, CLOUD_CUMULUS, type);
    top = mix(top, CLOUD_RAIN_TOP + 60.0f * p.type, rain);
    top = mix(top, CLOUD_STORM_TOP + min(0.0f, 120.0f * p.type), storm);
    col.top = mix(top, CLOUD_DECK_TOP, deck);
    col.base = mix(mix(CLOUD_FAIR_BASE, CLOUD_RAIN_BASE, rain), CLOUD_STORM_BASE, storm);
    col.rain = rain * mix(0.6f, 1.0f, storm);

    // Never closed: heads and fibres with sky between them.
    col.high = CLOUD_HIGH_COVER * smoothstep(0.0f, 0.6f, 0.22f + 0.30f * clamp(w.lift, -1.0f, 1.0f) + 1.4f * p.high) * clamp(8.0f * p.type, -1.0f, 1.0f);
    return col;
}

#endif
