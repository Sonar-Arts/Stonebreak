#include "game/net/item_stack.hpp"

#include "game/java.hpp"
#include "game/saves/text.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak::net {

NetItemStack::NetItemStack(int32_t of_item, int32_t of_count, std::optional<std::string> in_state) : item(of_item), count(of_count) {
    if (in_state && !saves::blank(*in_state) && mason::host::utf16_units(*in_state) <= MAX_STACK_STATE) state = std::move(in_state);
}

NetItemStack NetItemStack::of(const ItemStack& stack) { return of(stack, stack.count); }

NetItemStack NetItemStack::of(const ItemStack& stack, int32_t count) { return stack.empty() ? NetItemStack() : NetItemStack(stack.item, count, stack.state); }

ItemStack NetItemStack::to_stack(const Content& content) const {
    if (empty() || (content.item(item) == nullptr && content.block(item) == nullptr)) return {};
    return {item, count, state};
}

std::string NetItemStack::to_metadata() const {
    std::string out = std::to_string(item) + ":" + std::to_string(count);
    if (state) out += ":" + *state;
    return out;
}

NetItemStack NetItemStack::from_metadata(std::string_view metadata) {
    const size_t first = metadata.find(':');
    if (first == std::string_view::npos) return {};
    const size_t second = metadata.find(':', first + 1);
    const auto number = [](std::string_view s) { return java::parse_int(java::trim(s)).value_or(-1); };
    const int32_t item = number(metadata.substr(0, first));
    const int32_t count = number(metadata.substr(first + 1, second == std::string_view::npos ? second : second - first - 1));
    if (item < 0 || count < 0) return {};
    return {item, count, second == std::string_view::npos ? std::nullopt : std::optional<std::string>(metadata.substr(second + 1))};
}

void write(mason::host::PacketBuffer& out, const NetItemStack& s) {
    out.varint(std::max(0, s.item));
    out.varint(std::max(0, s.count));
    out.string(s.state ? std::string_view(*s.state) : std::string_view(), MAX_STACK_STATE);
}

NetItemStack read_stack(mason::host::PacketBuffer& in) {
    const int32_t item = in.read_varint();
    const int32_t count = in.read_varint();
    if (item < 0 || count < 0) throw mason::host::PacketError("Item stack out of range: id=" + std::to_string(item) + " count=" + std::to_string(count));
    return {item, count, in.read_string(MAX_STACK_STATE)};
}

}  // namespace stonebreak::net
