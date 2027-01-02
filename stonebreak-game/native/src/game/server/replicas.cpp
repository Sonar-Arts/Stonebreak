#include "game/server/replicas.hpp"

#include "game/figures/behaviours.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/living/types.hpp"
#include "game/minds/senses.hpp"
#include "game/net/item_stack.hpp"
#include "game/things/thing.hpp"
#include "game/vehicles/boat.hpp"

#include <string_view>

namespace stonebreak::server::replicas {

namespace {

using mason::host::ReplicationSchema;
using Value = ReplicationSchema::Field;
using living::Entity;

constexpr int32_t kHealthSteps = 0xFFFF;
constexpr const char* kUsualLook = "Default";

ReplicationSchema make() {
    ReplicationSchema out;
    for (int32_t type = 0; type < SBG_ENTITY_TYPES; ++type) {
        const sbg_entity_type& t = *living::type_of(type);
        if (t.replicated == 0) continue;
        // So that a copy that strayed by itself falls back into step.
        Value anim = Value::text("").resynced();
        // These name riders, strokes of oars or a count: nearly every value is a new one.
        if (type != SBG_DINGHY && type != SBG_DIRE_VULTURE && type != SBG_LIGHT_ORB) anim = anim.of_few_values();
        if (t.living == 0) {
            out.type(type, {anim});
        } else {
            out.type(type, {anim, Value::text(kUsualLook).of_few_values(), Value::integer(pack_status(1.0f, 0)), Value::integer(SBG_UNAWARE).resynced()});
        }
    }
    return out;
}

// The things' own functions take one that is theirs.
sbg_entity* plain(Entity& e) { return static_cast<sbg_entity*>(&e); }

// What the server knows by itself of how something looks. Nothing: a script's.
std::optional<std::string> own_state(Entity& e) {
    switch (e.s.type) {
        case SBG_BLOCK_DROP:
        case SBG_ITEM_DROP:
        case SBG_ARROW:
        case SBG_CALTROP_CLUSTER: return "";
        case SBG_FIRE_BOLT:
        case SBG_RUNE_BOLT: {
            const sbg_flight_state* const flight = sbg_flight_values(plain(e));
            return flight != nullptr && flight->spent != 0 ? "Impact" : "";
        }
        case SBG_BOBBER: {
            const sbg_bobber_state* const bobber = sbg_bobber_values(plain(e));
            return bobber == nullptr || bobber->floats == 0 ? "cast" : bobber->bites != 0 ? "bite" : "float";
        }
        case SBG_LIGHT_ORB: {
            const sbg_orb_state* const orb = sbg_orb_values(plain(e));
            if (orb == nullptr) return "";
            return orb->out != 0 ? "Shatter" : "Lit:" + std::to_string(orb->relit);
        }
        case SBG_DINGHY: {
            const vehicles::Boat* const boat = vehicles::as_boat(&e);
            return boat == nullptr ? "" : boat->text();
        }
        default: return std::nullopt;
    }
}

// What the rules say of it; nothing without them. Nor when they fail at it, or say more than can be sent: that one looks as if it did nothing, and the
// players go on hearing of all the others.
std::optional<sbg_shown> shown(const Rules& rules, const Entity& e) {
    sbg_shown out{};
    if (rules.h.shown == nullptr || rules.h.shown(rules.h.user, e.who(), &out) != SBG_YES) return std::nullopt;
    const auto fits = [](const char* text, size_t most) { return text == nullptr || std::char_traits<char>::length(text) <= most; };
    if (!fits(out.look, MRP_MAX_TEXT) || !fits(out.state, MRP_MAX_TEXT) || !fits(out.metadata, MRP_MAX_SPAWN)) return std::nullopt;
    return out;
}

std::string_view or_else(const char* text, std::string_view otherwise) { return text == nullptr ? otherwise : std::string_view(text); }

}  // namespace

const ReplicationSchema& schema() {
    static const ReplicationSchema all = make();
    return all;
}

// Players' figures have packets of their own.
bool replicated(const Entity& e) { return e.type().replicated != 0; }

int64_t pack_status(float health, int32_t effects) {
    const int64_t steps = health > 0.0f ? java::round(java::min(1.0f, health) * static_cast<float>(kHealthSteps)) : 0;
    return static_cast<int64_t>(static_cast<uint64_t>(steps) << 32 | static_cast<uint32_t>(effects));
}

void write_state(const Rules& rules, Entity& e, mason::host::ReplicationServer::States& out) {
    const std::optional<std::string> own = own_state(e);
    const bool living = e.type().living != 0;
    const std::optional<sbg_shown> script = own && !living ? std::nullopt : shown(rules, e);
    const char* const at_rest = e.creature() && !e.figure() ? behaviours::clip(e.s.type, SBG_MOB_IDLE) : nullptr;
    out.entity(e.s.network, e.s.type, e.s.x, e.s.y, e.s.z, e.s.yaw)
        .text(own ? std::string_view(*own) : or_else(script ? script->state : nullptr, or_else(at_rest, "")));
    if (!living) return;
    const int32_t awareness = script ? script->awareness : e.senses != nullptr ? e.senses->values().state : int32_t{SBG_UNAWARE};
    out.text(or_else(script ? script->look : nullptr, kUsualLook))
        .integer(pack_status(e.s.max_health > 0.0f ? e.s.health / e.s.max_health : 0.0f, e.effect_bits()))
        .integer(awareness);
}

std::string metadata_for(const Rules& rules, Entity& e) {
    switch (e.s.type) {
        case SBG_BLOCK_DROP:
        case SBG_ITEM_DROP: {
            const std::optional<ItemStack> stack = things::drop_stack(e);
            if (!stack) return "";
            return e.s.type == SBG_BLOCK_DROP ? std::to_string(stack->item) : net::NetItemStack::of(*stack).to_metadata();
        }
        case SBG_BOBBER: return std::to_string(e.s.owner);
        case SBG_LIGHT_ORB: {  // whose it is, and how long it still shines
            const sbg_orb_state* const orb = sbg_orb_values(plain(e));
            return std::to_string(e.s.owner) + ":" + java::to_string(orb == nullptr ? 0.0f : java::max(0.0f, orb->left));
        }
        case SBG_ARROW:
        case SBG_FIRE_BOLT:
        case SBG_CALTROP_CLUSTER:
        case SBG_DINGHY: return "";
        default: break;
    }
    const std::optional<sbg_shown> script = shown(rules, e);
    return std::string(or_else(script ? script->metadata : nullptr, e.s.type == SBG_COW || e.s.type == SBG_SHEEP ? kUsualLook : ""));
}

}  // namespace stonebreak::server::replicas
