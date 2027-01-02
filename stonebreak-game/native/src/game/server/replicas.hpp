// What clients are told of an entity besides where it is: which values its kind has (the schema, the same at both ends), what they are now, and what
// a copy is made from when it appears.
#pragma once

#include "game/living/entity.hpp"
#include "game/server/rules.hpp"

#include "mason/host/replication.hpp"

#include <cstdint>
#include <string>

namespace stonebreak::server::replicas {

enum Field : int32_t {
    ANIM = 0,       // the clip it plays, or what something that does nothing shows: a bolt's burst, who sits in a boat
    VARIANT = 1,    // these three only living ones have: its look,
    STATUS = 2,     // its health and lasting effects (pack_status),
    AWARENESS = 3,  // and how far it has noticed somebody (SBG_UNAWARE ..)
};

// Every kind that is replicated, by its number. A change needs another version of the protocol.
const mason::host::ReplicationSchema& schema();

bool replicated(const living::Entity& e);

// Appends it as it is now.
void write_state(const Rules& rules, living::Entity& e, mason::host::ReplicationServer::States& out);
// "" for a kind that needs nothing.
std::string metadata_for(const Rules& rules, living::Entity& e);

// The part of its health that is left, in steps too small to see, over the 32 bits of its effects. No number counts as 0.
int64_t pack_status(float health_fraction, int32_t effects);

}  // namespace stonebreak::server::replicas
