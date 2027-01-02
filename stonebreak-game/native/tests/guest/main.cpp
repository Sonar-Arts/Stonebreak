// A short visit to a server over TCP: comes in, makes a character, stands at the spawn, asks for the land there, says something, puts down a block and
// leaves. What it saw goes to stdout, a line each, for whoever compares it with what the server has.
//   stonebreak-guest <port> <name> <file with the character> <block to put down, which the server gives him meanwhile>
#include "check.hpp"

#include "game/handle.hpp"
#include "game/net/chat.hpp"
#include "game/net/handshake.hpp"
#include "game/net/limits.hpp"
#include "game/net/player.hpp"
#include "game/net/protocol.hpp"
#include "game/net/world.hpp"

#include "mason/host/net.hpp"

#include <chrono>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <functional>
#include <iterator>
#include <set>
#include <stdexcept>
#include <string>
#include <thread>
#include <tuple>
#include <vector>

using namespace stonebreak;
using mason::host::NetAddress;
using mason::host::NetworkClient;
using mason::host::Packet;

namespace {

class Guest {
public:
    explicit Guest(int32_t port) : connection_(net_.connect(NetAddress::tcp("127.0.0.1", port))) {}

    template <class T>
    void send(T packet) {
        connection_->send(Packet::of(std::move(packet)), false);
    }

    // The first packet of its kind from `from` on that fits.
    template <class T>
    T await(const char* what, const std::function<bool(const T&)>& fits = [](const T&) { return true; }) {
        const auto give_up = std::chrono::steady_clock::now() + std::chrono::seconds(20);
        for (size_t at = 0;;) {
            for (; at < received_.size(); at++) {
                const T* const packet = received_[at].template as<T>();
                if (packet != nullptr && fits(*packet)) return *packet;
            }
            if (!kicked_.empty()) throw std::runtime_error("sent away: " + kicked_);
            if (closed_) throw std::runtime_error(std::string("the connection is gone, waiting for ") + what);
            if (std::chrono::steady_clock::now() > give_up) throw std::runtime_error(std::string("waited too long for ") + what);
            pump();
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
    }

private:
    void pump() {
        net_.drain([&](const NetworkClient::Event& e) {
            if (e.kind == NetworkClient::Kind::disconnect) closed_ = true;
            if (e.kind != NetworkClient::Kind::packet) return;
            if (const auto* alive = e.packet.as<net::KeepAliveS2C>()) send(net::KeepAliveC2S{alive->nonce});
            if (const auto* kick = e.packet.as<net::KickS2C>()) kicked_ = kick->reason;
            received_.push_back(e.packet);
        });
    }

    NetworkClient net_{net::registry(), [](const std::string& why) { std::printf("warning %s\n", why.c_str()); }};
    std::shared_ptr<mason::host::ClientConnection> connection_;
    std::vector<Packet> received_;
    std::string kicked_;
    bool closed_ = false;
};

void visit(int32_t port, const std::string& name, const std::string& file, int16_t block) {
    std::ifstream in(file, std::ios::binary);
    const std::vector<uint8_t> character{std::istreambuf_iterator<char>(in), {}};

    Guest guest(port);
    guest.send(net::HandshakeC2S{net::PROTOCOL_VERSION, name, "", static_cast<int32_t>(mnt_blob_methods())});
    guest.await<net::NeedsCharacterCreationS2C>("the question for a character");
    guest.send(net::CharacterCreationC2S{character});
    const auto welcome = guest.await<net::WelcomeS2C>("the welcome");
    std::printf("welcome %d seed %lld spawn %.3f %.3f %.3f secret %zu\n", welcome.player_id, static_cast<long long>(welcome.world_seed), welcome.spawn_x,
                welcome.spawn_y, welcome.spawn_z, welcome.client_secret.size());
    std::printf("inventory %s\n", guest.await<net::InventorySyncS2C>("what he has").payload.c_str());

    guest.send(net::PlayerStateC2S{welcome.spawn_x, welcome.spawn_y, welcome.spawn_z, 90.0f, 0.0f, 1, 0, 0});
    const Pos feet{static_cast<int64_t>(std::floor(welcome.spawn_x)), static_cast<int64_t>(std::floor(welcome.spawn_y)),
                   static_cast<int64_t>(std::floor(welcome.spawn_z))};
    net::CubeRequestC2S ask;
    for (int64_t y = -1; y <= 1; y++) {
        for (int64_t z = -1; z <= 1; z++) {
            for (int64_t x = -1; x <= 1; x++) ask.cubes.push_back({(feet.x >> 5) + x, (feet.y >> 5) + y, (feet.z >> 5) + z});
        }
    }
    guest.send(ask);
    std::set<std::tuple<int64_t, int64_t, int64_t>> cubes;
    guest.await<net::CubeDataS2C>("all the land he asked for", [&](const net::CubeDataS2C& data) {
        for (const auto& c : data.cubes) {
            if (!cubes.emplace(c.at.x, c.at.y, c.at.z).second) continue;
            std::printf("cube %lld %lld %lld bytes %zu\n", static_cast<long long>(c.at.x), static_cast<long long>(c.at.y), static_cast<long long>(c.at.z), c.bytes->size());
        }
        return cubes.size() >= ask.cubes.size();
    });

    guest.send(net::ChatMessageC2S{"hello from " + name});
    const auto chat = guest.await<net::ChatMessageS2C>("his own words", [&](const auto& c) { return c.text.find("hello from") != std::string::npos; });
    std::printf("chat %s: %s\n", chat.sender_name.c_str(), chat.text.c_str());

    // The one who started him gives him the block when he has read this.
    std::printf("waits\n");
    std::fflush(stdout);
    const std::string token = "B:" + std::to_string(block) + ":";  // as sbg_stack_encode writes it
    guest.await<net::InventorySyncS2C>("the block", [&](const auto& s) { return ("|" + s.payload).find("|" + token) != std::string::npos; });
    for (int32_t up = 0; up < 3; up++) {
        const Pos at{feet.x + 1, feet.y + up, feet.z};
        guest.send(net::BlockChangeC2S{static_cast<int32_t>(at.x), static_cast<int32_t>(at.y), static_cast<int32_t>(at.z), block, 0, "", 0});
        const auto answer = guest.await<net::BlockChangeS2C>("an answer to the block", [&](const auto& b) { return b.x == at.x && b.y == at.y && b.z == at.z; });
        if (answer.block != block) continue;  // something was there
        std::printf("placed %lld %lld %lld\n", static_cast<long long>(at.x), static_cast<long long>(at.y), static_cast<long long>(at.z));
        break;
    }
    guest.send(net::DisconnectC2S{"goodbye"});
    std::this_thread::sleep_for(std::chrono::milliseconds(200));
    std::printf("left\n");
}

}  // namespace

int main(int argc, char** argv) {
    if (argc != 5) return 2;
    if (sbg_engine(engine_at(GUEST_ENGINE)) < 0) {
        std::printf("FAILED %s\n", sbg_last_error());
        return 1;
    }
    try {
        visit(std::stoi(argv[1]), argv[2], argv[3], static_cast<int16_t>(std::stoi(argv[4])));
        return 0;
    } catch (const std::exception& e) {
        std::printf("FAILED %s\n", e.what());
        return 1;
    }
}
