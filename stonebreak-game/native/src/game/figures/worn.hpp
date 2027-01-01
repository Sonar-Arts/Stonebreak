// What hangs on a body's sockets and what it wears.
#pragma once

#include "game/figures/figures.hpp"
#include "game/mat4.hpp"

#include <array>
#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

// Where a model wants to be worn: its own point "mount", in its space; nothing when it has none, which is its origin.
std::optional<Mat4> mount_point(const Model& model);
// The vertex group of the skin a garment covers; nothing for no name.
std::optional<std::string> covered_group(std::string_view garment);

using Numbers16 = std::array<float, 16>;

struct Mount {
    std::string name, socket;
    int32_t shows = SBG_SHOWS_NOTHING;
    std::shared_ptr<const Figure> figure;
    int32_t item = 0;
    std::optional<std::string> look;  // of the figure, or the state of the item
    std::optional<Numbers16> offset, attach;
    std::vector<std::pair<std::string, Numbers16>> points;
    int64_t number = 0;
};

struct Garment {
    std::string name;
    std::shared_ptr<const Figure> figure;
    std::string look;
    std::vector<std::string> hides;
    int64_t number = 0;
};

// All of it at one time; never changes. The plain struct of the header is over it.
class Outfit : public sbg_outfit, public std::enable_shared_from_this<Outfit> {
public:
    Outfit(std::vector<Mount> hung, std::vector<Garment> worn, int32_t version, int32_t garments_version);
    Outfit(const Outfit&) = delete;
    Outfit& operator=(const Outfit&) = delete;

    const std::vector<Mount>& hung() const { return hung_; }
    const std::vector<Garment>& worn() const { return worn_; }

    void keep() const;
    void drop() const;

private:
    std::vector<Mount> hung_;
    std::vector<Garment> worn_;
    std::vector<sbg_mount> mount_rows_;
    std::vector<std::vector<sbg_mount_point>> point_rows_;
    std::vector<sbg_garment> garment_rows_;
    std::vector<std::vector<const char*>> hide_rows_;
    std::vector<const char*> hidden_rows_;

    mutable std::mutex mutex_;
    mutable int kept_ = 0;
    mutable std::shared_ptr<const Outfit> self_;
};

// One body's. Any thread may change it; the one that draws resolves it.
class Worn {
public:
    Worn();

    std::shared_ptr<const Outfit> now() const;
    int32_t version() const { return version_.load(std::memory_order_acquire); }

    // One of each name, whatever its case; a new one takes the place of the old one.
    int64_t hang(Mount mount);
    bool unhang(std::string_view name);
    int64_t put_on(Garment garment);
    bool take_off(std::string_view name);
    bool clear();

    // A figure by its path, worn by its own point. None, or one that does not load, leaves nothing there: never what was there before.
    void wear(Figures& figures, std::string_view name, const char* socket, const char* path, const char* look);
    void dress(Figures& figures, std::string_view name, const char* path, const char* look, std::vector<std::string> hides);
    // Everything the catalogue has a slot for, as a look has it that misses nothing; what else hangs there stays.
    void dress(Figures& figures, const sbg_cosmetics_view& cosmetics, const sbg_look_row* rows, int32_t count);
    // After a reload: figures whose file has changed are the new ones from now on.
    void renew(Figures& figures);

    // Where everything of `outfit` is on a body posed into `skin`. What the answer points to stays until the next call.
    const sbg_hung& resolve(const std::shared_ptr<const Outfit>& outfit, const cr_sockets* sockets, const float* skin, int32_t joints, const float* pre,
                            const float* root);

private:
    void set(std::vector<Mount> hung, std::vector<Garment> worn, bool garments);

    mutable std::mutex mutex_;  // for now_ and numbers_
    std::shared_ptr<const Outfit> now_;
    int64_t numbers_ = 0;
    std::atomic<int32_t> version_{0};

    // Of who resolves.
    Owned<cr_mounts, cr_mounts_destroy> mounts_;
    std::shared_ptr<const Outfit> bound_;
    const cr_sockets* bound_to_ = nullptr;
    std::vector<float> frames_, points_;
    std::vector<uint8_t> valid_;
    std::vector<int32_t> first_point_;
    sbg_hung hung_{};
};

}  // namespace stonebreak
