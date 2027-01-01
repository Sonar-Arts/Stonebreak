// JSON as the game's data files have it. Members keep their order, and a value is read as another kind the way Jackson does it, because the
// files were made against that: "12" is a number, 1 is true, 3.7 is the integer 3.
#pragma once

#include <cstdint>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace stonebreak {

class Json {
public:
    enum class Kind { Missing, Null, Bool, Integer, Real, Text, Array, Object };

    // Throws Error with the place.
    static Json parse(std::string_view text);
    // The value a text begins with, as Jackson's readTree takes it: what comes after it does not count, and of nothing at all it is Missing.
    // Stricter with numbers than parse. Half of a surrogate pair is a question mark in a text and an error in a name.
    static Json parse_first(std::string_view text);

    Kind kind() const { return kind_; }
    bool missing() const { return kind_ == Kind::Missing; }
    bool null() const { return kind_ == Kind::Null || kind_ == Kind::Missing; }
    bool is_object() const { return kind_ == Kind::Object; }
    bool is_array() const { return kind_ == Kind::Array; }
    bool is_text() const { return kind_ == Kind::Text; }
    bool is_number() const { return kind_ == Kind::Integer || kind_ == Kind::Real; }

    // The member; Missing when it is not there or this is no object.
    const Json& operator[](std::string_view name) const;
    bool has(std::string_view name) const { return !(*this)[name].missing(); }
    bool has_value(std::string_view name) const { return !(*this)[name].null(); }
    const std::vector<std::pair<std::string, Json>>& members() const { return members_; }
    // Of an array; none otherwise.
    const std::vector<Json>& items() const { return items_; }

    // Of an array its values, of an object its members'.
    std::vector<const Json*> elements() const;

    int32_t as_int(int32_t otherwise = 0) const;
    double as_double() const;
    float as_float() const { return static_cast<float>(as_double()); }
    bool as_bool() const;
    std::string as_text() const;

private:
    friend class JsonParser;
    Kind kind_ = Kind::Missing;
    bool bool_ = false;
    int64_t integer_ = 0;
    double real_ = 0;
    std::string text_;  // of a text, and of an integer that is too large for integer_
    std::vector<Json> items_;
    std::vector<std::pair<std::string, Json>> members_;
};

}  // namespace stonebreak
