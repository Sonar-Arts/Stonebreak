#include "game/server/appearance.hpp"

#include "game/abi.hpp"
#include "game/error.hpp"
#include "game/server/player.hpp"

#include <utility>

namespace stonebreak::server {

namespace {

constexpr const char* kCatalogue = "/appearance/cosmetics.json";
constexpr const char* kBody = "stonebreak:Player";  // whose look it is

std::unique_ptr<const character::Cosmetics> read_catalogue(const sbg_host& host) {
    sbg_bytes got;
    if (host.read == nullptr || host.read(host.user, kCatalogue, &got) <= 0) throw Error(std::string("no ") + kCatalogue);
    return std::make_unique<const character::Cosmetics>(Json::parse(got.bytes));
}

character::Look usual(const character::Cosmetics& catalogue) {
    character::Look look;
    catalogue.fill(look);
    return look;
}

}  // namespace

AppearanceHandler::AppearanceHandler(Context& ctx) : ctx_(ctx), catalogue_(read_catalogue(ctx.handle.host)), defaults_(usual(*catalogue_)) {}

void AppearanceHandler::on_peer_joined(Player& joined) { joined.send(packet(joined)); }

void AppearanceHandler::handle(Player& player, const net::PlayerAppearanceC2S& request, int64_t now) {
    if (!player.handshake_done() || (request.offer && player.appearance_stored())) return;
    auto look = player.allow_look_change(now) ? checked({reinterpret_cast<const char*>(request.appearance.data()), request.appearance.size()}) : std::nullopt;
    if (!look) {
        player.send(packet(player));  // back to what the server has
        return;
    }
    player.set_appearance(std::move(*look), true);
    ctx_.broadcast(Packet::of(packet(player)));
}

std::optional<character::Look> AppearanceHandler::checked(std::string_view record) const {
    try {
        return catalogue_->accept(record);
    } catch (const Error&) {
        return std::nullopt;
    }
}

character::Look AppearanceHandler::from_creation(std::string_view creation, const std::string& name) const {
    if (const auto json = saves::saved_look(creation)) {
        if (auto look = checked(*json)) return std::move(*look);
        log::warn(name + ": character creation look refused; using the defaults");
    }
    return defaults_;
}

std::optional<character::Look> AppearanceHandler::from_save(const std::optional<std::string>& look) const {
    if (!look) return std::nullopt;
    try {
        return catalogue_->accept(*look);
    } catch (const Error& e) {
        log::warn(std::string("Ignoring a saved look: ") + e.what());
        return std::nullopt;
    }
}

std::vector<uint8_t> AppearanceHandler::binary(const character::Look& look) {
    const std::string bytes = look.write(kBody, SBG_LOOK_BINARY);
    return {bytes.begin(), bytes.end()};
}

std::string AppearanceHandler::json(const character::Look& look) { return look.write(kBody, SBG_LOOK_JSON); }

net::PlayerAppearanceS2C AppearanceHandler::packet(const Player& player) { return {player.player_id(), binary(player.appearance())}; }

}  // namespace stonebreak::server
