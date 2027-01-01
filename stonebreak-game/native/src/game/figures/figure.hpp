// A file with a model as the game has it loaded (sbg_figure): its models by look, its clips by state, its character.
#pragma once

#include "game/figures/model.hpp"
#include "stonebreak/figures.h"

#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace stonebreak {

class Sbo;

inline constexpr std::string_view kDefaultLook = "Default";

// Who the model is: roles, sockets, measures, the graph that moves it. Read, never changed.
class Character {
public:
    // Throws Error when it cannot be read.
    Character(const uint8_t* omchar, int64_t size);

    const cc_char* native() const { return char_.get(); }
    std::string graph() const;  // the path it names, "" for none
    sbg_measures measures() const;
    // What keeps it from fitting a skeleton, "" for nothing.
    std::string misfits(const cr_rig* rig) const;
    int32_t joint_of(const cr_rig* rig, const char* role) const;  // -1 when it has none

private:
    Owned<cc_char, cc_char_destroy> char_;
};

// The plain struct of the header, with what is behind it. Never changes.
class Figure : public sbg_figure, public std::enable_shared_from_this<Figure> {
public:
    // By the extension of `called`: an .sbe, an .sbo or a bare .omo. Throws Error with what is wrong.
    static std::shared_ptr<const Figure> read(std::string_view bytes, const std::string& called, const ModelReader& models = read_model, bool asset = false);
    // The model of a block or an item alone, to wear or to hold; a sprite item's is the one made of its picture.
    static std::shared_ptr<const Figure> of(std::shared_ptr<const Sbo> sbo, const std::string& called, const ModelReader& models = read_model, bool asset = false);

    ~Figure();
    Figure(const Figure&) = delete;
    Figure& operator=(const Figure&) = delete;

    const std::string& called() const { return called_; }
    bool is_asset() const { return asset_; }  // then `called` is its path, which may have another one by now

    // The model of a look, whatever the case of its name; the default one's when there is no such look.
    const std::shared_ptr<const Model>& look(std::string_view name) const;
    const std::shared_ptr<const Model>& look() const { return looks_.front().second; }
    std::shared_ptr<const Clip> clip(std::string_view state) const;  // null: it has none

    // Throws Error when it has none that can be read.
    const Character& character() const;
    // The same, if it fits the default look's skeleton.
    const Character& fitting_character() const;

    // The model's own sockets and the character's, which win over the model's of the same name. Made once for each look.
    const cr_sockets* sockets(std::string_view look) const;
    // A new set of them, the caller's; the figure has to outlive it.
    cr_sockets* new_sockets(std::string_view look) const;

    // For holders on the other side of the C API.
    void keep() const;
    void drop() const;

private:
    Figure() = default;
    void take_model(const uint8_t* omo, int64_t size, const ModelReader& models);

    std::string called_;
    bool asset_ = false;
    mct_file* file_ = nullptr;
    std::shared_ptr<const Sbo> sbo_;  // whose bytes `model` points to
    std::string omo_;                 // or its own, of a bare one
    std::vector<std::pair<std::string, std::shared_ptr<const Model>>> looks_;  // the default one first
    std::unordered_map<std::string, std::shared_ptr<const Clip>> clips_;
    std::unique_ptr<const Character> character_;
    std::string unreadable_;  // why there is no character_ although the file has one

    mutable std::mutex mutex_;  // for the rest
    mutable std::unordered_map<const Model*, Owned<cr_sockets, cr_sockets_destroy>> sockets_;
    mutable int kept_ = 0;
    mutable std::shared_ptr<const Figure> self_;
};

}  // namespace stonebreak
