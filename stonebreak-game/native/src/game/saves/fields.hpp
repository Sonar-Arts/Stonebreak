// The lenient way save files are read. They are JSON, but no parser ever read them: each field is looked for in the whole text, and the first
// place where its name is followed by a value of its kind counts, however deep that is. So a file can be damaged, or lack what came later, and the
// rest still reads; and a skill called "level" is taken for the level. Files depend on all of it, so it stays.
//
// What is between quotes counts as it stands: an escape is not undone, and a text ends at the first quote.
#pragma once

#include <array>
#include <cstdint>
#include <functional>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::saves {

class Fields {
public:
    // The text has to outlive this and what it answers.
    explicit Fields(std::string_view text) : text_(text) {}

    bool mentions(std::string_view key) const;  // its name in quotes, anywhere

    std::optional<std::string_view> text(std::string_view key) const;     // an empty one is none
    std::optional<std::string_view> any_text(std::string_view key) const;
    std::optional<std::string_view> digits(std::string_view key) const;   // with a minus; 12 of 12.5
    std::optional<std::string_view> decimal(std::string_view key) const;  // with an exponent
    std::optional<bool> flag(std::string_view key) const;
    // {"x": 1, "y": 2, "z": 3}
    std::optional<std::array<std::string_view, 3>> xyz(std::string_view key) const;
    // "x" and "y" in an object, where neither may come right after the brace. An exponent is not read: of 1.0E-4 it is 1.0.
    std::optional<std::array<std::string_view, 2>> xy(std::string_view key) const;

    // What is between the braces or brackets, up to the first that closes.
    std::optional<std::string_view> object(std::string_view key) const;
    std::optional<std::string_view> filled_object(std::string_view key) const;  // an empty one is none
    std::optional<std::string_view> list(std::string_view key) const;
    std::optional<std::string_view> filled_list(std::string_view key) const;

    // As above; they throw Error with the key when there is none, or with the number when it does not fit.
    std::string need_text(std::string_view key) const;
    int64_t need_long(std::string_view key) const;
    double need_double(std::string_view key) const;
    int32_t whole(std::string_view key, int32_t otherwise) const;
    int64_t whole_long(std::string_view key, int64_t otherwise) const;
    bool flag(std::string_view key, bool otherwise) const { return flag(key).value_or(otherwise); }

private:
    template <class Value>
    auto find(std::string_view key, const Value& value) const -> decltype(value(std::string_view()));

    std::string_view text_;
};

// Every "name": value in a text, in order. `value` gets what follows the colon and says how long the value is, 0 when it is none.
void each_named(std::string_view s, const std::function<size_t(std::string_view)>& value, const std::function<void(std::string_view name, std::string_view value)>& take);
// Every text in quotes. Without `empty`, two quotes in a row open one.
void each_quoted(std::string_view s, bool empty, const std::function<void(std::string_view)>& take);

// How long the value is that a text begins with; 0 when it is none.
size_t digits_in(std::string_view s, bool minus);
size_t list_in(std::string_view s);  // with its brackets

}  // namespace stonebreak::saves
