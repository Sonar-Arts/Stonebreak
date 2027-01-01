// A java.util.HashMap with texts as keys, as far as its order goes: what a character has was kept in such maps, and the order they are walked in is on
// the wire. It depends on how the map came to be, so everything that is done to it is done here as it is there: a put goes to the end of its bucket and
// a merge to the front, and a table that grew stays large. (Buckets of more than eight in a table of 64 or more become trees there, which would
// take more keys with the same low bits than a character has.)
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace stonebreak::character {

// HashMap.hash of a String: over its UTF-16 units.
inline uint32_t java_hash(std::string_view utf8) {
    uint32_t h = 0;
    for (size_t i = 0; i < utf8.size();) {
        const auto byte = [&](size_t k) { return k < utf8.size() ? static_cast<unsigned char>(utf8[k]) & 0x3Fu : 0u; };
        const auto first = static_cast<unsigned char>(utf8[i]);
        uint32_t c = first;
        size_t n = 1;
        if (first >= 0xF0) {
            c = (first & 7u) << 18 | byte(i + 1) << 12 | byte(i + 2) << 6 | byte(i + 3);
            n = 4;
        } else if (first >= 0xE0) {
            c = (first & 15u) << 12 | byte(i + 1) << 6 | byte(i + 2);
            n = 3;
        } else if (first >= 0xC0) {
            c = (first & 31u) << 6 | byte(i + 1);
            n = 2;
        }
        i += n;
        if (c >= 0x10000) {
            h = h * 31 + (0xD800 + ((c - 0x10000) >> 10));
            c = 0xDC00 + ((c - 0x10000) & 0x3FF);
        }
        h = h * 31 + c;
    }
    return h ^ h >> 16;
}

template <class V>
class HashOrder {
public:
    struct Node {
        std::string key;
        uint32_t hash = 0;
        V value{};
    };

    HashOrder() = default;
    HashOrder(HashOrder&&) = default;
    HashOrder& operator=(HashOrder&&) = default;
    HashOrder(const HashOrder&) = delete;  // new HashMap<>(other) is not a copy of its table: copied()
    HashOrder& operator=(const HashOrder&) = delete;

    HashOrder copied() const {
        HashOrder out;
        out.put_all(*this);
        return out;
    }

    size_t size() const { return size_; }
    bool empty() const { return size_ == 0; }

    const V* find(std::string_view key) const {
        if (table_.empty()) return nullptr;
        const uint32_t h = java_hash(key);
        for (const Node& n : table_[h & (table_.size() - 1)]) {
            if (n.hash == h && n.key == key) return &n.value;
        }
        return nullptr;
    }
    V* find(std::string_view key) { return const_cast<V*>(std::as_const(*this).find(key)); }
    V get(std::string_view key, V otherwise) const {
        const V* v = find(key);
        return v == nullptr ? otherwise : *v;
    }

    void put(std::string_view key, V value) {
        if (V* v = find(key)) {
            *v = value;
            return;
        }
        if (table_.empty()) grow();
        const uint32_t h = java_hash(key);
        auto& bucket = table_[h & (table_.size() - 1)];
        bucket.push_back({std::string(key), h, value});
        if (bucket.size() > 8 && table_.size() < 64) grow();
        if (++size_ > threshold_) grow();
    }

    // merge(key, more, Integer::sum)
    void add(std::string_view key, V more) {
        if (size_ > threshold_ || table_.empty()) grow();
        if (V* v = find(key)) {
            *v = static_cast<V>(static_cast<uint32_t>(*v) + static_cast<uint32_t>(more));
            return;
        }
        const uint32_t h = java_hash(key);
        auto& bucket = table_[h & (table_.size() - 1)];
        bucket.insert(bucket.begin(), {std::string(key), h, more});
        if (bucket.size() > 7 && table_.size() < 64) grow();
        ++size_;
    }

    bool remove(std::string_view key) {
        if (table_.empty()) return false;
        const uint32_t h = java_hash(key);
        auto& bucket = table_[h & (table_.size() - 1)];
        const auto it = std::find_if(bucket.begin(), bucket.end(), [&](const Node& n) { return n.hash == h && n.key == key; });
        if (it == bucket.end()) return false;
        bucket.erase(it);
        --size_;
        return true;
    }
    // remove(key, value)
    void remove_if_is(std::string_view key, V value) {
        const V* v = find(key);
        if (v != nullptr && *v == value) remove(key);
    }
    template <class Goes>
    void remove_keys(const Goes& goes) {
        for (auto& bucket : table_) size_ -= std::erase_if(bucket, [&](const Node& n) { return goes(n.key); });
    }

    void clear() {  // the table stays as large as it is
        for (auto& bucket : table_) bucket.clear();
        size_ = 0;
    }

    void reserve_for(size_t count) {  // what putAll does before it puts
        if (count == 0) return;
        if (table_.empty()) {
            const auto least = static_cast<size_t>(std::ceil(static_cast<double>(count) / 0.75));
            if (least > threshold_) threshold_ = power_of_two(least);
        } else {
            while (count > threshold_) grow();
        }
    }
    void put_all(const HashOrder& from) {
        reserve_for(from.size());
        from.each([&](const std::string& key, const V& value) { put(key, value); });
    }

    template <class Take>
    void each(const Take& take) const {
        for (const auto& bucket : table_) {
            for (const Node& n : bucket) take(n.key, n.value);
        }
    }
    template <class Is>
    bool all(const Is& is) const {
        for (const auto& bucket : table_) {
            for (const Node& n : bucket) {
                if (!is(n.key, n.value)) return false;
            }
        }
        return true;
    }

private:
    static size_t power_of_two(size_t least) {
        size_t n = 1;
        while (n < least) n *= 2;
        return n;
    }

    void grow() {
        const size_t size = !table_.empty() ? table_.size() * 2 : threshold_ > 0 ? threshold_ : 16;
        std::vector<std::vector<Node>> larger(size);
        for (auto& bucket : table_) {
            for (Node& n : bucket) larger[n.hash & (size - 1)].push_back(std::move(n));
        }
        table_ = std::move(larger);
        threshold_ = size * 3 / 4;
    }

    std::vector<std::vector<Node>> table_;
    size_t size_ = 0;
    size_t threshold_ = 0;  // before there is a table: how large the first one is
};

using Counts = HashOrder<int32_t>;
using Names = HashOrder<char>;

}  // namespace stonebreak::character
