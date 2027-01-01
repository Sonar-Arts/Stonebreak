// Cells and cubes by their positions, and maps that keep the order things were put in.
#pragma once

#include <compare>
#include <cstdint>
#include <iterator>
#include <list>
#include <unordered_map>
#include <utility>

namespace stonebreak {

// The engine's hash of a position (int3_key.hpp, CubePos.hash). Leaves take their chance from it, so it may not change.
constexpr uint64_t position_hash(int64_t x, int64_t y, int64_t z) {
    uint64_t h = static_cast<uint64_t>(x) * 0x9e3779b97f4a7c15U + static_cast<uint64_t>(y);
    h = h * 0xc2b2ae3d27d4eb4fU + static_cast<uint64_t>(z);
    h ^= h >> 30;
    h *= 0xbf58476d1ce4e5b9U;
    h ^= h >> 27;
    h *= 0x94d049bb133111ebU;
    h ^= h >> 31;
    return h;
}

// A cube, by the numbers of its blocks divided by 32. Cubes are walked bottom up, then along z, then along x.
struct CubePos {
    int64_t x = 0, y = 0, z = 0;
    bool operator==(const CubePos&) const = default;
    std::strong_ordering operator<=>(const CubePos& o) const {
        if (y != o.y) return y <=> o.y;
        if (z != o.z) return z <=> o.z;
        return x <=> o.x;
    }
};

// A block's place. In the same order as cubes.
struct Pos {
    int64_t x = 0, y = 0, z = 0;
    bool operator==(const Pos&) const = default;
    std::strong_ordering operator<=>(const Pos& o) const {
        if (y != o.y) return y <=> o.y;
        if (z != o.z) return z <=> o.z;
        return x <=> o.x;
    }
    Pos moved(int64_t dx, int64_t dy, int64_t dz) const { return {x + dx, y + dy, z + dz}; }
    CubePos cube() const { return {x >> 5, y >> 5, z >> 5}; }
    // Its number in its cube (cv_*, CV_CELL_INDEX).
    uint16_t cell() const { return static_cast<uint16_t>(((y & 31) << 10) | ((z & 31) << 5) | (x & 31)); }
    static Pos in(const CubePos& c, uint32_t cell) { return {(c.x << 5) + (cell & 31), (c.y << 5) + ((cell >> 10) & 31), (c.z << 5) + ((cell >> 5) & 31)}; }
};

struct PositionHash {
    size_t operator()(const Pos& p) const { return position_hash(p.x, p.y, p.z); }
    size_t operator()(const CubePos& p) const { return position_hash(p.x, p.y, p.z); }
};

// Walked in the order keys were first put in; putting a key again keeps its place (java.util.LinkedHashMap).
template <class Key, class Value>
class LinkedMap {
public:
    using List = std::list<std::pair<const Key, Value>>;

    bool empty() const { return order_.empty(); }
    size_t size() const { return order_.size(); }
    auto begin() { return order_.begin(); }
    auto end() { return order_.end(); }
    auto begin() const { return order_.begin(); }
    auto end() const { return order_.end(); }

    bool has(const Key& key) const { return at_.contains(key); }
    Value* find(const Key& key) {
        const auto it = at_.find(key);
        return it == at_.end() ? nullptr : &it->second->second;
    }
    const Value* find(const Key& key) const {
        const auto it = at_.find(key);
        return it == at_.end() ? nullptr : &it->second->second;
    }
    void put(const Key& key, Value value) {
        if (Value* known = find(key)) {
            *known = std::move(value);
            return;
        }
        order_.emplace_back(key, std::move(value));
        at_.emplace(key, std::prev(order_.end()));
    }
    bool erase(const Key& key) {
        const auto it = at_.find(key);
        if (it == at_.end()) return false;
        order_.erase(it->second);
        at_.erase(it);
        return true;
    }
    std::pair<Key, Value> take_first() {
        std::pair<Key, Value> first(order_.front());
        at_.erase(first.first);
        order_.pop_front();
        return first;
    }
    template <class Test>
    void erase_keys(const Test& goes) {
        for (auto it = order_.begin(); it != order_.end();) {
            if (goes(it->first)) {
                at_.erase(it->first);
                it = order_.erase(it);
            } else {
                ++it;
            }
        }
    }
    void clear() {
        order_.clear();
        at_.clear();
    }

private:
    List order_;
    std::unordered_map<Key, typename List::iterator, PositionHash> at_;
};

struct Nothing {};
template <class Key>
using LinkedSet = LinkedMap<Key, Nothing>;

}  // namespace stonebreak
