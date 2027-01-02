#include "game/net/entity.hpp"

#include "game/net/protocol.hpp"
#include "game/net/wire.hpp"
#include "stonebreak/saves.h"

namespace stonebreak::net {

namespace {

// All of a cast but its runes.
template <class Wire, class Cast>
void cast_layout(Wire& w, Cast& p) {
    w.fixed(p.cast_id);
    w.position(p.x, p.y, p.z);
    w.fixed(p.dx, p.dy, p.dz, p.damage_mult, p.overloaded);
}

void encode_cast(PacketBuffer& out, const RuneCastC2S& p) {
    Writer w(out);
    cast_layout(w, p);
    w.varint(static_cast<int32_t>(p.runes.size()));
    for (const int32_t rune : p.runes) w.byte(rune);
}

RuneCastC2S decode_cast(PacketBuffer& in) {
    RuneCastC2S p;
    Reader r(in);
    cast_layout(r, p);
    const int32_t count = read_count(in, RuneCastC2S::MAX_RUNES, "rune");
    for (int32_t i = 0; i < count; i++) {
        const int32_t rune = in.read_u8();
        if (rune >= SBG_RUNES) throw PacketError("Unknown rune: " + std::to_string(rune));
        p.runes.push_back(rune);
    }
    return p;
}

}  // namespace

void add_entity_packets(PacketRegistry& r) {
    using enum PacketDirection;
    add<EntityDamageC2S>(r, serverbound, 9, "EntityDamageC2S", [](auto& w, auto& p) {
        w.fixed(p.target_network_id, p.amount, p.source, p.type, p.hit_kind, p.crit);
    });
    add<ProjectileSpawnC2S>(r, serverbound, 14, "ProjectileSpawnC2S", [](auto& w, auto& p) {
        w.fixed(p.kind);
        w.position(p.x, p.y, p.z);
        w.fixed(p.vx, p.vy, p.vz);
        w.list(p.params, ProjectileSpawnC2S::MAX_PARAMS, "projectile param");
        w.varint(p.seq);
    });
    add<EntityResyncC2S>(r, serverbound, 17, "EntityResyncC2S", [](auto&, auto&) {});
    add<EntityShearC2S>(r, serverbound, 21, "EntityShearC2S", [](auto& w, auto& p) { w.fixed(p.target_network_id); });
    add<EntityKnockbackC2S>(r, serverbound, 34, "EntityKnockbackC2S", [](auto& w, auto& p) {
        w.fixed(p.target_network_id, p.dir_x, p.dir_z, p.horizontal, p.vertical);
    });
    add<EntityStatusEffectC2S>(r, serverbound, 35, "EntityStatusEffectC2S", [](auto& w, auto& p) {
        w.fixed(p.target_network_id, p.effect_id, p.duration, p.magnitude);
    });
    add<DecoyCastC2S>(r, serverbound, 37, "DecoyCastC2S", [](auto&, auto&) {});
    r.add<RuneCastC2S>(serverbound, 44, "RuneCastC2S", encode_cast, decode_cast);
    add<RuneHoldC2S>(r, serverbound, 45, "RuneHoldC2S", [](auto& w, auto& p) { w.fixed(p.cast_id, p.holding); });

    add<RuneArcS2C>(r, clientbound, 42, "RuneArcS2C", [](auto& w, auto& p) {
        w.position(p.from_x, p.from_y, p.from_z);
        w.position(p.to_x, p.to_y, p.to_z);
    });
    r.add<ReplicationPacket>(clientbound, 43, "ReplicationPacket", ReplicationPacket::encode, ReplicationPacket::decode);
}

}  // namespace stonebreak::net
