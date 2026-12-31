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

// The slab all cloud lies in, blocks; but for a supercell it ends at CLOUD_CALM_TOP.
CLOUD_CONST CLOUD_SLAB_BOTTOM = 152.0f;
CLOUD_CONST CLOUD_SLAB_TOP = 1010.0f;
CLOUD_CONST CLOUD_CALM_TOP = 690.0f;
// The highest a low cloud grows: everything that has its base down there, heaps and towers.
CLOUD_CONST CLOUD_LOW_TOP = 650.0f;
// Two thin layers with weather of their own, which a tower may stand through: altocumulus, which closes
// into altostratus ahead of a warm front, and cirrus. As solid as the low clouds.
CLOUD_CONST CLOUD_MID_BOTTOM = 430.0f;
CLOUD_CONST CLOUD_MID_TOP = 480.0f;
CLOUD_CONST CLOUD_HIGH_BOTTOM = 640.0f;
CLOUD_CONST CLOUD_HIGH_TOP = 690.0f;
// Their cover: heads packed into a group, or none; fibres with sky between them; and altostratus, which is closed.
CLOUD_CONST CLOUD_HEADS_COVER = 0.60f;
CLOUD_CONST CLOUD_THIN_COVER = 0.52f;
CLOUD_CONST CLOUD_SHEET_COVER = 0.90f;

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
// where one cloud ends. The noise does that. Little cover shows as lone specks, the noise's peaks, so the
// way from none to plenty is short: clouds stand in groups with clear sky between them.
CLOUD_CONST CLOUD_COVER_NONE = 0.0f;
CLOUD_CONST CLOUD_COVER_FULL = 0.50f;
// Heaped cloud never closes: the noise must stand out of it as separate heads.
CLOUD_CONST CLOUD_HEAP_COVER = 0.68f;

// Type: 0 = stratus, a thin level sheet .. 1 = cumulus, heaps this tall at most; rain and storm go on from
// there to cumulonimbus.
// Where the air is dry the base is high (CloudLocal.base).
CLOUD_CONST CLOUD_STRATUS = 28.0f;
CLOUD_CONST CLOUD_CUMULUS = 170.0f;
// One group of clouds has its base this much higher or lower than the air says, and the next another.
CLOUD_CONST CLOUD_BASE_SPREAD = 12.0f;
// What unstable air adds in the middle of a mass of cloud: there one updraft shelters the next, and
// heaps grow on into towers. At its edge the dry air around eats them, and they stay small.
CLOUD_CONST CLOUD_TOWERING = 260.0f;
// Rain cloud: a deck this tall...
CLOUD_CONST CLOUD_RAIN_BASE = 164.0f;
CLOUD_CONST CLOUD_RAIN_TOP = 270.0f;
// ...and the foot of a storm, whose towers and anvil are a body of their own (cloud_storm.glsl).
CLOUD_CONST CLOUD_STORM_BASE = 152.0f;
CLOUD_CONST CLOUD_STORM_LOW = 270.0f;
CLOUD_CONST CLOUD_STORM_TOP = 390.0f;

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
CLOUD_CONST CLOUD_DECK_DEPTH = 34.0f;

// The weather over a place, smooth over a hundred blocks (WeatherMap).
struct CloudLocal {
    float lift;         // added to the pattern before the threshold: how cloudy it is
    float wet;          // moisture: rain, storm
    float deck;         // 0..1: how far an inversion has levelled the cloud
    float instability;  // 0..1: calm day of small flat puffs .. day of tall heaps
    float base;         // blocks: where rising air condenses, higher in dry air
    float grow;         // 0..1: how far nothing caps the heaps
    float mid;          // added to the pattern of the middle layer...
    float high;         // ...and of the high one: how much of them there is
};

// The pattern over a place, each -0.5 .. 0.5 about 0 (CloudField's noise, two epochs mixed).
struct CloudPattern {
    float broad;        // more and less cloud, over 900 blocks...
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
    float mid;          // cover of the middle layer...
    float high;         // ...and of the cirrus
};

// How far a mass of cloud reaches up over its base in a place where the pattern is n and type, in air that
// rains and storms this much. Grows with every argument but rain.
CLOUD_FUNCTION float cloudTop(CloudLocal w, float n, float patternType, float type, float rain, float storm) {
    float heaps = w.base + mix(CLOUD_STRATUS, CLOUD_CUMULUS, type)
            + CLOUD_TOWERING * w.grow * type * smoothstep(0.0f, 0.45f, n);
    float sheet = CLOUD_RAIN_TOP + 60.0f * patternType;
    float tower = mix(CLOUD_STORM_LOW, CLOUD_STORM_TOP, clamp(0.45f + 0.35f * w.grow + 0.5f * n + 0.7f * patternType, 0.0f, 1.0f));
    return min(mix(mix(heaps, sheet, rain), tower, storm), CLOUD_LOW_TOP);
}

// The highest cloudTop there can be anywhere in weather w.
CLOUD_FUNCTION float cloudCeiling(CloudLocal w) {
    w.base += CLOUD_BASE_SPREAD;
    float heaps = cloudTop(w, 0.8f, 0.5f, 1.0f, 0.0f, 0.0f);
    float wet = w.wet + 0.8f * CLOUD_WET_CELLS;
    float rain = CLOUD_RAIN_TOP + 30.0f;
    if (wet > CLOUD_WET_STORM) return max(heaps, CLOUD_STORM_TOP);
    return wet > CLOUD_WET_RAIN ? max(heaps, rain) : heaps;
}

CLOUD_FUNCTION CloudColumn cloudResolve(CloudLocal w, CloudPattern p) {
    CloudColumn col;
    // Mostly the broad part, so that clouds gather instead of being strewn about.
    float n = 1.05f * p.broad + 0.45f * p.fine;
    // Its own moisture: storms stand out of a rain area as cells.
    float wet = w.wet + CLOUD_WET_CELLS * n;
    float cover = smoothstep(CLOUD_COVER_NONE, CLOUD_COVER_FULL, w.lift + n);
    // Moist air rains only where there is cloud to begin with.
    float cloudy = smoothstep(0.15f, 0.45f, cover);
    float rain = cloudy * smoothstep(CLOUD_WET_RAIN, CLOUD_WET_RAIN_FULL, wet);
    float storm = cloudy * smoothstep(CLOUD_WET_STORM, CLOUD_WET_STORM_FULL, wet);
    float deck = w.deck * (1.0f - rain);
    // A deck is level.
    w.base += CLOUD_BASE_SPREAD * clamp(2.0f * p.type, -1.0f, 1.0f) * (1.0f - deck);
    col.wet = rain;
    col.storm = storm;
    col.deck = deck;

    // Unsettled air heaps cloud up; an overcast sky is mostly sheets.
    float type = clamp(0.42f + 0.75f * w.instability + 1.5f * p.type - 0.25f * smoothstep(0.6f, 1.0f, cover), 0.0f, 1.0f);
    cover = min(cover, mix(1.0f, CLOUD_HEAP_COVER, type));
    col.cover = mix(mix(cover, 1.0f, deck), CLOUD_RAIN_COVER, rain);
    col.base = mix(mix(w.base, min(w.base, CLOUD_RAIN_BASE), rain), CLOUD_STORM_BASE, storm);
    col.top = mix(cloudTop(w, n, p.type, type, rain, storm), col.base + CLOUD_DECK_DEPTH, deck);
    col.rain = rain * mix(0.6f, 1.0f, storm);

    // One pattern for both, turned over, so that where one is the other mostly is not.
    col.mid = CLOUD_HEADS_COVER * smoothstep(0.25f, 0.54f, w.mid + 1.4f * p.high);
    col.mid = mix(col.mid, CLOUD_SHEET_COVER, smoothstep(0.7f, 1.2f, w.mid + 0.5f * p.high));
    col.high = CLOUD_THIN_COVER * smoothstep(0.0f, 0.6f, w.high - 1.4f * p.high);
    return col;
}

#endif
