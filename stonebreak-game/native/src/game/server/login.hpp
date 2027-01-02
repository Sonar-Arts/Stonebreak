// How players come and go. A connection says who it is; what was saved of him is read while the server goes on; then he is in, or makes a character
// first. A name that is there already is taken over by its own client and nobody else. What a player is and has is written down when he goes, every half
// minute, and at the end.
#pragma once

#include "game/net/handshake.hpp"
#include "game/net/player.hpp"
#include "game/saves/records.hpp"
#include "game/server/player.hpp"
#include "game/vec.hpp"

#include <chrono>
#include <cstdint>
#include <filesystem>
#include <functional>
#include <future>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::server {

// What a new character's record says of itself, held to what there can be: nothing when it is fine, else what is wrong. Like every record it is looked
// through field by field (saves/fields.hpp).
std::optional<std::string> problem_of_creation(const Builds& builds, std::string_view json);
std::string background_of_creation(std::string_view json);  // "adventurer" when it does not say

class Login {
public:
    static constexpr std::string_view UNLOADABLE_SAVE = "Your saved player data could not be loaded right now. Please try again.";
    static constexpr std::string_view UNREADABLE_SAVE = "Your saved player data is unreadable and could not be set aside; ask the host to check it.";
    static constexpr std::chrono::seconds LOAD_TIMEOUT{30}, SET_ASIDE_TIMEOUT{5}, FLUSH_TIMEOUT{10};

    explicit Login(Context& ctx) : ctx_(ctx) {}
    Login(const Login&) = delete;
    Login& operator=(const Login&) = delete;

    void connected(const std::shared_ptr<mason::host::ServerConnection>& connection);
    void disconnected(const std::shared_ptr<mason::host::ServerConnection>& connection);
    void handle_handshake(const PlayerRef& player, const net::HandshakeC2S& hello);
    void handle_character_creation(const PlayerRef& player, const net::CharacterCreationC2S& creation);
    void poll();  // those whose records have been read come in: between ticks
    bool is_reading() const;  // a record is not there yet: the next poll has nothing for that one

    // What he spent and counted, as his client says. He is answered in any case.
    void handle_player_prefs(Player& player, const net::PlayerPrefsC2S& report);

    void save_all();        // everybody who is there; what they carry on their cursors stays there
    bool save_all_last();   // the same at the end: cursors are emptied, and it waits until it is written. False: somebody could not be
    void save_player(Player& player);

    // False: he was refused, and has been told. The host never is: he gets the usual character.
    bool accept_character_creation(Player& player, std::string_view json);
    // What was saved of him, or a new character at the spawn. False when it cannot be read: then nothing of him has changed.
    bool seed(Player& player, const std::optional<std::string>& text);

private:
    // What was saved of somebody, or why he cannot come in.
    struct Saved {
        std::optional<std::string> text;
        std::optional<std::string> notice;
        std::optional<std::string> refusal;
        std::optional<std::string> secret;
    };
    struct Reading {
        PlayerRef player;
        int32_t id;
        std::future<std::optional<std::string>> text;
        std::future<std::filesystem::path> aside;
        std::chrono::steady_clock::time_point until;
    };

    void read_saved(const PlayerRef& player, int32_t id);
    std::optional<Saved> look_at(Reading& reading);  // nothing: not yet
    void complete(const PlayerRef& player, int32_t id, std::optional<Saved> saved);
    void retire(Player& existing, const Player& newcomer);
    std::optional<std::string> hand_over(Player& existing);
    void welcome(const PlayerRef& player);
    void send_initial_data(const PlayerRef& player);
    void seed_fresh(Player& player, saves::PlayerRecord fresh, const std::optional<std::string>& background);
    void seed_from(Player& player, const saves::PlayerRecord& record);
    saves::PlayerRecord usual_character() const;
    std::string creation_echo(const saves::PlayerRecord& fresh, const std::optional<std::string>& background) const;
    void persist_leaving(Player& player);
    void gone(Player& player);  // the parts that have something of his
    void judge(Player& player, const net::PlayerPrefsC2S& report);
    void refuse_prefs(Player& player);
    bool can_be_saved(const Player& player) const { return !player.is_local() && player.is_inventory_seeded(); }
    std::string world_name() const { return ctx_.level().record().name; }

    Context& ctx_;
    int32_t next_provisional_ = 1;
    std::vector<Reading> readings_;
};

}  // namespace stonebreak::server
