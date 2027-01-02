#include "game/client/land.hpp"

#include "game/error.hpp"
#include "game/java_math.hpp"
#include "game/world/cube_records.hpp"
#include "stonebreak/generation.h"

#include "mason/host/utf8.hpp"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <unordered_set>
#include <utility>

namespace stonebreak::client {

namespace {

constexpr int64_t kTopCube = (SBG_MAX_Y >> 5) - 1;
constexpr double kHalfCubeDiagonal = 27.712812921102035;  // the stream's disc reaches so much further than its radius

std::string name_of(const CubePos& c) { return "Cube (" + std::to_string(c.x) + ", " + std::to_string(c.y) + ", " + std::to_string(c.z) + ")"; }

}  // namespace

int64_t Land::nanos() const {
    if (host_.nanos != nullptr) return host_.nanos(host_.user);
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

void Land::bind(World* world) {
    world_ = world;
    {
        const std::lock_guard lock(predicted_mutex_);
        predicted_.clear();
    }
    names_changed_ = true;  // a new world has only the names that all have
    awaiting_.clear();
    requested_.clear();
    records_wanted_.clear();
    unloaded_.clear();
}

void Land::reset() {
    bind(nullptr);
    queue_.clear();
    queued_.clear();
    waiting_.clear();
    records_recovered_ = 0;
    names_.clear();
    names_changed_ = false;
    processed_ = 0;
    processed_bytes_ = 0;
    told_rate_ = std::numeric_limits<float>::quiet_NaN();
    installed_ = 0;
}

// ---- From the server --------------------------------------------------------------------------------------------------------------------------------

void Land::accept_column(int64_t cx, int64_t cz, std::vector<uint8_t> bytes) { queue_.push_back({true, {cx, 0, cz}, std::move(bytes), {}}); }

void Land::accept_cube(const CubePos& c, std::vector<uint8_t> bytes, std::vector<State> states) {
    queue_.push_back({false, c, std::move(bytes), std::move(states)});
    queued_[c]++;
}

void Land::accept_names(int32_t first, const std::vector<std::string_view>& names) {
    const int64_t from = int64_t{first} - 1;
    if (from < 0 || from > static_cast<int64_t>(names_.size())) {
        log::warn("Block-state names from id " + std::to_string(first) + " skip ids " + std::to_string(names_.size() + 1) + ".." + std::to_string(from) + "; ignoring");
        return;
    }
    auto at = static_cast<size_t>(from);
    for (const std::string_view name : names) {
        if (at == names_.size()) names_.emplace_back();
        names_[at++] = name;
    }
    names_changed_ = true;
}

void Land::change(World* world, Change change) {
    const CubePos c = change.at.cube();
    if (pending(c)) {
        waiting_[c].push_back(std::move(change));
    } else if (world != nullptr) {
        apply(*world, change);
    }
}

// Cubes the client does not have are left alone: it asks for them when it wants them, and gets them as they are then.
void Land::apply(World& world, const Change& change) const {
    const Pos& at = change.at;
    switch (change.kind) {
        case Change::block:
            if (world.inside(at.y)) world.set(at, world.content().block(change.number) == nullptr ? world.blocks().AIR : change.number);
            return;
        case Change::state:
            if (!world.loaded(at)) return;
            world.set_state(at, change.text ? TextView(*change.text) : TextView());
            if (host_.state != nullptr && host_.state(host_.user, at.x, at.y, at.z, change.text ? change.text->c_str() : nullptr, change.number) == SBG_ERROR) {
                throw Error("what a block holds could not be shown");
            }
            return;
        case Change::blocks:
        case Change::snow:
        case Change::water: break;
    }
    for (const int32_t packed : change.packed) {
        const uint32_t place = static_cast<uint32_t>(packed) >> 16;
        const int32_t number = packed & 0xFFFF;
        const Pos p = at.moved(place >> 8 & 15, place >> 4 & 15, place & 15);
        if (!world.inside(p.y)) continue;
        if (change.kind == Change::blocks) {
            world.set(p, world.content().block(number) == nullptr ? world.blocks().AIR : number);
        } else if (change.kind == Change::water) {
            if (number < SBG_WATER_RIVER + 8) world.set_water(p, number);
        } else if (number == 0) {
            world.set_snow(p, 0);
        } else if (!world.closed()) {
            // As it was sent; nobody else has to hear of it.
            const int32_t before = cv_layer_set(world.voxels(), SBG_LAYER_SNOW, p.x, p.y, p.z, static_cast<uint16_t>(std::min(number, 8)));
            if (before < 0 && before != CV_ERR_MISSING) throw Error("cv_layer_set: " + std::to_string(before));
        }
    }
}

// ---- Every frame ------------------------------------------------------------------------------------------------------------------------------------

void Land::pump(int64_t budget) {
    if (world_ == nullptr || world_->closed()) return;
    mirror_names();
    const int64_t start = nanos();
    while (nanos() - start < budget && !queue_.empty()) {
        const Work w = std::move(queue_.front());
        queue_.pop_front();
        if (w.column) {
            install_column(w);
        } else {
            install_cube(w);
        }
    }
    run_overdue();
}

// Adds the server's names to the world's. Names that only this client has, for what a player built and the server has not seen, come last then; such
// cells may look wrong until their cube comes again.
void Land::mirror_names() {
    if (!names_changed_ || names_.empty()) return;
    names_changed_ = false;
    StateNames& states = world_->states();
    const auto known = static_cast<size_t>(states.count());
    bool begins = known <= names_.size();
    for (size_t i = 0; begins && i < known; i++) begins = names_[i] == states.name(static_cast<int32_t>(i) + 1);
    if (begins) {
        for (size_t i = known; i < names_.size(); i++) states.number(names_[i]);
        return;
    }
    std::vector<std::string_view> all(names_.begin(), names_.end());
    std::unordered_set<std::string_view> seen(all.begin(), all.end());
    for (size_t i = 1; i <= known; i++) {
        const std::string_view name = states.name(static_cast<int32_t>(i));
        if (seen.insert(name).second) all.push_back(name);
    }
    try {
        states.replace(all);
    } catch (const Error& e) {
        log::error(std::string("Server block-state table rejected: ") + e.what());
    }
}

void Land::install_column(const Work& w) {
    if (cv_column_decode(world_->voxels(), w.at.x, w.at.z, w.bytes.data(), static_cast<int64_t>(w.bytes.size())) < 0) {
        log::error("Column record (" + std::to_string(w.at.x) + ", " + std::to_string(w.at.z) + ") did not decode: " + cv_last_error());
    } else if (records_wanted_.erase(w.at)) {
        records_recovered_++;
    }
}

void Land::install_cube(const Work& w) {
    const CubePos& c = w.at;
    if (const auto n = queued_.find(c); --n->second == 0) queued_.erase(n);
    processed_++;
    processed_bytes_ += static_cast<int64_t>(w.bytes.size()) + 32;
    for (const State& s : w.states) processed_bytes_ += mason::host::utf16_units(s.text) + 4;
    requested_.erase(c);
    if (queued_.contains(c)) return;  // a newer one is behind it

    const int64_t start = nanos();
    cv_world* voxels = world_->voxels();
    const bool existed = world_->has_cube(c);
    // Records come ahead of their cubes: a column that is not known has none on its way.
    const bool column_known = existed || top_range(voxels, c.x, c.z);
    if (cv_cube_decode(voxels, c.x, c.y, c.z, w.bytes.data(), static_cast<int64_t>(w.bytes.size())) < 0) {
        log::error(name_of(c) + " did not decode: " + cv_last_error());  // it is still missing, so it is asked for again
        run_waiting(c);
        return;
    }
    if (!column_known && !records_wanted_.has(column_of(c))) records_wanted_.put(column_of(c), 0);

    // The states go with the cube before the world hears of it: whoever looks at its blocks then finds what they hold.
    std::string blob;
    if (!w.states.empty()) {
        Cube sent(c);
        for (const State& s : w.states) sent.set_text(s.cell, &s.text);
        blob = sent.bytes(std::numeric_limits<size_t>::max());
    }
    if (!blob.empty()) {
        const int32_t set = cv_cube_set_blob(voxels, c.x, c.y, c.z, reinterpret_cast<const uint8_t*>(blob.data()), static_cast<int64_t>(blob.size()));
        if (set < 0 && set != CV_ERR_MISSING) throw Error("cv_cube_set_blob: " + std::to_string(set));
    }
    installed_++;
    const World::CubeRef cube = world_->cube(c);
    if (existed && cube != nullptr) {  // the world has it already and will say nothing
        cube->read(blob);
        run_waiting(c);
    } else {
        awaiting_.put(c, nanos());
    }
    install_nanos_ += 0.05 * (static_cast<double>(nanos() - start) - install_nanos_);
}

void Land::run_waiting(const CubePos& c) {
    const auto it = waiting_.find(c);
    if (it == waiting_.end()) return;
    std::vector<Change> changes = std::move(it->second);
    waiting_.erase(it);
    for (Change& w : changes) change(world_, std::move(w));
}

void Land::run_overdue() {
    if (awaiting_.empty()) return;
    const int64_t now = nanos();
    std::vector<CubePos> overdue;
    for (const auto& [c, since] : awaiting_) {
        if (now - since > INSTALL_WAIT_NANOS) overdue.push_back(c);
    }
    for (const CubePos& c : overdue) {
        awaiting_.erase(c);
        run_waiting(c);
    }
}

void Land::heard(int32_t what, const CubePos& c) {
    switch (what) {
        case SBG_CUBE_INSTALLED:
            if (awaiting_.erase(c)) run_waiting(c);
            break;
        case SBG_CUBE_GONE:
            unloaded_.push_back(c);
            requested_.erase(c);
            awaiting_.erase(c);
            break;
        case SBG_CUBE_PREDICTED: {
            const std::lock_guard lock(predicted_mutex_);
            predicted_.push_back(c);
            break;
        }
        default: break;
    }
}

// ---- 20 times a second ------------------------------------------------------------------------------------------------------------------------------

void Land::tick(cv_stream* stream, std::span<const sbg_viewer> viewers) {
    if (world_ == nullptr || world_->closed()) return;
    send(SBG_CLIENT_LAND_UNLOADED, std::exchange(unloaded_, {}));
    request_predicted();
    request_records();
    if (stream != nullptr) request_missing(stream, viewers);
    acknowledge();
    if (++audit_ticks_ >= AUDIT_PERIOD_TICKS) {
        audit_ticks_ = 0;
        audit(*world_, AUDIT_CUBES);
    }
}

bool Land::send(const sbg_client_land_packet& packet) const {
    const int32_t sent = host_.send == nullptr ? 0 : host_.send(host_.user, &packet);
    if (sent == SBG_ERROR) throw Error("a packet about the land could not be sent");
    return sent != 0;
}

void Land::send(int32_t kind, std::span<const CubePos> cubes, std::span<const int32_t> hashes) const {
    std::vector<int64_t> numbers;
    for (size_t from = 0; from < cubes.size(); from += SBG_CLIENT_LAND_MOST) {
        const size_t n = std::min<size_t>(SBG_CLIENT_LAND_MOST, cubes.size() - from);
        numbers.clear();
        for (const CubePos& c : cubes.subspan(from, n)) numbers.insert(numbers.end(), {c.x, c.y, c.z});
        sbg_client_land_packet p{};
        p.kind = kind;
        p.count = static_cast<int32_t>(n);
        p.cubes = numbers.data();
        p.hashes = hashes.empty() ? nullptr : hashes.data() + from;
        send(p);
    }
}

// The stream never misses a cube that the world made by itself, so these are asked for on their own. The server has made the same one for the same
// block; if it refused that, it says so.
void Land::request_predicted() {
    std::vector<CubePos> made;
    {
        const std::lock_guard lock(predicted_mutex_);
        made.swap(predicted_);
    }
    if (made.empty()) return;
    const int64_t now = nanos();
    std::erase_if(made, [&](const CubePos& c) { return pending(c); });
    for (const CubePos& c : made) requested_[c] = now;
    send(SBG_CLIENT_LAND_REQUEST, made);
}

// A cube without its column's record makes the world take all above it for air: never asked for, not seen, walked through. The server answers a
// request for the topmost cube with the record.
void Land::request_records() {
    if (records_wanted_.empty()) return;
    const int64_t now = nanos();
    std::vector<CubePos> tops;
    for (auto it = records_wanted_.begin(); it != records_wanted_.end();) {
        auto& [column, asked] = *it++;
        if (!top_range(world_->voxels(), column.x, column.z)) {
            records_wanted_.erase(column);  // the column went; the next cube in it begins anew
        } else if (asked == 0 || now - asked >= REQUEST_RETRY_NANOS) {
            asked = now;
            tops.push_back({column.x, kTopCube, column.z});
        }
    }
    send(SBG_CLIENT_LAND_REQUEST, tops);
}

void Land::request_missing(cv_stream* stream, std::span<const sbg_viewer> viewers) {
    std::vector<int64_t> missing(size_t{3} * 1024);
    int64_t count = 0;
    while (CV_IS_NEED(count = cv_stream_missing(stream, missing.data(), static_cast<int64_t>(missing.size() / 3)))) {
        missing.resize(static_cast<size_t>(3 * (CV_NEEDED(count) + 64)));
    }
    if (count < 0) throw Error("cv_stream_missing: " + std::to_string(count));
    const std::vector<CubePos> columns = ++scan_ticks_ % RECORD_SCAN_PERIOD_TICKS == 0 ? unknown_columns(viewers) : std::vector<CubePos>();
    if (count == 0 && columns.empty()) return;

    const int64_t now = nanos();
    std::erase_if(requested_, [&](const auto& e) { return now - e.second >= REQUEST_RETRY_NANOS; });
    auto outstanding = static_cast<int64_t>(requested_.size());
    std::vector<CubePos> wanted;
    const auto want = [&](const CubePos& c) {
        if (requested_.contains(c) || pending(c)) return;
        requested_.emplace(c, now);
        wanted.push_back(c);
        outstanding++;
    };
    for (size_t i = 0; i < static_cast<size_t>(count) && outstanding < MAX_OUTSTANDING; i++) {
        const CubePos c{missing[i * 3], missing[i * 3 + 1], missing[i * 3 + 2]};
        if (!world_->has_cube(c)) want(c);
    }
    for (size_t i = 0; i < columns.size() && outstanding < MAX_OUTSTANDING; i++) want(columns[i]);
    send(SBG_CLIENT_LAND_REQUEST, wanted);
}

// The topmost cube of every column in view whose record is not here, the nearest first. Only a record tells how high the land of a column is, and
// records come with cubes: who flies far above the land would never ask for any.
std::vector<CubePos> Land::unknown_columns(std::span<const sbg_viewer> viewers) const {
    struct Found {
        int64_t distance;
        CubePos top;
    };
    std::vector<Found> found;
    std::unordered_set<CubePos, PositionHash> seen;
    for (const sbg_viewer& v : viewers) {
        const double reach = std::max(0, v.radius) + kHalfCubeDiagonal;
        const int64_t r = static_cast<int64_t>(std::ceil(reach / 32.0)) + 1;
        const int64_t cx = v.x >> 5, cz = v.z >> 5;
        const auto in_x = static_cast<double>(v.x & 31), in_z = static_cast<double>(v.z & 31);
        for (int64_t dz = -r; dz <= r; dz++) {
            for (int64_t dx = -r; dx <= r; dx++) {
                const double x = static_cast<double>(dx) * 32.0 + 16.0 - in_x, z = static_cast<double>(dz) * 32.0 + 16.0 - in_z;
                const double d = x * x + z * z;
                if (d > reach * reach) continue;
                const CubePos top{cx + dx, kTopCube, cz + dz};
                if (!seen.insert(top).second || top_range(world_->voxels(), top.x, top.z)) continue;
                found.push_back({static_cast<int64_t>(d), top});
            }
        }
    }
    std::ranges::stable_sort(found, {}, &Found::distance);
    std::vector<CubePos> out;
    for (const Found& f : found) out.push_back(f.top);
    return out;
}

float Land::per_tick() const {
    return static_cast<float>(std::max<double>(LEAST_PER_TICK, std::min<double>(MOST_PER_TICK, INSTALL_NANOS_PER_TICK / std::max(1.0, install_nanos_))));
}

void Land::acknowledge() {
    const float rate = per_tick();
    if (processed_ == 0 && std::fabs(rate - told_rate_) < java::max(1.0f, told_rate_ * 0.1f)) return;
    sbg_client_land_packet p{};
    p.kind = SBG_CLIENT_LAND_ACK;
    p.processed = std::min(processed_, MAX_PROCESSED);
    p.processed_kib = static_cast<int32_t>(std::min<int64_t>(MAX_PROCESSED, (processed_bytes_ + 1023) / 1024));
    p.per_tick = rate;
    if (!send(p)) return;
    told_rate_ = rate;
    processed_ = 0;
    processed_bytes_ = 0;
}

int32_t Land::audit(const World& world, int32_t most) {
    const std::vector<World::CubeRef> cubes = world.cubes();
    if (cubes.empty() || world.closed()) return 0;
    const size_t n = most < 0 ? cubes.size() : std::min(static_cast<size_t>(most), cubes.size());
    std::vector<CubePos> at;
    std::vector<int32_t> hashes;
    for (size_t k = 0; k < n; k++) {
        const CubePos& c = cubes[(audit_next_ + k) % cubes.size()]->pos;
        if (pending(c)) continue;
        const auto bytes = encode_cube(world.voxels(), c);
        if (!bytes) continue;
        at.push_back(c);
        hashes.push_back(static_cast<int32_t>(crc32c(*bytes)));
    }
    audit_next_ = (audit_next_ + n) % cubes.size();
    send(SBG_CLIENT_LAND_HASHES, at, hashes);
    return static_cast<int32_t>(at.size());
}

sbg_client_land_values Land::values() const {
    sbg_client_land_values v{};
    v.installed = installed_;
    v.records_recovered = records_recovered_;
    v.queued = static_cast<int32_t>(queue_.size());
    v.records_wanted = static_cast<int32_t>(records_wanted_.size());
    v.per_tick = per_tick();
    return v;
}

}  // namespace stonebreak::client
