#include "game/generation/terrain.hpp"

#include "game/abi.hpp"
#include "game/block_state.hpp"
#include "game/world/looks.hpp"
#include "game/world/states.hpp"

#include <algorithm>
#include <limits>
#include <set>

namespace stonebreak::generation {

// ---- What the generator gets ---------------------------------------------------------------------------------------------------------------------

namespace {

// The generator's blocks and the game's: the same names, but for two that were given others later.
#define ROLES(R)                                                                                                                                   \
    R(AIR, AIR) R(WATER, WATER) R(STONE, STONE) R(BEDROCK, BEDROCK) R(MAGMA, MAGMA) R(DIRT, DIRT) R(GRASS, GRASS) R(SAND, SAND) R(RED_SAND, RED_SAND) \
    R(SANDSTONE, SANDSTONE) R(RED_SANDSTONE, RED_SANDSTONE) R(GRAVEL, GRAVEL) R(CLAY, CLAY) R(SNOWY_DIRT, SNOWY_DIRT) R(SWAMPY_GRASS, SWAMPY_GRASS)   \
    R(ICE, ICE) R(SNOW, SNOW) R(COAL_ORE, COAL_ORE) R(IRON_ORE, IRON_ORE) R(CRYSTAL, CRYSTAL) R(LIMESTONE, LIMESTONE)                                 \
    R(LIMESTONE_STALAGMITE, LIMESTONE_STALAGMITE) R(WOOD, WOOD) R(LEAVES, LEAVES) R(ELM_WOOD_LOG, ELM_WOOD_LOG) R(ELM_LEAVES, ELM_LEAVES)             \
    R(PINE, PINE) R(PINE_LEAVES, PINE_LEAVES) R(CYPRESS_LOG, CYPRESS_LOG) R(CYPRESS_LEAVES, CYPRESS_LEAVES) R(ROSE, ROSE) R(WILDGRASS, WILDGRASS)     \
    R(DANDELION, DANDELION) R(CACTUS, CACTUS) R(RED_SAND_COBBLESTONE, COBBLED_RED_SANDSTONE) R(COBBLESTONE, COBBLESTONE)                              \
    R(SAND_COBBLESTONE, COBBLED_SANDSTONE) R(BLUEBERRY_BUSH, BLUEBERRY_BUSH) R(DRY_GRASS, DRY_GRASS) R(DRY_OAK_LOG, DRY_OAK_LOG)                      \
    R(DRY_OAK_LEAVES, DRY_OAK_LEAVES) R(DEAD_BUSH, DEAD_BUSH) R(SEAWEED, SEAWEED) R(KELP, KELP)

#define R(role, name) +1
static_assert(0 ROLES(R) == SBW_BLOCK_COUNT, "every block of the generator's has one of the game's");
#undef R

int32_t tiles_within(int64_t most, int64_t least, int64_t value) { return static_cast<int32_t>(std::max(least, std::min(most, value))); }

}  // namespace

sbw_gen_config config(const Content& content, const sbg_terrain_desc& world, std::vector<uint16_t>& flags) {
    sbw_gen_config c;
    worldgen().config_defaults(&c);
    c.seed = world.seed;
    c.min_y = SBG_MIN_Y;
    c.max_y = SBG_MAX_Y;
    c.sea_level = SBG_SEA_LEVEL;
    c.flags = SBW_FLAG_PEAK_DAMP | SBW_FLAG_DEEP_LAYERS | SBW_FLAG_FEATURES;
    c.horizontal_m_per_block = scale(world.scale).metres;
    c.cache_columns = 0;

    const BlockNumbers& blocks = content.blocks;
#define R(role, name) c.block_ids[SBW_##role] = static_cast<uint16_t>(blocks.name);
    ROLES(R)
#undef R
    flags = block_flags(content, {.clear_leaves = 1, .count = 0, .cube = nullptr, .relief = nullptr});  // it only reads what stops the sky
    c.block_flags = flags.data();
    c.block_flags_count = static_cast<int32_t>(flags.size());
    c.water_layer = SBG_LAYER_WATER;
    c.state_layer = SBG_LAYER_STATE;
    c.snow_layer = SBG_LAYER_SNOW;
    c.water_source_value = 0;  // so that a cube of sea has nothing in its layer
    for (int32_t eighth = 0; eighth < 8; eighth++) c.water_river_values[eighth] = static_cast<uint16_t>((eighth + 1) << 5);  // sbg_water_stored of a river
    for (uint16_t i = 0; i < 24; i++) c.stalagmite_states[i] = static_cast<uint16_t>(1 + i);  // the first of the fixed states
    c.stalagmite_part_states[0] = 25;
    c.stalagmite_part_states[1] = 26;
    StateNames own(nullptr, nullptr);
    StateNames& states = world.states == nullptr ? own : *world.states;
    for (int32_t stage = 0; stage < 4; stage++) {  // a wild bush is grown: the last four, which get their numbers here
        c.blueberry_states[stage] = static_cast<uint16_t>(states.number(plants::bush_state({.stage = 3 + stage, .ticks_left = 0}, false)));
    }

    const auto wanted = [&](int32_t without) { return (world.without & without) == 0; };
    const auto boulders = [&](int32_t bank) {
        if (!wanted(SBG_WITHOUT_BOULDERS)) return;
        c.flags |= SBW_FLAG_BOULDERS;
        c.rock_bank = static_cast<uint16_t>(bank);
    };
    const Features& has = features(world.features);
    if (has.shade != 0 && wanted(SBG_WITHOUT_SHADE)) c.flags |= SBW_FLAG_SHADE;

    Curve heights = curve(world.scale, OLDEST_CURVE);  // the model's tiles are in blocks already
    if (world.type == SBG_TERRAIN_MODEL) {
        c.kind = SBW_KIND_PROFILE;
        c.flags |= SBW_FLAG_PROFILE_CARVE;
        if (curve(world.scale, world.curve).number != OLDEST_CURVE) c.flags |= SBW_FLAG_SEA_FLOOR;
        if (has.boulders != 0) boulders(has.rock_bank);
        if (has.land_surface != 0 && wanted(SBG_WITHOUT_LAND_SURFACE)) c.flags |= SBW_FLAG_LAND_SURFACE;
        if (has.vegetation != 0 && wanted(SBG_WITHOUT_VEGETATION)) {
            c.flags |= SBW_FLAG_VEGETATION;
            if (has.open_land != 0) c.flags |= SBW_FLAG_VEG_OPEN_LAND;
        }
    } else {
        const Shape& s = shape(world.shape);
        c.kind = SBW_KIND_STANDARD;
        if (s.number > 1) c.standard_shape = static_cast<uint16_t>(s.number);
        if (s.surface != 0) {
            heights = curve(world.scale, s.curve);
            c.flags |= SBW_FLAG_SEA_FLOOR;
            boulders(s.rock_bank);
            if (wanted(SBG_WITHOUT_LAND_SURFACE)) c.flags |= SBW_FLAG_LAND_SURFACE;
            if (wanted(SBG_WITHOUT_VEGETATION)) c.flags |= SBW_FLAG_VEGETATION;
        }
    }
    std::ranges::copy(heights.rates, c.curve_rates);
    std::ranges::copy(heights.knots, c.curve_knots);
    return c;
}

void need_rock_bank(const sbg_host& files, int32_t bank) {
    static std::mutex mutex;
    static std::set<int32_t> known;
    const std::string path = "/worldgen/rocks/rock_bank_v" + std::to_string(bank) + ".sbrb";
    {
        const std::lock_guard lock(mutex);
        if (bank == 0 || known.contains(bank)) return;
    }
    sbg_bytes bytes;
    const int32_t answer = files.read(files.user, path.c_str(), &bytes);
    // A world never goes on with other shapes: its boulders are part of what it is.
    if (answer == 0) throw Error("rock bank resource missing: " + path);
    if (answer < 0) throw Error("rock bank unreadable: " + path + ": " + bytes.bytes);
    // The same one again does nothing.
    if (worldgen().register_rock_bank(static_cast<uint32_t>(bank), reinterpret_cast<const uint8_t*>(bytes.bytes.data()),
                                      static_cast<int64_t>(bytes.bytes.size())) != 0) {
        throw Error("rock bank " + path + " refused: " + worldgen().last_error());
    }
    const std::lock_guard lock(mutex);
    known.insert(bank);
}

int32_t overview_lod(int32_t of_scale) {
    const double metres = scale(of_scale).metres;
    int32_t lod = 4;
    while (lod < 16 && lod * metres < 240.0 - 1e-6) lod *= 2;
    return lod;
}

// ---- Tiles -----------------------------------------------------------------------------------------------------------------------------------------

int32_t square_tiles(int64_t radius, int32_t tile) {
    const int64_t across = (2 * std::max<int64_t>(0, radius) + tile - 1) / tile + 1;
    return static_cast<int32_t>(std::min<int64_t>(std::numeric_limits<int32_t>::max(), across * across));
}

int32_t ring_tiles(int64_t inner, int64_t outer, int32_t tile) {
    const int64_t inside = std::max<int64_t>(0, 2 * std::max<int64_t>(0, inner) / tile - 1);
    return static_cast<int32_t>(std::max<int64_t>(1, square_tiles(outer, tile) - inside * inside));
}

Budget budget(int32_t inner, int32_t outer, int32_t blocks_per_cell, const std::array<int32_t, 2>& lods) {
    const int64_t cells = blocks_per_cell;
    // Exact tiles serve the cubes and all cells under 8 blocks. One more to each side is enough for looking round and for moving.
    const int64_t near = std::max<int64_t>(inner, std::min<int64_t>(outer, 8 * cells));
    Budget b{.near = tiles_within(NEAR_TILES_MAX, NEAR_TILES_MIN, square_tiles(near + TILE, TILE)), .coarse = {}};
    for (size_t i = 0; i < lods.size(); i++) {
        const int32_t tile = TILE * lods[i];
        const int64_t from = (i == 0 ? 8 : 16) * cells;
        const int64_t to = i == 0 ? std::min<int64_t>(outer, 16 * cells) : outer;
        b.coarse[i] = tiles_within(COARSE_TILES_MAX, COARSE_TILES_MIN, to <= from ? COARSE_TILES_MIN : ring_tiles(from - tile, to + tile, tile));
    }
    return b;
}

// ---- A world's land ----------------------------------------------------------------------------------------------------------------------------------

Terrain::Terrain(const sbg_host& files, const Content& content, const sbg_terrain_desc& world)
    : world_(world), config_(config(content, world, block_flags_)), lods_{2, overview_lod(world.scale)} {
    if (config_.rock_bank != 0) need_rock_bank(files, config_.rock_bank);
    if (world.type != SBG_TERRAIN_MODEL) {
        exact_ = GeneratorPtr(new sbg_generator(config_, nullptr));
        return;
    }
    if (world.columns == nullptr) throw Error("a world of the terrain model needs its columns");
    sbg_profiles columns{};
    if (world.columns(world.user, 1, &columns) != 1) throw Error("the terrain model has no columns for this world");
    try {
        exact_ = GeneratorPtr(new sbg_generator(config_, &columns));
    } catch (...) {
        if (columns.close != nullptr) columns.close(columns.user);
        throw;
    }
}

Generator& Terrain::for_steps_of(int32_t blocks) {
    if (world_.type != SBG_TERRAIN_MODEL || (world_.without & SBG_WITHOUT_COARSE) != 0 || blocks < 8) return *exact_;
    return coarse(blocks >= 16 ? 1 : 0);
}

// Made when it is first needed. The exact one stands in for one that cannot be made.
Generator& Terrain::coarse(size_t i) {
    Coarse& c = coarse_[i];
    int32_t tiles = 0;
    {
        std::unique_lock lock(mutex_);
        made_.wait(lock, [&] { return c.state != Coarse::IN_THE_MAKING; });
        if (c.state == Coarse::THERE) return *c.generator;
        if (c.state == Coarse::FAILED || exact_->closing()) return *exact_;  // which says itself that it is closing
        c.state = Coarse::IN_THE_MAKING;
        tiles = c.tiles;
    }
    GeneratorPtr made;
    std::string why = "the terrain model has no such columns";
    sbg_profiles columns{};
    try {
        if (world_.columns(world_.user, lods_[i], &columns) == 1) {
            if (columns.resize != nullptr) columns.resize(columns.user, tiles, COARSE_TILES_MAX);
            sbw_gen_config config = config_;
            config.cache_columns = 2048;  // the far rings are walked nearest first
            made = GeneratorPtr(new sbg_generator(config, &columns));
        }
    } catch (const std::exception& e) {
        why = e.what();
        if (columns.close != nullptr) columns.close(columns.user);
    }
    if (!made) {
        log::warn("coarse LOD generator (lod " + std::to_string(lods_[i]) + ") unavailable, far terrain samples full-detail tiles: " + why);
    }
    const std::lock_guard lock(mutex_);
    c.state = made ? Coarse::THERE : Coarse::FAILED;
    c.generator = std::move(made);
    made_.notify_all();
    return c.generator ? *c.generator : *exact_;
}

void Terrain::sample(int64_t x0, int64_t z0, int32_t count, int32_t stride, bool carved, int32_t* heights, int32_t* water, uint16_t* surface,
                     int32_t* trees) {
    for_steps_of(stride).sample(x0, z0, count, stride, carved, heights, water, surface, trees);
}

void Terrain::relief(int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t* heights) {
    std::vector<int32_t> water(static_cast<size_t>(count) * static_cast<size_t>(count));
    for_steps_of(std::max(16, stride)).sample(x0, z0, count, stride, false, heights, water.data(), nullptr, nullptr);
    for (size_t i = 0; i < water.size(); i++) heights[i] = std::max(heights[i], water[i]);
}

void Terrain::biomes(int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t* out) {
    Generator& from = for_steps_of(std::max(16, stride));
    for (int32_t i = 0; i < count; i++) {
        for (int32_t k = 0; k < count; k++) *out++ = from.biome(x0 + int64_t{i} * stride, z0 + int64_t{k} * stride);
    }
}

void Terrain::ring(int32_t inner, int32_t outer, int32_t blocks_per_cell) {
    if (world_.type != SBG_TERRAIN_MODEL) return;
    const Budget b = budget(inner, outer, blocks_per_cell, lods_);
    if ((world_.without & SBG_WITHOUT_TILE_BUDGET) == 0) exact_->resize_columns(b.near, NEAR_TILES_MAX);
    log::debug("Daedalus tile caches sized to the LOD ring (inner " + std::to_string(inner) + " / outer " + std::to_string(outer) + " blocks, " +
               std::to_string(blocks_per_cell) + " blocks per cell): lod 1 " + std::to_string(b.near) + " tiles, coarse " + std::to_string(b.coarse[0]) +
               " / " + std::to_string(b.coarse[1]));
    std::array<Generator*, 2> there{};
    {
        std::unique_lock lock(mutex_);
        made_.wait(lock, [&] { return std::ranges::none_of(coarse_, [](const Coarse& c) { return c.state == Coarse::IN_THE_MAKING; }); });
        for (size_t i = 0; i < coarse_.size(); i++) {
            coarse_[i].tiles = b.coarse[i];
            there[i] = coarse_[i].generator.get();
        }
    }
    for (size_t i = 0; i < there.size(); i++) {
        if (there[i] != nullptr) there[i]->resize_columns(b.coarse[i], COARSE_TILES_MAX);
    }
}

void Terrain::open_far() {
    for (const int32_t cell : {8, 16}) {
        const Generator& g = for_steps_of(cell);
        if (&g != exact_.get()) exact_->lod_coarse(cell, g);
    }
}

std::string Terrain::tag() const {
    constexpr const char* SCALE_NAMES[SCALES] = {"one_to_four", "one_to_two", "one_to_one"};
    const bool model = world_.type == SBG_TERRAIN_MODEL;
    const size_t s = static_cast<size_t>(world_.scale >= 0 && world_.scale < SCALES ? world_.scale : DEFAULT_SCALE);
    std::string tag = std::string("native-") + (model ? "diffusion" : "standard") + "-" + SCALE_NAMES[s];
    // What is not said is what there was before there was a choice, so that what was kept then still counts.
    if (!model) {
        const int32_t number = shape(world_.shape).number;
        return number == SBG_OLDEST_SHAPE ? tag : tag + "-s" + std::to_string(number);
    }
    const Layout& climate = layout(world_.layout);
    if (climate.value != layout(DEFAULT_LAYOUT).value) tag += "-" + std::string(climate.value);
    const int32_t number = curve(world_.scale, world_.curve).number;
    if (number != OLDEST_CURVE) tag += "-c" + std::to_string(number);
    return tag;
}

sbg_far Terrain::far(int32_t quality, std::string_view tag) const {
    const std::string whole = std::to_string(world_.seed) + "|" + std::string(tag);
    uint64_t version = 0xCBF29CE484222325U;
    for (const char c : whole) version = (version ^ static_cast<unsigned char>(c)) * 0x100000001B3U;
    const sbg_lod_quality& q = lod_quality(quality);
    return {.version = static_cast<int64_t>(version),
            .carve_level = q.carve_level,
            .tree_level = q.tree_level,
            // Standard land is made again faster than it is read; and without the model's service nobody can tell whose tiles they would be.
            .keep = world_.type == SBG_TERRAIN_MODEL && !tag.ends_with(":offline") ? 1 : 0,
            .reserved = 0};
}

// First nobody gets in any more, then whoever waits for a tile is sent home, and then each generator waits for who is still inside.
void Terrain::close() {
    exact_->begin_close();
    std::array<Generator*, 2> there{};
    {
        std::unique_lock lock(mutex_);  // none is begun any more now that the exact one is closing
        made_.wait(lock, [&] { return std::ranges::none_of(coarse_, [](const Coarse& c) { return c.state == Coarse::IN_THE_MAKING; }); });
        for (size_t i = 0; i < coarse_.size(); i++) there[i] = coarse_[i].generator.get();
    }
    for (Generator* g : there) {
        if (g != nullptr) g->begin_close();
    }
    exact_->close_columns();
    for (Generator* g : there) {
        if (g != nullptr) g->close_columns();
    }
    for (Generator* g : there) {
        if (g != nullptr) g->close();
    }
    exact_->close();
}

// ---- The far terrain -----------------------------------------------------------------------------------------------------------------------------------

namespace {
// Caves are nearly all of a sample's cost, so but for the best they end where cells get 8 blocks large.
constexpr sbg_lod_quality QUALITIES[SBG_LOD_QUALITIES] = {
    {"LOW", "Low", 48, 0, 2, 0}, {"MEDIUM", "Medium", 64, 1, 2, 0}, {"HIGH", "High", 96, 2, 2, 0}, {"ULTRA", "Ultra", 128, 3, 4, 0}};
}  // namespace

const sbg_lod_quality& lod_quality(int32_t quality) {
    return QUALITIES[static_cast<size_t>(quality >= 0 && quality < SBG_LOD_QUALITIES ? quality : SBG_DEFAULT_LOD_QUALITY)];
}

sbg_lod_bands lod_bands(int32_t blocks_per_cell, int32_t radius, int32_t near) {
    const int32_t cells = std::max(46, blocks_per_cell);
    int32_t level = 0;
    while (level < SBG_LOD_LEVELS && (int64_t{1} << (level + 1)) * cells <= radius) level++;
    return {.blocks_per_cell = cells, .level = level, .standby = std::max(0, near - 64)};
}

int64_t lod_content_version(const Content& content, bool clear_leaves) {
    constexpr uint64_t RULES = 1;  // one more when what the far terrain makes of blocks changes
    uint64_t h = RULES * 0x9E3779B97F4A7C15U;
    const auto add = [&](int32_t v) { h = h * 31 + static_cast<uint64_t>(static_cast<int64_t>(v)); };
    for (const sbg_block& b : content.block_table().rows) {
        uint32_t name = 0;  // String.hashCode
        for (const char* c = b.name; *c != '\0'; c++) name = name * 31 + static_cast<unsigned char>(*c);
        add(static_cast<int32_t>(name));
        add(b.number);
    }
    const sbg_looks looks{.clear_leaves = clear_leaves ? 1 : 0, .count = 0, .cube = nullptr, .relief = nullptr};
    for (const uint16_t f : block_flags(content, looks)) add(static_cast<int16_t>(f));
    return static_cast<int64_t>(h & 0x7FFFFFFFFFFFFFFFU);
}

}  // namespace stonebreak::generation
