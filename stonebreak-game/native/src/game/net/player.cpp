#include "game/net/player.hpp"

#include "game/net/limits.hpp"
#include "game/net/protocol.hpp"
#include "game/net/wire.hpp"
#include "stonebreak/character.h"

#include <algorithm>
#include <utility>

namespace stonebreak::net {

namespace {

constexpr int32_t kMaxCreationBytes = 32 * 1024;
constexpr int32_t kMaxPlayerBytes = 64 * 1024;
constexpr int32_t kMaxRecipe = 256;
constexpr int32_t kMaxAttempts = 256;

void encode_result(PacketBuffer& out, const CraftResultS2C& p) {
    out.string(p.recipe_id, kMaxRecipe);
    out.varint(static_cast<int32_t>(p.landings.size()));
    for (const int32_t landing : p.landings) out.u8(static_cast<uint8_t>(landing));
}

CraftResultS2C decode_result(PacketBuffer& in) {
    CraftResultS2C p;
    p.recipe_id = in.read_string(kMaxRecipe);
    const int32_t count = read_count(in, kMaxAttempts, "craft attempt");
    for (int32_t i = 0; i < count; i++) p.landings.push_back(static_cast<int8_t>(in.read_u8()));
    return p;
}

// A text whose length is four bytes, and which only its bytes limit.
void write_long_text(PacketBuffer& out, std::string_view text) {
    out.i32(static_cast<int32_t>(text.size()));
    write_text(out, text);
}

std::string read_long_text(PacketBuffer& in, int32_t most_bytes, const char* packet) {
    const int32_t length = in.read_i32();
    if (length < 0 || length > most_bytes) throw PacketError(std::string(packet) + " payload out of range: " + std::to_string(length));
    return read_text(in, length);
}

void encode_sync(PacketBuffer& out, const InventorySyncS2C& p) {
    write_long_text(out, p.payload);
    out.varint(p.ack);
}

InventorySyncS2C decode_sync(PacketBuffer& in) {
    std::string payload = read_long_text(in, InventorySyncS2C::MAX_PAYLOAD, "InventorySyncS2C");
    const int32_t ack = in.read_varint();
    return {std::move(payload), ack};
}

void encode_prefs(PacketBuffer& out, const PlayerPrefsC2S& p) {
    out.i32(p.seq);
    out.boolean(p.provisional);
    write_long_text(out, PlayerPrefsC2S::fits(p.json) ? std::string_view(p.json) : std::string_view());
}

PlayerPrefsC2S decode_prefs(PacketBuffer& in) {
    PlayerPrefsC2S p;
    p.seq = in.read_i32();
    p.provisional = in.read_boolean();
    p.json = read_long_text(in, PlayerPrefsC2S::MAX_JSON_BYTES, "PlayerPrefsC2S");
    return p;
}

}  // namespace

int32_t CraftResultS2C::failed() const { return static_cast<int32_t>(std::ranges::count(landings, static_cast<int32_t>(FAILED))); }

InventorySyncS2C::InventorySyncS2C(std::string text, int32_t last) : payload(mason::host::first_units(std::move(text), MAX_PAYLOAD)), ack(last) {}

void add_player_packets(PacketRegistry& r) {
    using enum PacketDirection;
    add<PlayerStateC2S>(r, serverbound, 2, "PlayerStateC2S", [](auto& w, auto& p) {
        w.position(p.x, p.y, p.z);
        w.fixed(p.yaw, p.pitch, p.flags, p.gesture, p.number);
    });
    add<ViewDistanceC2S>(r, serverbound, 8, "ViewDistanceC2S", [](auto& w, auto& p) { w.fixed(p.chunks, p.vertical_blocks); });
    add<DropItemC2S>(r, serverbound, 16, "DropItemC2S", [](auto& w, auto& p) {
        w.stack(p.stack);
        w.varint(p.seq);
    });
    add<CharacterCreationC2S>(r, serverbound, 20, "CharacterCreationC2S", [](auto& w, auto& p) { w.bytes(p.json, kMaxCreationBytes); });
    add<ContainerActionC2S>(r, serverbound, 24, "ContainerActionC2S", [](auto& w, auto& p) {
        w.fixed(p.x, p.y, p.z, p.container_kind, p.region, p.slot, p.origin_region, p.origin_slot, p.action, p.count, p.shift);
        w.varint(p.seq);
    });
    add<HotbarSelectC2S>(r, serverbound, 25, "HotbarSelectC2S", [](auto& w, auto& p) { w.byte(p.slot); });
    r.add<PlayerPrefsC2S>(serverbound, 26, "PlayerPrefsC2S", encode_prefs, decode_prefs);
    add<PlayerLifeC2S>(r, serverbound, 28, "PlayerLifeC2S", [](auto& w, auto& p) {
        w.fixed(p.dead);
        w.position(p.x, p.y, p.z);
    });
    add<ConsumeHeldC2S>(r, serverbound, 29, "ConsumeHeldC2S", [](auto& w, auto& p) {
        w.varint(p.item);
        w.varint(p.seq);
    });
    add<InventoryResyncC2S>(r, serverbound, 31, "InventoryResyncC2S", [](auto&, auto&) {});
    add<FishingRodC2S>(r, serverbound, 36, "FishingRodC2S", [](auto& w, auto& p) {
        w.position(p.x, p.y, p.z);
        w.fixed(p.dx, p.dy, p.dz);
        w.varint(p.seq);
    });
    add<PlayerDamageC2S>(r, serverbound, 41, "PlayerDamageC2S", [](auto& w, auto& p) {
        w.fixed(p.target_player_id, p.amount, p.source, p.type, p.hit_kind, p.crit);
    });
    add<PlayerAppearanceC2S>(r, serverbound, 42, "PlayerAppearanceC2S", [](auto& w, auto& p) {
        w.bytes(p.appearance, SBG_LOOK_MOST_BYTES);
        w.fixed(p.offer);
    });
    add<ContainerViewC2S>(r, serverbound, 43, "ContainerViewC2S", [](auto& w, auto& p) { w.fixed(p.x, p.y, p.z, p.kind, p.open); });
    add<CraftC2S>(r, serverbound, 46, "CraftC2S", [](auto& w, auto& p) {
        w.text(p.recipe_id, kMaxRecipe);
        w.varint(p.count);
    });

    add<PlayerStateS2C>(r, clientbound, 4, "PlayerStateS2C", [](auto& w, auto& p) {
        w.fixed(p.player_id);
        w.position(p.x, p.y, p.z);
        w.fixed(p.yaw, p.pitch, p.flags, p.gesture);
    });
    add<PlayerHeldItemS2C>(r, clientbound, 5, "PlayerHeldItemS2C", [](auto& w, auto& p) { w.fixed(p.player_id, p.item); });
    add<GiveItemS2C>(r, clientbound, 6, "GiveItemS2C", [](auto& w, auto& p) { w.stack(p.stack); });
    add<PlayerJoinS2C>(r, clientbound, 7, "PlayerJoinS2C", [](auto& w, auto& p) {
        w.fixed(p.player_id);
        w.text(p.username, MAX_NAME);
        w.position(p.x, p.y, p.z);
        w.bytes(p.appearance, SBG_LOOK_MOST_BYTES);
    });
    add<PlayerLeaveS2C>(r, clientbound, 8, "PlayerLeaveS2C", [](auto& w, auto& p) { w.fixed(p.player_id); });
    add<PlayerDataS2C>(r, clientbound, 17, "PlayerDataS2C", [](auto& w, auto& p) { w.bytes(p.json, kMaxPlayerBytes); });
    add<KillCreditS2C>(r, clientbound, 23, "KillCreditS2C", [](auto& w, auto& p) {
        w.fixed(p.entity_type, p.damage_dealt, p.killed, p.xp_reward, p.target_network_id, p.source, p.hit_kind, p.crit, p.saved);
        w.position(p.x, p.y, p.z);
    });
    r.add<InventorySyncS2C>(clientbound, 27, "InventorySyncS2C", encode_sync, decode_sync);
    add<ProgressS2C>(r, clientbound, 28, "ProgressS2C", [](auto& w, auto& p) {
        w.fixed(p.ack_seq, p.level, p.xp, p.remaining_cp, p.remaining_sp, p.remaining_fp, p.remaining_ap);
    });
    add<PlayerPositionS2C>(r, clientbound, 30, "PlayerPositionS2C", [](auto& w, auto& p) {
        w.position(p.x, p.y, p.z);
        w.fixed(p.refused);
    });
    add<PlayerHealthS2C>(r, clientbound, 33, "PlayerHealthS2C", [](auto& w, auto& p) {
        w.fixed(p.player_id, p.health, p.max_health, p.dead, p.cause);
    });
    add<PlayerKnockbackS2C>(r, clientbound, 34, "PlayerKnockbackS2C", [](auto& w, auto& p) { w.fixed(p.vx, p.vy, p.vz); });
    add<StatCreditS2C>(r, clientbound, 37, "StatCreditS2C", [](auto& w, auto& p) { w.fixed(p.stat, p.amount); });
    add<PlayerAppearanceS2C>(r, clientbound, 39, "PlayerAppearanceS2C", [](auto& w, auto& p) {
        w.fixed(p.player_id);
        w.bytes(p.appearance, SBG_LOOK_MOST_BYTES);
    });
    add<PlayerSleepS2C>(r, clientbound, 41, "PlayerSleepS2C", [](auto& w, auto& p) {
        w.fixed(p.player_id, p.sleeping, p.bed_x, p.bed_y, p.bed_z, p.yaw);
    });
    r.add<CraftResultS2C>(clientbound, 44, "CraftResultS2C", encode_result, decode_result);
}

}  // namespace stonebreak::net
