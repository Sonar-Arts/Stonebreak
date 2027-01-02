// Sends the land to the players, cube by cube, and keeps what they have of it up to date.
//
// A client asks for the cubes it wants. A cube goes out when the server has it and it has settled: its column is complete, or it has been there for a
// while. One that is known to be air is answered by its column's record alone. That record goes ahead of the first cube a client gets of a column,
// and again when it is another one: without it a client takes everything above the cubes it has for air.
//
// Changes of single blocks are told by the block handler. A cube that changed in any other way is sent again; that is seen when the world says so, by
// a slow walk over what each player holds, and by checksums the client sends from time to time.
//
// How much goes out follows from what the client says it can take and from what it has not confirmed yet.
#pragma once

#include "game/net/world.hpp"
#include "game/server/context.hpp"
#include "game/server/cube_view.hpp"
#include "game/world/positions.hpp"
#include "game/world/world.hpp"

#include <cstdint>
#include <optional>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace stonebreak::server {

class CubeHandler {
public:
    static constexpr int32_t SETTLE_TICKS = 10;
    static constexpr int32_t REQUEST_TTL_TICKS = 200;       // the client asks again every few seconds
    static constexpr int32_t RESEND_GUARD_TICKS = 200;      // asked for this soon after it was sent: the two crossed
    static constexpr int32_t COLUMN_REFRESH_TICKS = 40;     // a client may have let go of a record
    static constexpr int32_t AUDIT_GRACE_TICKS = 240;       // after an edit, whose packets may be on their way
    static constexpr int32_t SENT_AUDIT_GRACE_TICKS = 40;
    static constexpr int32_t MAX_REQUEST_SCAN = 1024;       // per player and tick
    static constexpr int32_t SWEEP_PER_TICK = 64;
    static constexpr int32_t BATCH_RAW_BYTES = 256 * 1024;
    static constexpr int32_t BATCH_MAX_CUBES = 512;
    static constexpr int64_t STREAM_BUDGET_NANOS = 8'000'000;  // per tick, for all players together
    static constexpr size_t ENCODE_CACHE = 2048;
    static constexpr float LOCAL_DEFAULT_RATE = 256, REMOTE_DEFAULT_RATE = 32;  // cubes per tick until the client says
    static constexpr float LOCAL_MAX_RATE = 4096, REMOTE_MAX_RATE = 512, MIN_RATE = 1;
    static constexpr int32_t LOCAL_WINDOW_CUBES = 16384, REMOTE_WINDOW_CUBES = 2048;  // not confirmed yet, at most
    static constexpr int64_t LOCAL_WINDOW_BYTES = int64_t{256} << 20, REMOTE_WINDOW_BYTES = int64_t{8} << 20;
    static constexpr int32_t ACK_WATCHDOG_TICKS = 100;
    static constexpr int32_t COLUMN_FORGET_MARGIN = 4;      // cubes beyond a player's view

    explicit CubeHandler(Context& ctx) : ctx_(ctx) {}

    void on_session_start();
    void cube(int32_t what, const CubePos& at);  // the level's news of cubes and columns, all of it

    // ---- From a client.
    void handle_cube_requests(Player& player, const std::vector<CubePos>& cubes);
    void handle_cubes_unloaded(Player& player, const std::vector<CubePos>& cubes);
    void handle_cube_ack(Player& player, int32_t cubes, int32_t kib, float desired_per_tick);
    void handle_cube_hashes(Player& player, const std::vector<CubePos>& cubes, const std::vector<int32_t>& hashes);

    // ---- From the block handler.
    void on_replicated_edit(const Pos& at);     // the players hear of this change by itself, in this tick
    void after_deltas_flushed();                // ... and now they have
    void mark_cube_modified(const Pos& at);     // nobody will hear of it by itself: the cube goes out again
    // Every name of a state the player has not been told. Before anything that may carry one.
    void sync_state_names(Player& player);

    void tick();
    void on_tick_ended(int64_t tick_nanos);     // a whole tick of the server, for the log of who joined
    void update_stream_centers();               // where land is loaded: around each player, as far as he sees

    static bool in_range(const Player& player, const CubePos& c);
    static cv_center center_for(const Player& player);
    std::optional<int32_t> hash_of(const CubePos& c);  // of what a client would be sent

    void set_revision_sweep(bool on) { revision_sweep_ = on; }  // for tests

private:
    struct ColumnEntry {
        net::SharedBytes bytes;
        int32_t version;
    };
    struct Encoded {
        int64_t revision;
        net::SharedBytes bytes;
    };
    struct Hash {
        int64_t revision;
        int32_t hash;
    };
    struct Batch {
        Player& player;
        net::CubeDataS2C packet;
        int32_t bytes = 0;
    };

    void stream_tick();
    void refresh_dirty_columns();
    void check_changed();
    void sweep(PlayerCubeView& v);
    void serve(Player& player, PlayerCubeView& v, int64_t deadline);
    void serve(Batch& batch, PlayerCubeView& v, int64_t deadline);
    bool ensure_column(Batch& batch, PlayerCubeView& v, const CubePos& column, bool refresh, bool force = false);
    void add_cube(Batch& batch, PlayerCubeView& v, const Cube& cube);
    void flush(Batch& batch) const;
    bool settled(const CubePos& c) const;
    bool known_air(const CubePos& c) const;
    bool can_send(const Player& player, const PlayerCubeView& v) const;
    void refill_quota(const Player& player, PlayerCubeView& v) const;
    void forget_far_columns(const Player& player, PlayerCubeView& v) const;
    void prune_column_cache();
    void hold_revision(const CubePos& c);
    int64_t revision(const CubePos& c) const { return cv_cube_revision(ctx_.world().voxels(), c.x, c.y, c.z); }

    Context& ctx_;
    int32_t tick_ = 0;
    bool ticked_ = false;  // before the first tick nobody holds anything
    bool revision_sweep_ = true;

    std::unordered_map<CubePos, int32_t, PositionHash> installed_tick_;
    LinkedSet<CubePos> changed_;  // in this tick
    LinkedSet<CubePos> edited_;   // in this tick, and told by themselves
    std::unordered_map<CubePos, int32_t, PositionHash> last_edit_tick_;

    std::unordered_map<CubePos, ColumnEntry, PositionHash> columns_;  // records somebody has
    LinkedSet<CubePos> dirty_columns_;
    int32_t column_version_ = 0;

    LinkedMap<CubePos, Encoded> encoded_;  // the one that was used last is at the end
    std::unordered_map<CubePos, Hash, PositionHash> hashes_;

    std::vector<cv_center> centers_;
    int64_t last_step_nanos_ = 0;
};

}  // namespace stonebreak::server
