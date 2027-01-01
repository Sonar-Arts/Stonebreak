#include "game/figures/worn.hpp"

#include "game/error.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>

namespace stonebreak {

namespace {

constexpr const char* kMountPoint = "mount";

template <class T>
const T* data(const std::vector<T>& v) {
    return v.empty() ? nullptr : v.data();
}

template <class T>
auto named(std::vector<T>& all, std::string_view name) {
    return std::find_if(all.begin(), all.end(), [&](const T& t) { return java::equals_ignore_case(t.name, name); });
}

template <class T>
void put(std::vector<T>& all, T one) {
    const auto it = named(all, one.name);
    if (it == all.end()) {
        all.push_back(std::move(one));
    } else {
        *it = std::move(one);
    }
}

void check(int32_t result) {
    if (result < 0) throw Error(std::string("mounts: ") + cr_last_error());
}

std::optional<Numbers16> numbers(const std::optional<Mat4>& m) {
    if (!m) return std::nullopt;
    Numbers16 out;
    std::copy_n(m->m, 16, out.begin());
    return out;
}

}  // namespace

std::optional<Mat4> mount_point(const Model& model) {
    for (int32_t i = 0; i < mml_socket_count(model.native()); i++) {
        mml_socket s{};
        if (mml_socket_get(model.native(), i, &s) < 0 || s.name == nullptr || !java::equals_ignore_case(s.name, kMountPoint)) continue;
        const auto radians = [&](int axis) { return static_cast<float>(java::to_radians(static_cast<double>(s.rot_deg[axis]))); };
        return Mat4().translated(s.pos[0], s.pos[1], s.pos[2]).turned_xyz(radians(0), radians(1), radians(2)).scaled(s.scale[0], s.scale[1], s.scale[2]);
    }
    return std::nullopt;
}

std::optional<std::string> covered_group(std::string_view garment) {
    if (java::blank(garment)) return std::nullopt;
    return "covered_" + java::lower(java::trim(garment));
}

Outfit::Outfit(std::vector<Mount> hung, std::vector<Garment> worn, int32_t version_now, int32_t garments_now)
    : sbg_outfit{}, hung_(std::move(hung)), worn_(std::move(worn)) {
    for (const Mount& m : hung_) {
        std::vector<sbg_mount_point>& points = point_rows_.emplace_back();
        for (const auto& [name, at] : m.points) {
            sbg_mount_point& p = points.emplace_back();
            p.name = name.c_str();
            std::copy(at.begin(), at.end(), p.at);
        }
        sbg_mount& row = mount_rows_.emplace_back();
        row = {m.name.c_str(), m.socket.c_str(), m.look ? m.look->c_str() : nullptr, m.figure.get(), m.offset ? m.offset->data() : nullptr,
               m.attach ? m.attach->data() : nullptr, data(points), m.number, static_cast<int32_t>(points.size()), m.shows, m.item, 0};
    }
    for (const Garment& g : worn_) {
        std::vector<const char*>& hides = hide_rows_.emplace_back();
        for (const std::string& h : g.hides) {
            hides.push_back(h.c_str());
            if (std::none_of(hidden_rows_.begin(), hidden_rows_.end(), [&](const char* k) { return h == k; })) hidden_rows_.push_back(h.c_str());
        }
        garment_rows_.push_back({g.name.c_str(), g.figure.get(), g.look.c_str(), data(hides), g.number, static_cast<int32_t>(hides.size()), 0});
    }
    mounts = data(mount_rows_);
    garments = data(garment_rows_);
    hidden = data(hidden_rows_);
    mount_count = static_cast<int32_t>(mount_rows_.size());
    garment_count = static_cast<int32_t>(garment_rows_.size());
    hidden_count = static_cast<int32_t>(hidden_rows_.size());
    version = version_now;
    garments_version = garments_now;
}

void Outfit::keep() const {
    const std::lock_guard lock(mutex_);
    if (kept_++ == 0) self_ = shared_from_this();
}

void Outfit::drop() const {
    std::shared_ptr<const Outfit> last;  // goes after the lock
    const std::lock_guard lock(mutex_);
    if (kept_ > 0 && --kept_ == 0) last = std::move(self_);
}

Worn::Worn() : now_(std::make_shared<Outfit>(std::vector<Mount>(), std::vector<Garment>(), 0, 0)), mounts_(cr_mounts_create()) {
    if (!mounts_) throw Error(cr_last_error());
}

std::shared_ptr<const Outfit> Worn::now() const {
    const std::lock_guard lock(mutex_);
    return now_;
}

void Worn::set(std::vector<Mount> hung, std::vector<Garment> worn, bool garments) {
    const int32_t next = now_->version + 1;
    now_ = std::make_shared<Outfit>(std::move(hung), std::move(worn), next, garments ? next : now_->garments_version);
    version_.store(next, std::memory_order_release);
}

int64_t Worn::hang(Mount mount) {
    const std::lock_guard lock(mutex_);
    const int64_t number = mount.number = ++numbers_;
    std::vector<Mount> all = now_->hung();
    put(all, std::move(mount));
    set(std::move(all), now_->worn(), false);
    return number;
}

bool Worn::unhang(std::string_view name) {
    const std::lock_guard lock(mutex_);
    std::vector<Mount> all = now_->hung();
    const auto it = named(all, name);
    if (it == all.end()) return false;
    all.erase(it);
    set(std::move(all), now_->worn(), false);
    return true;
}

int64_t Worn::put_on(Garment garment) {
    const std::lock_guard lock(mutex_);
    const int64_t number = garment.number = ++numbers_;
    std::vector<Garment> all = now_->worn();
    put(all, std::move(garment));
    set(now_->hung(), std::move(all), true);
    return number;
}

bool Worn::take_off(std::string_view name) {
    const std::lock_guard lock(mutex_);
    std::vector<Garment> all = now_->worn();
    const auto it = named(all, name);
    if (it == all.end()) return false;
    all.erase(it);
    set(now_->hung(), std::move(all), true);
    return true;
}

bool Worn::clear() {
    const std::lock_guard lock(mutex_);
    if (now_->hung().empty() && now_->worn().empty()) return false;
    set({}, {}, true);
    return true;
}

void Worn::wear(Figures& figures, std::string_view name, const char* socket, const char* path, const char* look) {
    unhang(name);
    if (path == nullptr || socket == nullptr) return;
    try {
        Mount m;
        m.name = name;
        m.socket = socket;
        m.shows = SBG_SHOWS_FIGURE;
        m.figure = figures.at(path);
        m.look = look == nullptr ? std::string(kDefaultLook) : look;
        m.attach = numbers(mount_point(*m.figure->look(*m.look)));
        hang(std::move(m));
    } catch (const std::exception& e) {
        log::error(std::string("Failed to load cosmetic asset ") + path + ": " + e.what());
    }
}

void Worn::dress(Figures& figures, std::string_view name, const char* path, const char* look, std::vector<std::string> hides) {
    take_off(name);
    if (path == nullptr) return;
    try {
        put_on({std::string(name), figures.at(path), look == nullptr ? std::string(kDefaultLook) : look, std::move(hides), 0});
    } catch (const std::exception& e) {
        log::error(std::string("Failed to load garment asset ") + path + ": " + e.what());
    }
}

void Worn::dress(Figures& figures, const sbg_cosmetics_view& cosmetics, const sbg_look_row* rows, int32_t count) {
    for (int32_t s = 0; s < cosmetics.slot_count; s++) {
        const sbg_wear_slot& slot = cosmetics.slots[s];
        const sbg_wear_item* item = nullptr;
        for (int32_t r = 0; r < count; r++) {
            if (rows[r].kind != SBG_LOOK_ITEM || rows[r].item == nullptr || std::string_view(rows[r].slot) != slot.name) continue;
            for (int32_t i = 0; i < cosmetics.item_count; i++) {
                if (java::equals_ignore_case(cosmetics.items[i].id, rows[r].item) && std::string_view(cosmetics.items[i].slot) == slot.name) item = &cosmetics.items[i];
            }
        }
        if (slot.kind == SBG_WORN_AS_GARMENT) {
            std::vector<std::string> hides;
            for (int32_t c = 0; item != nullptr && c < item->cover_count; c++) {
                const auto group = covered_group(item->covers[c]);
                if (group && std::find(hides.begin(), hides.end(), *group) == hides.end()) hides.push_back(*group);
            }
            dress(figures, slot.name, item == nullptr ? nullptr : item->asset, item == nullptr ? nullptr : item->variant, std::move(hides));
        } else {
            const char* socket = item == nullptr ? nullptr : item->socket != nullptr ? item->socket : slot.socket;
            wear(figures, slot.name, socket, item == nullptr ? nullptr : item->asset, item == nullptr ? nullptr : item->variant);
        }
    }
}

void Worn::renew(Figures& figures) {
    bound_ = nullptr;  // other sockets may come where the old ones were
    bound_to_ = nullptr;
    const std::shared_ptr<const Outfit> was = now();
    std::vector<Mount> hung = was->hung();
    std::vector<Garment> worn = was->worn();
    bool mounts = false, garments = false;
    const auto newer = [&](const std::shared_ptr<const Figure>& f) -> std::shared_ptr<const Figure> {
        if (!f || !f->is_asset()) return nullptr;
        auto current = figures.at(f->called());
        return current == f ? nullptr : current;
    };
    for (Mount& m : hung) {
        if (auto f = newer(m.figure)) {
            m.figure = std::move(f);
            m.attach = numbers(mount_point(*m.figure->look(m.look.value_or(""))));
            mounts = true;
        }
    }
    for (Garment& g : worn) {
        if (auto f = newer(g.figure)) {
            g.figure = std::move(f);
            garments = true;
        }
    }
    if (!mounts && !garments) return;
    const std::lock_guard lock(mutex_);
    if (now_ != was) return;  // changed meanwhile, by figures that are current
    for (Mount& m : hung) m.number = ++numbers_;
    for (Garment& g : worn) g.number = ++numbers_;
    set(std::move(hung), std::move(worn), garments);
}

const sbg_hung& Worn::resolve(const std::shared_ptr<const Outfit>& outfit, const cr_sockets* sockets, const float* skin, int32_t joints, const float* pre,
                              const float* root) {
    cr_mounts* const m = mounts_.get();
    if (bound_ != outfit || bound_to_ != sockets) {
        bound_ = nullptr;  // until all of it is there
        check(cr_mounts_clear(m));
        for (const Mount& one : outfit->hung()) {
            const int32_t index = cr_mounts_set(m, one.name.c_str(), cr_sockets_find(sockets, one.socket.c_str()), one.offset ? one.offset->data() : nullptr,
                                                one.attach ? one.attach->data() : nullptr);
            check(index);
            for (const auto& [name, at] : one.points) check(cr_mounts_set_point(m, index, name.c_str(), at.data()));
        }
        const size_t count = outfit->hung().size();
        frames_.assign(count * 16, 0.0f);
        points_.assign(static_cast<size_t>(cr_mounts_total_points(m)) * 16, 0.0f);
        valid_.assign(count, 0);
        first_point_.clear();
        for (size_t i = 0; i < count; i++) first_point_.push_back(cr_mounts_point_base(m, static_cast<int32_t>(i)));
        first_point_.push_back(cr_mounts_total_points(m));
        hung_ = {data(frames_), data(points_), data(valid_), first_point_.data(), static_cast<int32_t>(count), cr_mounts_total_points(m)};
        bound_ = outfit;
        bound_to_ = sockets;
    }
    if (!outfit->hung().empty()) {
        check(cr_mounts_resolve(m, sockets, skin, joints, pre, root, frames_.data(), points_.empty() ? nullptr : points_.data(), valid_.data()));
    }
    return hung_;
}

}  // namespace stonebreak
