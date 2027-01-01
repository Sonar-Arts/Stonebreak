// Blocks and items of a running game: their files as assets, and the tables made of them.
#pragma once

#include "game/engine.hpp"
#include "game/error.hpp"
#include "game/names.hpp"
#include "game/sbo.hpp"

#include "mason/host/assets.hpp"

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace stonebreak {

// The numbers of the blocks the game names itself.
struct BlockNumbers {
    int32_t AIR = 0;
    int32_t WATER = 8;
#define B(name, object, rules) int32_t name = -1;
    STONEBREAK_BLOCKS(B)
#undef B
};

struct ItemNumbers {
#define I(name, object, number, title, x, y, category, stack) int32_t name = number;
    STONEBREAK_OLD_ITEMS(I)
#undef I
#define I(name, object) int32_t name = -1;
    STONEBREAK_ITEMS(I)
#undef I
};

// The files of one kind as they count at one time. Never changes.
struct FileSet {
    std::vector<std::shared_ptr<const Sbo>> all;
    std::vector<const sbg_sbo*> plain;  // the same, for the C API
    std::unordered_map<std::string_view, const Sbo*> by_id;
    std::unordered_map<int32_t, const Sbo*> by_number;

    const Sbo* find(std::string_view id) const;
    const Sbo* find(int32_t number) const;
};

// A table as it is at one time. Its texts belong to the content.
template <class Row>
struct Table {
    std::vector<Row> rows;
    std::unordered_map<int32_t, size_t> by_number;
    std::unordered_map<std::string_view, size_t> by_name;
    std::unordered_map<std::string_view, size_t> by_object;

    const Row* numbered(int32_t number) const { return at(by_number, number); }
    const Row* named(std::string_view name) const { return at(by_name, name); }
    const Row* object(std::string_view id) const { return at(by_object, id); }

private:
    template <class Map, class Key>
    const Row* at(const Map& map, const Key& key) const {
        const auto it = map.find(key);
        return it == map.end() ? nullptr : &rows[it->second];
    }
};

class Content {
public:
    // The registry's assets live in `assets`, which goes after this.
    explicit Content(mason::host::Assets& assets);
    Content(const Content&) = delete;
    Content& operator=(const Content&) = delete;

    const mason::host::AssetType<std::shared_ptr<const Sbo>>& sbo_type() const { return sbos_; }

    // Begins to load the files in the background: when whoever runs the registry's loop knows whom to pass their jobs to.
    void start();
    // Waits for them and makes the tables; again: nothing. Throws Error when a block or an item of names.hpp has no file.
    void load();
    bool changed() const { return changed_; }
    void take();  // what was reloaded, as far as a running game can take it

    // After load. What they point to stays as long as the content.
    const FileSet& files(int32_t kind) const;
    const Table<sbg_block>& block_table() const { return *current(block_table_); }
    const Table<sbg_item>& item_table() const { return *current(item_table_); }

    const sbg_block* block(int32_t number) const { return block_table().numbered(number); }
    const sbg_item* item(int32_t number) const { return item_table().numbered(number); }
    const Sbo* block_file(int32_t number) const { return files(SBG_BLOCKS).find(number); }
    // An item's by its object id: the number in its file may be another one.
    const Sbo* item_file(int32_t number) const;
    uint32_t rules(int32_t block) const {
        const sbg_block* b = this->block(block);
        return b == nullptr ? 0 : b->rules;
    }
    const char* default_state(int32_t item) const;

    // How often files were taken: whoever keeps something made of them compares it.
    int32_t generation() const { return generation_; }

    BlockNumbers blocks;
    ItemNumbers items;

private:
    using Catalog = std::vector<std::shared_ptr<const Sbo>>;

    template <class T>
    const T* current(const std::atomic<const T*>& at) const {
        const T* now = at.load(std::memory_order_acquire);
        if (now == nullptr) throw Error("the blocks and items are not loaded");
        return now;
    }

    void start_locked();
    std::shared_ptr<const Catalog> catalog(int32_t kind);
    void set_files(int32_t kind, const Catalog& all);
    void make_blocks();
    void make_items();
    uint32_t rules_of(const sbg_block& block) const;
    sbg_block block_of(std::string_view name, const Sbo& file, uint32_t rules);

    mason::host::Assets& assets_;
    mason::host::AssetType<std::shared_ptr<const Sbo>> sbos_;
    mason::host::AssetType<Catalog> catalogs_;
    std::mutex mutex_;  // for loading and taking
    mason::host::Asset<Catalog> held_[2];
    std::atomic<bool> changed_{false};
    std::atomic<int32_t> generation_{0};

    Arena texts_;
    std::atomic<const FileSet*> files_[2] = {nullptr, nullptr};
    std::atomic<const Table<sbg_block>*> block_table_{nullptr};
    std::atomic<const Table<sbg_item>*> item_table_{nullptr};
    // Every one there has been: others may still read an old one.
    std::vector<std::unique_ptr<const FileSet>> all_files_;
    std::vector<std::unique_ptr<const Table<sbg_block>>> all_blocks_;
    std::unique_ptr<const Table<sbg_item>> all_items_;
};

}  // namespace stonebreak
