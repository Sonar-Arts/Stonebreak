// The game's packets against what Java wrote and read: packet-bytes.txt and packet-values.txt, which PacketBytesTest keeps, have the bytes of
// every packet, its fields in words, and what comes of broken ones. Then names, numbers, item stacks, and bytes that nobody sent.
//   game_packets_test <the engine's library> <the folder of the two files> <the game's resources> [<a file of more "read" lines>]
#include "check.hpp"

#include "game/content.hpp"
#include "game/net/chat.hpp"
#include "game/net/entity.hpp"
#include "game/net/handshake.hpp"
#include "game/net/limits.hpp"
#include "game/net/names.hpp"
#include "game/net/player.hpp"
#include "game/net/protocol.hpp"
#include "game/net/sequences.hpp"
#include "game/net/vehicle.hpp"
#include "game/net/wire.hpp"
#include "game/net/world.hpp"

#include <algorithm>
#include <array>
#include <atomic>
#include <bit>
#include <cstdlib>
#include <fstream>
#include <functional>
#include <map>
#include <memory>
#include <new>
#include <random>
#include <set>
#include <vector>

// Everything asked for since the last look, to see that no bytes make a reader take memory they cannot fill.
static std::atomic<size_t> allocated{0};

#if defined(__GNUC__)
#define ALONE __attribute__((noinline))  // or GCC sees free() for what new gave
#else
#define ALONE
#endif
ALONE void* operator new(size_t size) {
    allocated += size;
    if (void* p = std::malloc(size == 0 ? 1 : size)) return p;
    throw std::bad_alloc();
}
ALONE void operator delete(void* p) noexcept { std::free(p); }
ALONE void operator delete(void* p, size_t) noexcept { std::free(p); }

namespace {

using namespace stonebreak;
using namespace stonebreak::net;
using mason::host::Packet;
using Bytes = std::vector<uint8_t>;

// ---- A packet in the words of Java's PacketWords ----------------------------------------------------------------------------------------------------

using Names = std::vector<const char*>;
const Names kGenerators{"STANDARD", "DIFFUSION"}, kScales{"ONE_TO_FOUR", "ONE_TO_TWO", "ONE_TO_ONE"}, kClimates{"BELTS", "ZONES", "LATITUDE"}, kCurves{"?", "V1", "V2"},
    kShapes{"?", "V1", "V2", "V3"}, kFeatures{"V0", "V1", "V2", "V3", "V4", "V5"}, kModes{"CLEAR", "CLOUDY", "RAIN", "STORM", "AUTO"},
    kRunes{"FIRE", "WATER", "ELECTRICITY", "WIND", "KINETIC", "LUMINOSITY", "BLIGHT", "PROJECTILE", "RADIUS", "DURATION", "POWER"};

std::string hex(uint64_t v, int digits) {
    char out[17];
    std::snprintf(out, sizeof out, "%0*llx", digits, static_cast<unsigned long long>(v));
    return out;
}

std::string hex(std::span<const uint8_t> bytes) {
    std::string out;
    for (const uint8_t b : bytes) out += hex(b, 2);
    return out;
}

std::string word(bool v) { return v ? "true" : "false"; }
std::string word(int8_t v) { return std::to_string(v); }
std::string word(int16_t v) { return std::to_string(v); }
std::string word(int32_t v) { return std::to_string(v); }
std::string word(int64_t v) { return std::to_string(v); }
std::string word(float v) { return hex(std::bit_cast<uint32_t>(v), 8); }
std::string word(double v) { return hex(std::bit_cast<uint64_t>(v), 16); }
std::string word(const Bytes& v) { return "0x" + hex(v); }
std::string word(const SharedBytes& v) { return word(*v); }
std::string word(const std::string& v) {
    std::string out = "\"";
    for (const char16_t c : mason::host::to_utf16(v)) {
        if (c == u'"' || c == u'\\') out += '\\';
        out += c >= u' ' && c <= u'~' ? std::string(1, static_cast<char>(c)) : "\\u" + hex(c, 4);
    }
    return out + '"';
}
std::string word(const std::optional<std::string>& v) { return v ? word(*v) : "null"; }

template <class T, class Say>
std::string list(const std::vector<T>& all, const Say& say) {
    std::string out;
    for (const T& v : all) out += (out.empty() ? "" : ",") + say(v);
    return "[" + out + "]";
}
std::string word(const std::vector<int32_t>& v) { return list(v, [](int32_t i) { return word(i); }); }
std::string word(const std::vector<float>& v) { return list(v, [](float f) { return word(f); }); }
std::string word(const std::vector<std::string>& v) { return list(v, [](const std::string& s) { return word(s); }); }
std::string word(const std::vector<CubePos>& v) { return list(v, [](const CubePos& c) { return word(c.x) + "," + word(c.y) + "," + word(c.z); }); }

std::string name(const Names& names, int32_t i) { return names.at(static_cast<size_t>(i)); }

using Parts = std::vector<std::pair<const char*, std::string>>;
std::string join(const Parts& parts, char between) {
    std::string out;
    for (const auto& [key, value] : parts) out += (out.empty() ? "" : std::string(1, between)) + key + "=" + value;
    return out;
}
std::string record(const Parts& parts) { return "{" + join(parts, ',') + "}"; }
std::string word(const NetItemStack& s) { return record({{"itemId", word(s.item)}, {"count", word(s.count)}, {"state", word(s.state)}}); }

// The fields of each packet, by Java's names and in its order. W(field): the name is the same here.
#define W(field) {#field, word(p.field)}
#define AS(java, field) {#java, word(p.field)}
#define XYZ W(x), W(y), W(z)
#define PACKET(type, ...) \
    Parts parts(const type& p) { return {__VA_ARGS__}; }

PACKET(HandshakeC2S, AS(protocolVersion, protocol_version), W(username), AS(clientSecret, client_secret), AS(compressionCodecs, compression_codecs))
PACKET(WelcomeS2C, AS(playerId, player_id), AS(worldSeed, world_seed), {"generatorType", name(kGenerators, p.generator_type)}, {"terrainScale", name(kScales, p.terrain_scale)},
       {"climateLayout", name(kClimates, p.climate_layout)}, {"heightCurve", name(kCurves, p.height_curve)},
       {"terrainModel", record({{"path", word(p.model_path)}, {"contentId", word(p.model_id)}})}, {"standardShape", name(kShapes, p.standard_shape)},
       {"worldFeatures", name(kFeatures, p.world_features)}, AS(spawnX, spawn_x), AS(spawnY, spawn_y), AS(spawnZ, spawn_z), AS(clientSecret, client_secret))
PACKET(NeedsCharacterCreationS2C, AS(playerId, player_id), AS(worldSeed, world_seed))
PACKET(KeepAliveC2S, W(nonce))
PACKET(KeepAliveS2C, W(nonce), AS(lastRttMs, last_rtt_ms))
PACKET(DisconnectC2S, W(reason))
PACKET(KickS2C, W(reason))

PACKET(ChatMessageC2S, W(text))
PACKET(ChatMessageS2C, AS(senderId, sender_id), AS(senderName, sender_name), W(text))

PACKET(BlockChangeC2S, XYZ, AS(blockTypeId, block), AS(prevBlockTypeId, was), AS(placementState, state), W(seq))
PACKET(BlockBreakStartC2S, XYZ)
PACKET(BlockToggleC2S, XYZ, W(seq))
PACKET(SnowLayerC2S, XYZ, W(layers), W(seq))
PACKET(BlockChangeS2C, XYZ, AS(blockTypeId, block))
PACKET(MultiBlockChangeS2C, AS(sectionX, section_x), AS(sectionY, section_y), AS(sectionZ, section_z), W(packed))
PACKET(BlockMetaS2C, AS(sectionX, section_x), AS(sectionY, section_y), AS(sectionZ, section_z), AS(metaKind, kind), W(packed))
PACKET(BlockStateS2C, XYZ, W(state), W(ack))
PACKET(BlockStateNamesS2C, AS(firstId, first_id), W(names))
PACKET(CubeRequestC2S, W(cubes))
PACKET(CubeUnloadC2S, W(cubes))
PACKET(CubeHashesC2S, W(cubes), W(hashes))
PACKET(CubeAckC2S, AS(processedCubes, processed_cubes), AS(processedKiB, processed_kib), AS(desiredCubesPerTick, desired_cubes_per_tick))
PACKET(CubeDataS2C, {"columns", list(p.columns, [](const auto& c) { return record({{"cx", word(c.x)}, {"cz", word(c.z)}, {"bytes", word(c.bytes)}}); })},
       {"cubes", list(p.cubes, [](const auto& c) {
            return record({{"cx", word(c.at.x)}, {"cy", word(c.at.y)}, {"cz", word(c.at.z)}, {"bytes", word(c.bytes)},
                           {"stateCells", list(c.states, [](const auto& s) { return word(s.cell); })}, {"stateValues", list(c.states, [](const auto& s) { return word(s.value); })}});
        })})
PACKET(SoundEventS2C, W(subject), AS(subjectId, subject_id), W(event), XYZ)
PACKET(TimeSetC2S, W(ticks))
PACKET(TimeSyncS2C, AS(worldTimeTicks, ticks), AS(timeSpeed, speed), W(frozen))
PACKET(WeatherSetC2S, {"mode", name(kModes, p.mode)}, W(world))
PACKET(WeatherSyncS2C, AS(weatherSeconds, seconds), {"mode", name(kModes, p.mode)},
       {"zones", list(p.zones, [](const auto& z) { return record({{"x", word(z.x)}, {"z", word(z.z)}, {"radius", word(z.radius)}, {"mode", name(kModes, z.mode)}}); })})
PACKET(CheatsSetC2S, W(enabled))
PACKET(CheatsStateS2C, W(enabled))
PACKET(PvpStateS2C, W(enabled))
PACKET(GoblinWatchS2C, W(active), {"cards", list(p.cards, [](const auto& c) {
            return record({{"title", word(c.title)}, {"rows", list(c.rows, [](const auto& r) {
                                return record({{"section", word(r.section)}, {"label", word(r.label)}, {"value", word(r.value)}, {"tone", word(r.tone)}});
                            })}});
        })})

PACKET(ReplicationPacket, W(data))
PACKET(EntityDamageC2S, AS(targetNetworkId, target_network_id), W(amount), AS(sourceOrdinal, source), AS(typeOrdinal, type), AS(hitKind, hit_kind), W(crit))
PACKET(EntityKnockbackC2S, AS(targetNetworkId, target_network_id), AS(dirX, dir_x), AS(dirZ, dir_z), W(horizontal), W(vertical))
PACKET(EntityStatusEffectC2S, AS(targetNetworkId, target_network_id), AS(effectId, effect_id), W(duration), W(magnitude))
PACKET(EntityShearC2S, AS(targetNetworkId, target_network_id))
Parts parts(const EntityResyncC2S&) { return {}; }
Parts parts(const DecoyCastC2S&) { return {}; }
PACKET(ProjectileSpawnC2S, W(kind), XYZ, W(vx), W(vy), W(vz), W(params), W(seq))
PACKET(RuneCastC2S, AS(castId, cast_id), XYZ, W(dx), W(dy), W(dz), AS(damageMult, damage_mult), W(overloaded), {"runes", list(p.runes, [](int32_t r) { return name(kRunes, r); })})
PACKET(RuneHoldC2S, AS(castId, cast_id), W(holding))
PACKET(RuneArcS2C, AS(fromX, from_x), AS(fromY, from_y), AS(fromZ, from_z), AS(toX, to_x), AS(toY, to_y), AS(toZ, to_z))

PACKET(VehicleActionC2S, W(action), AS(networkId, network_id), XYZ, W(yaw), W(seq))
PACKET(VehicleMoveC2S, AS(networkId, network_id), XYZ, W(yaw), AS(oarLeft, oar_left), AS(oarRight, oar_right))

PACKET(PlayerStateC2S, XYZ, W(yaw), W(pitch), W(flags), W(gesture), W(number))
PACKET(PlayerStateS2C, AS(playerId, player_id), XYZ, W(yaw), W(pitch), W(flags), W(gesture))
PACKET(PlayerPositionS2C, XYZ, W(refused))
PACKET(PlayerKnockbackS2C, W(vx), W(vy), W(vz))
PACKET(PlayerSleepS2C, AS(playerId, player_id), W(sleeping), AS(bedX, bed_x), AS(bedY, bed_y), AS(bedZ, bed_z), W(yaw))
PACKET(ViewDistanceC2S, W(chunks), AS(verticalBlocks, vertical_blocks))
PACKET(PlayerJoinS2C, AS(playerId, player_id), W(username), XYZ, W(appearance))
PACKET(PlayerLeaveS2C, AS(playerId, player_id))
PACKET(PlayerHeldItemS2C, AS(playerId, player_id), AS(itemId, item))
PACKET(PlayerAppearanceC2S, W(appearance), W(offer))
PACKET(PlayerAppearanceS2C, AS(playerId, player_id), W(appearance))
PACKET(PlayerHealthS2C, AS(playerId, player_id), W(health), AS(maxHealth, max_health), W(dead), W(cause))
PACKET(PlayerDamageC2S, AS(targetPlayerId, target_player_id), W(amount), AS(sourceOrdinal, source), AS(typeOrdinal, type), AS(hitKind, hit_kind), W(crit))
PACKET(PlayerLifeC2S, W(dead), XYZ)
PACKET(KillCreditS2C, AS(entityTypeOrdinal, entity_type), AS(damageDealt, damage_dealt), W(killed), AS(xpReward, xp_reward), AS(targetNetworkId, target_network_id),
       AS(sourceOrdinal, source), AS(hitKind, hit_kind), W(crit), W(saved), XYZ)
PACKET(StatCreditS2C, W(stat), W(amount))
PACKET(HotbarSelectC2S, W(slot))
PACKET(ConsumeHeldC2S, AS(itemId, item), W(seq))
PACKET(DropItemC2S, W(stack), W(seq))
PACKET(GiveItemS2C, W(stack))
PACKET(FishingRodC2S, XYZ, W(dx), W(dy), W(dz), W(seq))
PACKET(ContainerActionC2S, XYZ, AS(containerKind, container_kind), W(region), W(slot), AS(originRegion, origin_region), AS(originSlot, origin_slot), W(action), W(count), W(shift), W(seq))
PACKET(ContainerViewC2S, XYZ, W(kind), W(open))
PACKET(CraftC2S, AS(recipeId, recipe_id), W(count))
PACKET(CraftResultS2C, AS(recipeId, recipe_id), W(landings))
Parts parts(const InventoryResyncC2S&) { return {}; }
PACKET(InventorySyncS2C, W(payload), W(ack))
PACKET(CharacterCreationC2S, W(json))
PACKET(PlayerDataS2C, W(json))
PACKET(PlayerPrefsC2S, W(seq), W(provisional), W(json))
PACKET(ProgressS2C, AS(ackSeq, ack_seq), W(level), W(xp), AS(remainingCp, remaining_cp), AS(remainingSp, remaining_sp), AS(remainingFp, remaining_fp), AS(remainingAp, remaining_ap))

template <class... T>
std::string words_of_any(const Packet& packet) {
    std::string out = "a packet this test does not know";
    const auto look = [&](const auto* p) {
        if (p != nullptr) out = join(parts(*p), ' ');
    };
    (look(packet.as<T>()), ...);
    return out;
}

std::string words(const Packet& packet) {
    return words_of_any<HandshakeC2S, WelcomeS2C, NeedsCharacterCreationS2C, KeepAliveC2S, KeepAliveS2C, DisconnectC2S, KickS2C, ChatMessageC2S, ChatMessageS2C, BlockChangeC2S,
                        BlockBreakStartC2S, BlockToggleC2S, SnowLayerC2S, BlockChangeS2C, MultiBlockChangeS2C, BlockMetaS2C, BlockStateS2C, BlockStateNamesS2C, CubeRequestC2S,
                        CubeUnloadC2S, CubeHashesC2S, CubeAckC2S, CubeDataS2C, SoundEventS2C, TimeSetC2S, TimeSyncS2C, WeatherSetC2S, WeatherSyncS2C, CheatsSetC2S, CheatsStateS2C,
                        PvpStateS2C, GoblinWatchS2C, ReplicationPacket, EntityDamageC2S, EntityKnockbackC2S, EntityStatusEffectC2S, EntityShearC2S, EntityResyncC2S, DecoyCastC2S,
                        ProjectileSpawnC2S, RuneCastC2S, RuneHoldC2S, RuneArcS2C, VehicleActionC2S, VehicleMoveC2S, PlayerStateC2S, PlayerStateS2C, PlayerPositionS2C,
                        PlayerKnockbackS2C, PlayerSleepS2C, ViewDistanceC2S, PlayerJoinS2C, PlayerLeaveS2C, PlayerHeldItemS2C, PlayerAppearanceC2S, PlayerAppearanceS2C,
                        PlayerHealthS2C, PlayerDamageC2S, PlayerLifeC2S, KillCreditS2C, StatCreditS2C, HotbarSelectC2S, ConsumeHeldC2S, DropItemC2S, GiveItemS2C, FishingRodC2S,
                        ContainerActionC2S, ContainerViewC2S, CraftC2S, CraftResultS2C, InventoryResyncC2S, InventorySyncS2C, CharacterCreationC2S, PlayerDataS2C, PlayerPrefsC2S,
                        ProgressS2C>(packet);
}

// ---- The files ---------------------------------------------------------------------------------------------------------------------------------------------

Bytes unhex(std::string_view text) {
    if (text.starts_with("0x")) text.remove_prefix(2);
    Bytes out;
    for (size_t i = 0; i + 1 < text.size(); i += 2) out.push_back(static_cast<uint8_t>(std::stoi(std::string(text.substr(i, 2)), nullptr, 16)));
    return out;
}

// The next word of a line, and the line without it.
std::string_view next(std::string_view& line) {
    const size_t end = std::min(line.find(' '), line.size());
    const std::string_view word = line.substr(0, end);
    line.remove_prefix(std::min(end + 1, line.size()));
    return word;
}

int32_t number(std::string_view text) { return std::stoi(std::string(text)); }

std::vector<std::string> lines_of(const std::string& path) {
    std::ifstream in(path);
    std::vector<std::string> lines;
    for (std::string line; std::getline(in, line);) {
        if (line.ends_with('\r')) line.pop_back();
        lines.push_back(line);
    }
    return lines;
}

PacketDirection direction(std::string_view text) { return text == "SERVERBOUND" ? PacketDirection::serverbound : PacketDirection::clientbound; }

// What a body says, or why it is refused; `again`, when it is not: what it is written as.
std::string read(PacketDirection to, int32_t id, const Bytes& body, int32_t methods, std::optional<Bytes>& again) {
    try {
        PacketBuffer in{std::span<const uint8_t>(body)};
        const Packet packet = registry().decode_body(to, id, in);
        PacketBuffer out;
        out.set_peer_methods(methods);
        CHECK(registry().encode_body(to, packet, out) == id);
        again = Bytes(out.data().begin(), out.data().end());
        return words(packet);
    } catch (const PacketError& e) {
        return "refused=" + word(std::string(e.what()));
    }
}

bool same(const std::string& ours, std::string_view java, const std::string& line) {
    CHECK(ours == java);
    if (ours == java) return true;
    std::fprintf(stderr, "  %.100s\n  here: %.400s\n  Java: %.400s\n", line.c_str(), ours.c_str(), std::string(java).c_str());
    return false;
}

std::map<std::pair<PacketDirection, int32_t>, std::vector<Bytes>> samples;

void recorded(const std::string& folder) {
    const std::vector<std::string> bytes = lines_of(folder + "/packet-bytes.txt"), values = lines_of(folder + "/packet-values.txt");
    CHECK(bytes.size() > 300 && values.size() > bytes.size());
    std::set<std::string> understood;
    for (size_t i = 0; i < bytes.size() && i < values.size(); i++) {
        std::string_view line = bytes[i], value = values[i];
        const size_t head = bytes[i].rfind(' ');
        CHECK(value.substr(0, std::min(head, value.size())) == line.substr(0, head) || bytes[i].ends_with(' '));
        const std::string_view first = next(line);
        PacketDirection to = PacketDirection::clientbound;
        int32_t id = 1, methods = 0;
        std::string called = "CubeDataS2C";
        if (first == "cubes") {
            next(line);
            methods = number(next(line));
        } else {
            to = direction(first);
            id = number(next(line));
            called = next(line);
            next(line);
        }
        for (int skip = first == "cubes" ? 3 : 4; skip > 0; skip--) next(value);
        const Bytes body = unhex(line);
        std::optional<Bytes> again;
        same(read(to, id, body, methods, again), value, bytes[i]);
        if (!again) continue;
        CHECK(*again == body);
        understood.insert(called);
        samples[{to, id}].push_back(body);

        // With its number in front, as the registry writes it by itself.
        PacketBuffer in{std::span<const uint8_t>(body)};
        const Packet packet = registry().decode_body(to, id, in);
        CHECK(registry().name(to, packet) == called && registry().id(to, packet) == id);
        PacketBuffer whole;
        registry().encode(to, packet, whole);
        CHECK(registry().decode(to, whole).type() == packet.type());
    }
    CHECK(registry().all(PacketDirection::serverbound).size() == 41 && registry().all(PacketDirection::clientbound).size() == 35);
    for (const PacketDirection to : {PacketDirection::serverbound, PacketDirection::clientbound}) {
        for (const auto& [id, called] : registry().all(to)) {
            const bool there = understood.contains(called) || called == std::string_view("CubeAckC2S") || called == std::string_view("BlockStateNamesS2C");
            CHECK(there);  // those two: among the lines of read()
            if (!there) std::fprintf(stderr, "  no sample of %s\n", called);
        }
    }
}

// "read DIRECTION id 0xbytes 0xwritten|- words": most are broken packets.
void other_bytes(const std::string& file) {
    int count = 0, accepted = 0;
    for (const std::string& whole : lines_of(file)) {
        std::string_view line = whole;
        if (next(line) != "read") continue;
        const PacketDirection to = direction(next(line));
        const int32_t id = number(next(line));
        const Bytes body = unhex(next(line));
        const std::string_view written = next(line);
        std::optional<Bytes> again;
        same(read(to, id, body, 0, again), line, whole);
        CHECK(again.has_value() == (written != "-"));
        if (again) {
            CHECK(*again == unhex(written));
            samples[{to, id}].push_back(body);
            accepted++;
        }
        count++;
    }
    CHECK(count >= 200 && accepted >= 50);
    std::printf("%d other bodies, %d of them packets\n", count, accepted);
}

// ---- Bytes nobody sent ----------------------------------------------------------------------------------------------------------------------------------------

// A packet or a PacketError. Anything else ends the test.
bool decodes(PacketDirection to, int32_t id, const Bytes& body) {
    constexpr size_t kMost = size_t{32} << 20;
    const size_t before = allocated;
    bool good = true;
    try {
        PacketBuffer in{std::span<const uint8_t>(body)};
        registry().decode_body(to, id, in);
    } catch (const PacketError&) {
        good = false;
    }
    CHECK(allocated - before < kMost);
    return good;
}

void noise() {
    std::mt19937 dice(347);
    const auto below = [&](uint32_t n) { return static_cast<size_t>(dice() % n); };
    for (const PacketDirection to : {PacketDirection::serverbound, PacketDirection::clientbound}) {
        for (const auto& [id, called] : registry().all(to)) {
            for (int i = 0; i < 400; i++) {
                Bytes body(i % 10 == 0 ? below(4096) : below(48));
                for (uint8_t& b : body) b = static_cast<uint8_t>(dice());
                if (i % 7 == 0) {  // lengths of a few hundred million
                    constexpr std::array<uint8_t, 5> kHuge{0xFF, 0xFF, 0xFF, 0x7F, 0x07};
                    for (size_t at = 0; at + 5 <= body.size(); at += 9) std::ranges::copy(kHuge, body.begin() + static_cast<std::ptrdiff_t>(at));
                }
                decodes(to, id, body);
            }
        }
        CHECK(throws<PacketError>([&] { PacketBuffer in; registry().decode_body(to, 47, in); }));
        CHECK(throws<PacketError>([&] { PacketBuffer in; registry().decode_body(to, -1, in); }));
    }
    CHECK(samples.size() == 76);
    for (const auto& [packet, bodies] : samples) {
        const auto& [to, id] = packet;
        const Bytes& body = bodies.front();  // one Java wrote: a handshake may end early, and then more bytes are more of it
        for (size_t cut = 0; cut < body.size(); cut++) decodes(to, id, Bytes(body.begin(), body.begin() + static_cast<std::ptrdiff_t>(cut)));
        for (size_t more = 1; more <= 8; more++) {
            Bytes longer = body;
            longer.resize(body.size() + more);
            longer.back() = 0x5A;
            CHECK(!decodes(to, id, longer));
        }
    }
}

// ---- What a packet does to what it is given -----------------------------------------------------------------------------------------------------------------------

template <class T>
T through(const T& value, PacketDirection to) {
    PacketBuffer wire;
    const int32_t id = registry().encode_body(to, Packet::of(value), wire);
    return *registry().decode_body(to, id, wire).template as<T>();
}
constexpr PacketDirection kUp = PacketDirection::serverbound, kDown = PacketDirection::clientbound;

void limits() {
    CHECK(PROTOCOL_VERSION == 54);
    // A handshake from before there were secrets is read, so that its client can be told.
    PacketBuffer old;
    old.i32(15);
    old.string("Bob", MAX_NAME);
    const Packet hello = registry().decode_body(kUp, 6, old);
    CHECK(hello.as<HandshakeC2S>()->username == "Bob" && hello.as<HandshakeC2S>()->client_secret.empty() && hello.as<HandshakeC2S>()->compression_codecs == 0);

    // Too much text stops the packet; only these cut it, and half a pair becomes '?'.
    PacketBuffer out;
    CHECK(throws<PacketError>([&] { registry().encode_body(kDown, Packet::of(KickS2C{std::string(129, 'x')}), out); }));
    CHECK(throws<PacketError>([&] { registry().encode_body(kDown, Packet::of(BlockStateS2C{0, 0, 0, std::string(513, 'x'), 0}), out); }));
    const std::string half = std::string(4095, 'a') + "\xF0\x9F\x98\x80";
    const InventorySyncS2C sync = through(InventorySyncS2C(half, 5), kDown);
    CHECK(sync.payload == std::string(4095, 'a') + "?" && sync.ack == 5);
    GoblinWatchS2C watch{true, {{std::string(95, 't') + "\xF0\x9F\x98\x80", {}}}};
    watch.cards.resize(40);
    watch.cards[1].rows.resize(70);
    watch = through(watch, kDown);
    CHECK(watch.cards.size() == 32 && watch.cards[0].title == std::string(95, 't') + "?" && watch.cards[1].rows.size() == 64);

    // Under 64 K characters, over it in bytes.
    std::string big;
    for (int i = 0; i < 40'000; i++) big += "\xE2\x82\xAC";
    CHECK(!PlayerPrefsC2S::fits(big));
    const PlayerPrefsC2S prefs = through(PlayerPrefsC2S{3, true, big}, kUp);
    CHECK(prefs.seq == 3 && prefs.provisional && prefs.json.empty());

    WeatherSyncS2C weather;
    weather.zones.resize(SBG_ZONES_MOST + 1);
    CHECK(throws<PacketError>([&] { through(weather, kDown); }));  // who reads takes 16 and is left with bytes

    CHECK(throws<PacketError>([&] { through(CubeRequestC2S{std::vector<CubePos>(1025)}, kUp); }));
    CHECK(throws<PacketError>([&] { through(CubeHashesC2S{std::vector<CubePos>(2), {1}}, kUp); }));
    CHECK(throws<PacketError>([&] { through(CubeAckC2S{1, 0, std::numeric_limits<float>::quiet_NaN()}, kUp); }));
    CHECK(throws<PacketError>([&] { through(CubeAckC2S{1, 0, std::numeric_limits<float>::infinity()}, kUp); }));
    CHECK(throws<PacketError>([&] { through(CubeAckC2S{CubeAckC2S::MAX_PROCESSED + 1, 0, 1}, kUp); }));
    CHECK(throws<PacketError>([&] { through(BlockStateNamesS2C{0xFFFF, {"a", "b"}}, kDown); }));

    const CraftResultS2C crafted = through(CraftResultS2C{"r", {3, CraftResultS2C::FAILED, CraftResultS2C::DROPPED, 35}}, kDown);
    CHECK(crafted.failed() == 1 && crafted.made() == 3 && crafted.landings.back() == 35);

    // 8, each column its bytes and 24, each cube its bytes and 32, each state its units and 4.
    const auto three = std::make_shared<const Bytes>(Bytes{1, 2, 3});
    const CubeDataS2C cubes{{{0, 0, three}}, {{{1, 2, 3}, three, {{5, "\xF0\x9F\x98\x80"}}}, {{1, 3, 3}, nullptr, {}}}};
    CHECK(cubes.cubes[0].payload_bytes() == 41 && cubes.raw_size() == 8 + 27 + 41 + 32);

    CHECK(intent_number(Packet::of(DropItemC2S{{}, 7})) == 7 && intent_number(Packet::of(VehicleActionC2S{})) == 0 && !intent_number(Packet::of(CraftC2S{})));
    using namespace player_flags;
    CHECK(has(static_cast<int16_t>(0x8001), SWING) && !has(static_cast<int16_t>(0x8001), FLYING) && action(static_cast<int16_t>(-1)) == ACTION_EAT && action_bits(6) == action_bits(2));
}

void raw_blobs() {
    // For a sender that leaves the compressing to the socket's thread: the same packet, its last bytes as they are.
    const CubeDataS2C cubes{{{7, -7, std::make_shared<const Bytes>(Bytes(5000, 9))}}, {}};
    PacketBuffer raw;
    raw.keep_blob_raw().set_peer_methods(mnt_blob_methods());
    registry().encode_body(kDown, Packet::of(cubes), raw);
    CHECK(raw.raw_blob_at() == 0 && raw.data().size() > 5000);
    Bytes blob(static_cast<size_t>(mnt_blob_bound(raw.remaining())));
    blob.resize(static_cast<size_t>(mnt_blob_write(blob.data(), static_cast<int64_t>(blob.size()), raw.data().data(), raw.remaining(), raw.peer_methods())));
    PacketBuffer whole;
    whole.set_peer_methods(mnt_blob_methods());
    registry().encode_body(kDown, Packet::of(cubes), whole);
    CHECK(std::ranges::equal(blob, whole.data()) && blob.size() < 200);
}

void positions() {
    const auto through_wire = [](double v) {
        PacketBuffer b;
        write_position(b, v);
        return read_position(b);
    };
    for (const double v : {3.0e9 + 0.371, -300.25, -7'500'000'123.875}) CHECK(std::abs(through_wire(v) - v) < 1e-6);
    PacketBuffer near;
    write_position(near, 0.5);
    CHECK(near.remaining() == 5 && read_position(near) == 0.5);
    CHECK(through_wire(4.999999999) == 5.0);
    CHECK(through_wire(std::numeric_limits<double>::infinity()) == 0 && through_wire(1e300) == 0x1p63);
    for (const float offset : {1.5F, -0.1F, 1.0F, std::numeric_limits<float>::quiet_NaN()}) {
        PacketBuffer bad;
        write_varlong(bad, 3);
        bad.f32(offset);
        CHECK(throws<PacketError>([&] { read_position(bad); }));
    }
    for (const int64_t v : {int64_t{0}, int64_t{-1}, int64_t{1}, std::numeric_limits<int64_t>::min(), std::numeric_limits<int64_t>::max(), int64_t{-384}, int64_t{3'000'000'000}}) {
        PacketBuffer b;
        write_varlong(b, v);
        CHECK(b.remaining() <= 10 && read_varlong(b) == v && b.remaining() == 0);
    }
}

// ---- Item stacks -------------------------------------------------------------------------------------------------------------------------------------------------

void item_stacks(const char* resources) {
    const auto through_wire = [](const NetItemStack& s) {
        PacketBuffer b;
        write(b, s);
        NetItemStack back = read_stack(b);
        CHECK(b.remaining() == 0);
        return back;
    };
    const auto through_text = [](const NetItemStack& s) { return NetItemStack::from_metadata(s.to_metadata()); };
    for (const NetItemStack& s : {NetItemStack(1001, 64), NetItemStack(1020, 1, "Water"), NetItemStack(1025, 1, "Reeled in"), NetItemStack(7, 2, "a:b"), NetItemStack()}) {
        CHECK(through_wire(s) == s && through_text(s) == s);
    }
    CHECK(NetItemStack(7, 2, "a:b").to_metadata() == "7:2:a:b" && NetItemStack(7, 2).to_metadata() == "7:2");
    CHECK(!NetItemStack(1, 1, "  ").state && !NetItemStack(1, 1, std::string(65, 'x')).state && NetItemStack(1, 1, std::string(64, 'x')).state);
    CHECK(!NetItemStack(1, 1, "\xE2\x80\x83").state);  // white space of another script
    CHECK(through_wire(NetItemStack(-4, -5)) == NetItemStack());
    for (const char* broken : {"", "12", "x:3", "12:-3", ":", "12:", "12:3.0", "99999999999:1"}) CHECK(NetItemStack::from_metadata(broken) == NetItemStack());
    CHECK(NetItemStack::from_metadata(" 12 :\t3") == NetItemStack(12, 3) && NetItemStack::from_metadata("12:3:") == NetItemStack(12, 3));

    PacketBuffer hostile;
    hostile.varint(5);
    hostile.varint(-1);
    hostile.string("", MAX_STACK_STATE);
    CHECK(throws<PacketError>([&] { read_stack(hostile); }));
    PacketBuffer large;
    large.varint(5);
    large.varint(1);
    large.varint(MAX_STACK_STATE * 4 + 1);
    large.raw(Bytes(MAX_STACK_STATE * 4 + 1));
    CHECK(throws<PacketError>([&] { read_stack(large); }));
    PacketBuffer cut;
    cut.varint(5);
    CHECK(throws<PacketError>([&] { read_stack(cut); }));

    mason::host::Assets assets(mason::host::folders({resources}), 4);
    Content content(assets);
    content.start();
    content.load();
    const ItemStack bucket{content.items.WOODEN_BUCKET, 5, "Water"};
    CHECK(NetItemStack::of(bucket) == NetItemStack(bucket.item, 5, "Water") && NetItemStack::of(bucket, 2) == NetItemStack(bucket.item, 2, "Water"));
    CHECK(NetItemStack::of(ItemStack{}) == NetItemStack() && NetItemStack::of(ItemStack{bucket.item, 0, "Water"}, 3) == NetItemStack());
    const ItemStack back = through_wire(NetItemStack::of(bucket, 1)).to_stack(content);
    CHECK(back.item == bucket.item && back.count == 1 && back.state == "Water");
    CHECK(NetItemStack(content.blocks.STONE, 3).to_stack(content).count == 3);
    CHECK(NetItemStack(999'999, 4).to_stack(content).empty() && NetItemStack().to_stack(content).empty() && NetItemStack(content.blocks.STONE, 0).to_stack(content).empty());
}

// ---- Names and numbers ----------------------------------------------------------------------------------------------------------------------------------------------

void names() {
    for (const char* good : {"Player", "x", "Bob_42", "Mr.Bob-2", "Bob Smith", "aaaaaaaaaaaaaaaaaaaaaaaa"}) CHECK(valid_player_name(good));
    for (const char* bad : {"", "aaaaaaaaaaaaaaaaaaaaaaaaa", "[SERVER]", " Bob", "Bob ", "Bob  Smith", "Bob\n", "B\xC3\xB8" "b"}) CHECK(!valid_player_name(bad));
    CHECK(fitting_player_name("Bob Smith") == "Bob Smith");
    CHECK(fitting_player_name("  Bob   [Smith] ") == "Bob Smith");
    CHECK(fitting_player_name("[SERVER]") == "SERVER");
    CHECK(fitting_player_name("abcdefghijklmnopqrstuvwxyz") == "abcdefghijklmnopqrstuvwx");
    CHECK(fitting_player_name("!!!") == "Player" && fitting_player_name("") == "Player");
    CHECK(fitting_player_name("B\xC3\xB8" "b") == "Bb");
    CHECK(valid_player_name(fitting_player_name("  ~~ weird name ~~ ")));
    CHECK(PLAYER_NAME_RULE.find(std::to_string(MAX_PLAYER_NAME)) != std::string_view::npos);

    // As Java has them.
    CHECK(stable_player_id("Chace") == 335816621 && stable_player_id("Alice") == 752715143 && stable_player_id("Bob") == 1808507252 && stable_player_id("") == 18652613);
    CHECK(stable_player_id("Mr.Bob-2") == 987147408 && stable_player_id("B\xC3\xB8" "b") == 1019052735 && stable_player_id("\xF0\x9F\x98\x80") == 1261552824);
}

void sequences() {
    PrefsSequencer reports;
    CHECK(reports.pools_current(0, 5) && reports.last() == 0);
    const int32_t first = reports.next(0), second = reports.next(1);  // a point was spent between them
    CHECK(first == 1 && second == 2 && reports.last() == 2);
    CHECK(!reports.pools_current(first, 1) && reports.pools_current(second, 1));
    CHECK(!reports.pools_current(second, 2));  // spent since

    SlotIntents intents;
    CHECK(intents.current(0));  // nothing was sent
    CHECK(intents.next() == 1 && !intents.current(0) && intents.current(1) && intents.skipped_sync_needs_resync());
    CHECK(intents.next_answered() == 2 && !intents.current(1) && !intents.skipped_sync_needs_resync());
    intents.session_started();
    CHECK(intents.current(0));  // the next server never heard of those
    CHECK(intents.next() == 3 && !intents.current(2) && intents.current(3));
}

}  // namespace

int main(int argc, char** argv) {
    if (sbg_engine(engine_at(argv[1])) != SBG_OK) {
        std::fprintf(stderr, "%s\n", sbg_last_error());
        return 1;
    }
    recorded(argv[2]);
    other_bytes(std::string(argv[2]) + "/packet-values.txt");
    if (argc > 4) other_bytes(argv[4]);
    noise();
    limits();
    raw_blobs();
    positions();
    item_stacks(argv[3]);
    names();
    sequences();
    return report();
}
