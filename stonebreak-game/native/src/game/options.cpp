#include "game/options.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include "mason/lights.h"
#include "mason/settings.h"

#include <array>
#include <cmath>
#include <cstddef>
#include <limits>
#include <numbers>
#include <vector>

namespace stonebreak::options {

namespace {

// Whoever has the engine at hand passes them to mst_add as they are.
static_assert(sizeof(sbg_setting) == sizeof(mst_setting) && offsetof(sbg_setting, max) == offsetof(mst_setting, max)
              && offsetof(sbg_setting, number) == offsetof(mst_setting, number) && offsetof(sbg_setting, choices) == offsetof(mst_setting, choices)
              && offsetof(sbg_setting, choice_count) == offsetof(mst_setting, choice_count));
static_assert(SBG_MAX_LIGHT_SOURCES == MLT_MAX_NEAR + MLT_MAX_FAR);

constexpr double kOpen = std::numeric_limits<double>::infinity();

struct Range {
    double min = -kOpen;
    double max = kOpen;
    double step = 0;
};

constexpr sbg_setting flag(const char* name, bool initial) { return {name, MST_BOOL, 0, -kOpen, kOpen, 0, initial ? 1.0 : 0.0, nullptr, nullptr, 0, 0}; }
constexpr sbg_setting integer(const char* name, int32_t initial, Range r = {}) { return {name, MST_INT, 0, r.min, r.max, r.step, double(initial), nullptr, nullptr, 0, 0}; }
constexpr sbg_setting number(const char* name, float initial, Range r) { return {name, MST_FLOAT, 0, r.min, r.max, r.step, double(initial), nullptr, nullptr, 0, 0}; }
constexpr sbg_setting text(const char* name, const char* initial, int32_t flags = 0) { return {name, MST_TEXT, flags, -kOpen, kOpen, 0, 0, initial, nullptr, 0, 0}; }
template <size_t N>
constexpr sbg_setting choice(const char* name, const char* initial, const char* const (&all)[N], int32_t flags = 0) {
    return {name, MST_TEXT, flags, -kOpen, kOpen, 0, 0, initial, all, int32_t(N), 0};
}

constexpr const char* kCrosshairs[] = {"SIMPLE_CROSS", "DOT", "CIRCLE", "SQUARE", "T_SHAPE", "PLUS_DOT"};
constexpr const char* kAntiAliasing[] = {"off", "fxaa", "smaa", "taa"};
constexpr const char* kToneCurves[] = {"aces", "agx"};
constexpr const char* kShadowQualities[] = {"LOW", "MEDIUM", "HIGH"};
constexpr const char* kCloudQualities[] = {"OFF", "LOW", "MEDIUM", "HIGH"};
constexpr const char* kLodQualities[] = {"LOW", "MEDIUM", "HIGH", "ULTRA"};

// One line is a setting. Range, choices and default hold wherever a value comes from: the menu, a document or a file edited by hand.
constexpr sbg_setting kSettings[] = {
    integer("windowWidth", 1280),
    integer("windowHeight", 720),
    number("masterVolume", 1.0f, {0, 1}),
    number("musicVolume", 0.6f, {0, 1}),
    flag("musicEnabled", true),
    // The look this machine's player prefers (#459): what character creation starts from. A player's own is saved by the server.
    text("preferredLook", nullptr, MST_OPTIONAL),

    choice("crosshairStyle", "SIMPLE_CROSS", kCrosshairs),
    number("crosshairSize", 16.0f, {4, 64}),
    number("crosshairThickness", 2.0f, {1, 8}),
    number("crosshairGap", 4.0f, {0, 16}),
    number("crosshairOpacity", 1.0f, {0.1, 1}),
    number("crosshairColorR", 1.0f, {0, 1}),
    number("crosshairColorG", 1.0f, {0, 1}),
    number("crosshairColorB", 1.0f, {0, 1}),
    flag("crosshairOutline", true),

    flag("leafTransparency", true),
    // Once "connectedShapes", which the old default wrote as true for everybody; that name is ignored.
    flag("cosmeticShapes", false),
    flag("waterShaderEnabled", true),
    choice("cloudQuality", "MEDIUM", kCloudQualities, MST_IGNORE_CASE),
    flag("godRaysEnabled", true),
    flag("bloomEnabled", true),
    flag("ambientOcclusionEnabled", false),
    choice("antiAliasing", "off", kAntiAliasing, MST_IGNORE_CASE),
    choice("toneMapping", "aces", kToneCurves, MST_IGNORE_CASE),
    flag("shadowsEnabled", true),

    flag("playerNameTagsEnabled", true),
    flag("pauseSingleplayerWorld", false),
    flag("hideArmWithHud", false),
    flag("particlesEnabled", true),
    number("particleDensity", 1.0f, {0.25, 1}),
    flag("liveMenuBackground", true),

    choice("shadowQuality", "MEDIUM", kShadowQualities),
    integer("shadowDistance", 100, {SBG_MIN_SHADOW_DISTANCE, SBG_MAX_SHADOW_DISTANCE}),
    integer("maxLightSources", SBG_DEFAULT_LIGHT_SOURCES, {SBG_MIN_LIGHT_SOURCES, SBG_MAX_LIGHT_SOURCES}),
    flag("smoothLightingEnabled", true),

    integer("renderDistance", SBG_DEFAULT_RENDER_DISTANCE, {SBG_MIN_RENDER_DISTANCE, SBG_MAX_RENDER_DISTANCE}),
    integer("lodDistance", SBG_DEFAULT_LOD_RANGE, {SBG_MIN_LOD_RANGE, SBG_MAX_LOD_RANGE}),
    integer("verticalRenderDistance", SBG_DEFAULT_VERTICAL_RENDER_DISTANCE,
            {SBG_MIN_VERTICAL_RENDER_DISTANCE, SBG_MAX_VERTICAL_RENDER_DISTANCE, SBG_VERTICAL_RENDER_DISTANCE_STEP}),
    flag("lodEnabled", true),
    choice("lodQuality", "MEDIUM", kLodQualities, MST_IGNORE_CASE),

    flag("vsyncEnabled", true),
    integer("maxFps", 240, {SBG_MIN_MAX_FPS, SBG_MAX_MAX_FPS}),

    integer("multiplayerPort", 25565),
    text("lastJoinHost", "localhost"),
    text("multiplayerUsername", "Player", MST_REQUIRED),

    number("uiScale", 1.0f, {0.5, 2}),
    flag("reducedMotion", false),
    number("uiTextScale", 1.0f, {0.5, 3}),
    // Bindings that are not the usual ones: "ui.submit" -> ["key:257", "pad:0"].
    {"uiBindings", MST_LISTS, MST_OMIT_DEFAULT, -kOpen, kOpen, 0, 0, nullptr, nullptr, 0, 0},

    // The clouds' switch before "cloudQuality": false is read once as its OFF, and never written again.
    {"cloudsEnabled", MST_BOOL, MST_RETIRED, -kOpen, kOpen, 0, 1.0, nullptr, nullptr, 0, 0},
    // From before #459: read once to make the preferred look, and never written again.
    text("selectedHat", nullptr, MST_OPTIONAL | MST_RETIRED),
    text("selectedHair", nullptr, MST_OPTIONAL | MST_RETIRED),
    text("selectedAccessory", nullptr, MST_OPTIONAL | MST_RETIRED),
};

constexpr Size kSizes[] = {{1024, 768}, {1280, 720}, {1366, 768}, {1600, 900}, {1920, 1080}, {2560, 1440}, {3840, 2160}};

struct Scale {
    std::string_view name;
    std::string_view label;
    int32_t metres;  // a block
};
constexpr std::array<Scale, SBG_TERRAIN_SCALES> kScales = {{{"ONE_TO_FOUR", "1:4", 60}, {"ONE_TO_TWO", "1:2", 30}, {"ONE_TO_ONE", "1:1", 15}}};

}  // namespace

std::span<const sbg_setting> settings() { return kSettings; }
std::span<const Size> resolutions() { return kSizes; }

std::string scale_name(int32_t scale, bool described) {
    if (scale < 0 || scale >= SBG_TERRAIN_SCALES) throw Error("no such terrain scale: " + std::to_string(scale));
    const Scale& s = kScales[static_cast<size_t>(scale)];
    std::string out(s.label);
    if (described) out += " (" + std::to_string(s.metres) + " m blocks" + (scale == 2 ? ", experimental" : "") + ")";
    return out;
}

std::optional<int32_t> parse_scale(std::string_view text) {
    const std::string t = java::upper(java::trim(text));
    for (size_t i = 0; !t.empty() && i < kScales.size(); i++) {
        if (t == kScales[i].name || t == kScales[i].label || t == kScales[i].label.substr(2)) return static_cast<int32_t>(i);
    }
    return std::nullopt;
}

// ---- easing --------------------------------------------------------------------------------------------------------------------------

namespace {

float power(float exponent) { return static_cast<float>(std::pow(2.0, static_cast<double>(exponent))); }
float wave(float t) { return static_cast<float>(std::sin(static_cast<double>(t * 5.0f) * std::numbers::pi)); }

float bounce(float t) {
    if (t < 1.0f / 2.75f) return 7.5625f * t * t;
    if (t < 2.0f / 2.75f) {
        const float u = t - 1.5f / 2.75f;
        return 7.5625f * u * u + 0.75f;
    }
    if (t < 2.5f / 2.75f) {
        const float u = t - 2.25f / 2.75f;
        return 7.5625f * u * u + 0.9375f;
    }
    const float u = t - 2.625f / 2.75f;
    return 7.5625f * u * u + 0.984375f;
}

}  // namespace

float ease(int32_t easing, float t) {
    const float u = t - 1.0f;
    // The exponential and elastic ones only come near their ends.
    if (easing >= SBG_EASE_IN_OUT_EXPO && easing <= SBG_EASE_IN_OUT_ELASTIC && (t == 0 || t == 1)) return t;
    switch (easing) {
        case SBG_EASE_LINEAR: return t;
        case SBG_EASE_IN_QUAD: return t * t;
        case SBG_EASE_OUT_QUAD: return t * (2.0f - t);
        case SBG_EASE_IN_OUT_QUAD: return t < 0.5f ? 2.0f * t * t : -1.0f + (4.0f - 2.0f * t) * t;
        case SBG_EASE_IN_CUBIC: return t * t * t;
        case SBG_EASE_OUT_CUBIC: return u * u * u + 1.0f;
        case SBG_EASE_IN_OUT_CUBIC: return t < 0.5f ? 4.0f * t * t * t : u * (2.0f * t - 2.0f) * (2.0f * t - 2.0f) + 1.0f;
        case SBG_EASE_IN_QUART: return t * t * t * t;
        case SBG_EASE_OUT_QUART: return 1.0f - u * u * u * u;
        case SBG_EASE_IN_OUT_QUART: return t < 0.5f ? 8.0f * t * t * t * t : 1.0f - 8.0f * u * u * u * u;
        case SBG_EASE_IN_EXPO: return t == 0 ? 0 : power(10.0f * u);
        case SBG_EASE_OUT_EXPO: return t == 1 ? 1 : 1.0f - power(-10.0f * t);
        case SBG_EASE_IN_OUT_EXPO: return t < 0.5f ? power(20.0f * t - 10.0f) * 0.5f : (2.0f - power(-20.0f * t + 10.0f)) * 0.5f;
        case SBG_EASE_IN_ELASTIC: return -power(10.0f * u) * wave(t - 1.1f);
        case SBG_EASE_OUT_ELASTIC: return power(-10.0f * t) * wave(t - 0.1f) + 1.0f;
        case SBG_EASE_IN_OUT_ELASTIC: {
            const float v = t * 2.0f;
            return v < 1.0f ? -0.5f * power(10.0f * (v - 1.0f)) * wave(v - 1.1f) : power(-10.0f * (v - 1.0f)) * wave(v - 1.1f) * 0.5f + 1.0f;
        }
        case SBG_EASE_IN_BOUNCE: return 1.0f - bounce(1.0f - t);
        case SBG_EASE_OUT_BOUNCE: return bounce(t);
        case SBG_EASE_IN_OUT_BOUNCE: return t < 0.5f ? (1.0f - bounce(1.0f - 2.0f * t)) * 0.5f : (1.0f + bounce(2.0f * t - 1.0f)) * 0.5f;
        default: throw Error("no such easing: " + std::to_string(easing));
    }
}

}  // namespace stonebreak::options
