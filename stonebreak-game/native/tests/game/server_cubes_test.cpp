// The land as the server sends it: what goes out when, how much at once, and how what a client has is kept up to date.
#include "server_fakes.hpp"

#include "game/server/cube_view.hpp"
#include "game/server/cubes.hpp"
#include "game/world/cube_records.hpp"

#include <cstring>

using namespace stonebreak;
using server::CubeHandler;
using server::Player;
using server::PlayerCubeView;

namespace {

// A server whose cubes are sent, and who hears of them.
struct Land : fakes::Listener {
    explicit Land(const fakes::Game& game) : server(game), cubes(server.ctx) {
        server.ctx.parts.cubes = &cubes;
        server.level.listener = this;
    }
    void cube(int32_t what, const CubePos& at) override { cubes.cube(what, at); }
    void ticks(int32_t n) {
        for (int32_t i = 0; i < n; i++) cubes.tick();
    }
    World& world() { return server.level.world(); }

    fakes::Server server;
    CubeHandler cubes;
};

struct Got {
    std::vector<CubePos> columns, cubes;
};
Got got(fakes::Client& c) {
    Got g;
    for (const auto& p : c.take<net::CubeDataS2C>()) {
        for (const auto& column : p.columns) g.columns.push_back({column.x, 0, column.z});
        for (const auto& cube : p.cubes) g.cubes.push_back(cube.at);
    }
    return g;
}

using Cubes = std::vector<CubePos>;
const CubePos HERE{0, 1, 0};
const Cubes JUST_HERE{HERE}, COLUMN_HERE{{0, 0, 0}};

// ---- Somebody elsewhere, without a connection: bookkeeping alone ------------------------------------------------------------------------------------

void acks_open_the_window_and_set_the_rate(Land& l) {
    Player p(l.server.ctx, nullptr, 1);
    PlayerCubeView& v = p.cube_view();
    for (int32_t i = 0; i < 10; i++) v.mark_sent({i, 2, 0}, 1, 0, 4096);
    CHECK(v.in_flight_cubes() == 10 && v.in_flight_bytes() == 40960 && std::isnan(v.rate()));
    l.cubes.handle_cube_ack(p, 4, 16, 12);
    CHECK(v.in_flight_cubes() == 6 && v.in_flight_bytes() == 40960 - 16 * 1024 && v.rate() == 12);
    l.cubes.handle_cube_ack(p, 50, 1000, 100'000);
    CHECK(v.in_flight_cubes() == 0 && v.in_flight_bytes() == 0);
    CHECK(v.rate() == CubeHandler::REMOTE_MAX_RATE);
    l.cubes.handle_cube_ack(p, 0, 0, -3);
    CHECK(v.rate() == CubeHandler::MIN_RATE);
}

void a_lost_ack_opens_it_after_a_while(Land& l) {
    Player p(l.server.ctx, nullptr, 1);
    PlayerCubeView& v = p.cube_view();
    v.mark_sent({0, 2, 0}, 1, 0, 100);
    bool early = false;
    for (int32_t i = 1; i < 100; i++) early = v.ack_overdue(100) || early;
    CHECK(!early);
    CHECK(v.ack_overdue(100) && v.in_flight_cubes() == 0 && v.in_flight_bytes() == 0);
}

void requests_outside_the_view_are_ignored(Land& l) {
    Player p(l.server.ctx, nullptr, 1);
    p.update_state(8, 64, 8, 0, 0);
    p.set_view_distance_chunks(8);  // 4 cubes, and 3 more
    l.cubes.handle_cube_requests(p, {{0, 2, 0}, {6, -12, 0}, {0, 20, 0}, {0, -13, 0}, {40, 2, 0}, {int64_t{1} << 40, 2, 0}});
    const auto& asked = p.cube_view().requested;
    CHECK(asked.size() == 2 && asked.has({0, 2, 0}) && asked.has({6, -12, 0}));
    CHECK(CubeHandler::in_range(p, {7, 0, 0}) && !CubeHandler::in_range(p, {7, 0, 1}) && !CubeHandler::in_range(p, {8, 0, 0}));
    p.update_state(-0.5, 64, 8, 0, 0);  // in cube -1
    CHECK(CubeHandler::in_range(p, {-8, 0, 0}) && !CubeHandler::in_range(p, {7, 0, 0}));
}

void asked_again_for_a_held_cube(Land& l) {
    Player p(l.server.ctx, nullptr, 1);
    p.update_state(8, 64, 8, 0, 0);
    PlayerCubeView& v = p.cube_view();
    const CubePos c{0, 2, 0};
    v.mark_sent(c, 1, 0, 100);
    l.cubes.handle_cube_requests(p, {c});
    CHECK(v.holds(c) && v.requested.empty());  // the two crossed
    v.forget(c);
    v.mark_sent(c, 1, -CubeHandler::RESEND_GUARD_TICKS, 100);
    l.cubes.handle_cube_requests(p, {c});
    CHECK(!v.holds(c) && v.requested.has(c) && !v.holds_in_column(0, 0));
}

void unloads_forget_cubes(Land& l) {
    Player p(l.server.ctx, nullptr, 1);
    PlayerCubeView& v = p.cube_view();
    v.mark_sent({0, 2, 0}, 1, 0, 100);
    v.mark_sent({0, 3, 0}, 1, 0, 100);
    v.add_request({1, 2, 0}, 0);
    v.queue_resend({0, 2, 0});
    l.cubes.handle_cubes_unloaded(p, {{0, 2, 0}, {1, 2, 0}});
    CHECK(!v.holds({0, 2, 0}) && v.requested.empty() && !v.poll_resend());
    CHECK(v.holds_in_column(0, 0));
    l.cubes.handle_cubes_unloaded(p, {{0, 3, 0}});
    CHECK(!v.holds_in_column(0, 0));
}

void a_flood_of_requests(Land& l) {
    Player p(l.server.ctx, nullptr, 1);
    p.update_state(8, 64, 8, 0, 0);
    p.set_view_distance_chunks(24);
    Cubes all;
    for (int64_t x = -12; x <= 12; x++) {
        for (int64_t y = -12; y < 20; y++) {
            for (int64_t z = -12; z <= 12; z++) all.push_back({x, y, z});
        }
    }
    l.cubes.handle_cube_requests(p, all);
    CHECK(p.cube_view().requested.size() == PlayerCubeView::MAX_REQUESTED);
    PlayerCubeView& v = p.cube_view();
    while (!v.requested.empty()) v.forget(v.requested.begin()->first);
    l.cubes.handle_cube_requests(p, all);  // the budget is spent
    CHECK(v.requested.empty());
}

// ---- What is sent -----------------------------------------------------------------------------------------------------------------------------------

void a_cube_goes_out_once_it_has_settled(const fakes::Game& game) {
    Land l(game);
    fakes::Client& ann = l.server.join(7, {0.5, 64, 0.5});
    l.cubes.handle_cube_requests(*ann.player, {HERE});
    l.ticks(3);
    CHECK(got(ann).cubes.empty());  // it is not there yet
    l.server.level.columns_ready = false;
    l.server.level.load(HERE, game.content().blocks.STONE);
    l.ticks(CubeHandler::SETTLE_TICKS - 1);
    CHECK(got(ann).cubes.empty());
    l.ticks(1);
    const auto packets = ann.take();
    CHECK(packets.size() == 1);
    const auto* data = packets.empty() ? nullptr : packets[0].as<net::CubeDataS2C>();
    CHECK(data != nullptr && data->columns.size() == 1 && data->cubes.size() == 1);
    if (data != nullptr && data->cubes.size() == 1) {
        CHECK(data->cubes[0].at == HERE && *data->cubes[0].bytes == *encode_cube(l.world().voxels(), HERE));
        CHECK(*data->columns[0].bytes == *encode_column(l.world().voxels(), 0, 0));
    }
    PlayerCubeView& v = ann.player->cube_view();
    CHECK(v.holds(HERE) && v.requested.empty() && v.in_flight_cubes() == 1);
    l.ticks(50);
    CHECK(got(ann).cubes.empty());

    // The next one comes at once where the column is complete, and without the record it has.
    l.server.level.columns_ready = true;
    l.server.level.load({0, 0, 0}, game.content().blocks.STONE);
    l.cubes.handle_cube_requests(*ann.player, {{0, 0, 0}});
    l.ticks(1);
    const Got second = got(ann);
    CHECK(second.cubes == (Cubes{{0, 0, 0}}));
}

void names_go_ahead_of_everything(const fakes::Game& game) {
    Land l(game);
    fakes::Client& ann = l.server.join(7, {0.5, 64, 0.5});
    l.server.level.load(HERE);
    l.cubes.handle_cube_requests(*ann.player, {HERE});
    l.ticks(1);
    auto packets = ann.take();
    CHECK(packets.size() == 2);
    const auto* names = packets.empty() ? nullptr : packets[0].as<net::BlockStateNamesS2C>();
    CHECK(names != nullptr && names->first_id == 1 && static_cast<int32_t>(names->names.size()) == l.world().states().count());
    const int32_t before = l.world().states().count();
    for (int32_t i = 0; i < net::BlockStateNamesS2C::MAX_NAMES + 5; i++) l.world().states().number("test:" + std::to_string(i));
    l.ticks(1);
    const auto more = ann.take<net::BlockStateNamesS2C>();
    CHECK(more.size() == 2);
    if (more.size() == 2) {
        CHECK(more[0].first_id == before + 1 && more[0].names.front() == "test:0" && more[0].names.size() == 1024);
        CHECK(more[1].first_id == before + 1025 && more[1].names.size() == 5 && more[1].names.back() == "test:1028");
    }
    l.ticks(1);
    CHECK(ann.take().empty());
}

void known_air_is_answered_by_the_record(const fakes::Game& game) {
    Land l(game);
    fakes::Client& ann = l.server.join(7, {0.5, 64, 0.5});
    l.server.level.load({0, 0, 0}, game.content().blocks.STONE);
    const CubePos sky{0, 19, 0};
    l.cubes.handle_cube_requests(*ann.player, {sky, {1, 19, 0}});
    l.ticks(1);
    Got g = got(ann);
    CHECK(g.columns == COLUMN_HERE && g.cubes.empty());
    CHECK(ann.player->cube_view().requested.size() == 1);  // nothing is known of the other column
    // It has the record, so it gets it again only after a while: it may have let go of it.
    l.cubes.handle_cube_requests(*ann.player, {sky});
    l.ticks(1);
    CHECK(got(ann).columns.empty());
    l.ticks(CubeHandler::COLUMN_REFRESH_TICKS);
    l.cubes.handle_cube_requests(*ann.player, {sky});
    l.ticks(1);
    CHECK(got(ann).columns == COLUMN_HERE);
    l.ticks(CubeHandler::REQUEST_TTL_TICKS);
    CHECK(ann.player->cube_view().requested.empty());
}

// Two players who both have a cube with land below its top.
struct Holding : Land {
    explicit Holding(const fakes::Game& game) : Land(game), ann(server.join(7, {0.5, 64, 0.5})), ben(server.join(9, {20.5, 64, 0.5})) {
        server.level.load({0, 0, 0}, game.content().blocks.STONE);
        server.level.load(HERE);
        world().set({1, 40, 1}, game.content().blocks.STONE);
        for (fakes::Client* c : {&ann, &ben}) cubes.handle_cube_requests(*c->player, {HERE, {0, 0, 0}});
        ticks(1);
        got(ann), got(ben);
    }
    fakes::Client& ann;
    fakes::Client& ben;
};

void changes_reach_those_who_have_the_cube(const fakes::Game& game) {
    Holding l(game);
    const int32_t stone = game.content().blocks.STONE;
    CHECK(l.ann.player->cube_view().sent.size() == 2);

    // Told by itself: the cube stays.
    l.cubes.on_replicated_edit({2, 40, 2});
    l.world().set({2, 40, 2}, stone);
    l.cubes.cube(SBG_CUBE_CHANGED, HERE);
    l.cubes.after_deltas_flushed();
    l.ticks(3);
    CHECK(got(l.ann).cubes.empty());

    // Not told: it goes out again, to both, as soon as the world says so.
    l.cubes.set_revision_sweep(false);
    l.world().set_raw({3, 40, 3}, stone);
    l.ticks(3);
    CHECK(got(l.ann).cubes.empty());
    l.cubes.cube(SBG_CUBE_CHANGED, HERE);
    l.ticks(1);
    CHECK(got(l.ann).cubes == JUST_HERE && got(l.ben).cubes == JUST_HERE);
    l.ticks(3);
    CHECK(got(l.ann).cubes.empty());

    // The world says nothing: the sweep finds it.
    l.cubes.set_revision_sweep(true);
    l.world().set_raw({4, 40, 4}, stone);
    l.ticks(2);
    CHECK(got(l.ann).cubes == JUST_HERE && got(l.ben).cubes == JUST_HERE);

    l.cubes.mark_cube_modified({5, 40, 5});
    l.ticks(1);
    CHECK(got(l.ben).cubes == JUST_HERE);

    // Higher land is another record, for whoever has the old one.
    got(l.ann);
    l.cubes.on_replicated_edit({2, 50, 2});
    l.world().set({2, 50, 2}, stone);
    l.cubes.after_deltas_flushed();
    l.ticks(1);
    const Got g = got(l.ann);
    CHECK(g.columns == COLUMN_HERE && g.cubes.empty());

    // It went and came back, with another revision: that is no news to who has it.
    l.world().set_raw({6, 40, 6}, stone);
    l.world().reload(HERE);
    l.ticks(3);
    CHECK(got(l.ann).cubes.empty());
}

void the_record_comes_back_with_the_first_cube(const fakes::Game& game) {
    Holding l(game);
    l.cubes.handle_cubes_unloaded(*l.ann.player, {{0, 0, 0}});
    l.cubes.handle_cube_requests(*l.ann.player, {{0, 0, 0}});
    l.ticks(1);
    Got g = got(l.ann);
    CHECK(g.columns.empty() && g.cubes == (Cubes{{0, 0, 0}}));  // it still has the other cube, and so the record
    l.cubes.handle_cubes_unloaded(*l.ann.player, {{0, 0, 0}, HERE});
    l.cubes.handle_cube_requests(*l.ann.player, {{0, 0, 0}, HERE});
    l.ticks(1);
    g = got(l.ann);
    CHECK(g.columns == COLUMN_HERE && g.cubes == (Cubes{{0, 0, 0}, HERE}));
}

void checksums_find_what_went_wrong(const fakes::Game& game) {
    Holding l(game);
    Player& ann = *l.ann.player;
    const auto right = static_cast<int32_t>(crc32c(*encode_cube(l.world().voxels(), HERE)));
    const uint8_t digits[] = {'1', '2', '3', '4', '5', '6', '7', '8', '9'};
    CHECK(crc32c(digits) == 0xE3069283u);
    l.cubes.handle_cube_hashes(ann, {HERE}, {right + 1});
    l.ticks(1);
    CHECK(got(l.ann).cubes.empty());  // it was sent just now
    l.ticks(CubeHandler::SENT_AUDIT_GRACE_TICKS);
    l.cubes.handle_cube_hashes(ann, {HERE, {5, 5, 5}}, {right, 0});
    l.ticks(1);
    CHECK(got(l.ann).cubes.empty());
    l.cubes.handle_cube_hashes(ann, {HERE}, {right + 1});
    l.ticks(1);
    CHECK(got(l.ann).cubes == JUST_HERE);

    l.ticks(CubeHandler::SENT_AUDIT_GRACE_TICKS);
    l.cubes.on_replicated_edit({2, 40, 2});
    l.cubes.after_deltas_flushed();
    l.cubes.handle_cube_hashes(ann, {HERE}, {right + 1});
    CHECK(ann.cube_view().resend.empty());  // the edit may be on its way
    l.ticks(CubeHandler::AUDIT_GRACE_TICKS);
    l.cubes.handle_cube_hashes(ann, {HERE}, {right + 1});
    CHECK(ann.cube_view().resend.size() == 1);

    while (ann.allow_resync()) {}
    ann.cube_view().poll_resend();
    l.cubes.handle_cube_hashes(ann, {HERE}, {right + 1});
    CHECK(ann.cube_view().resend.empty());
}

void no_faster_than_the_client_says(const fakes::Game& game) {
    Land l(game);
    fakes::Client& ann = l.server.join(7, {0.5, 64, 0.5});
    ann.player->set_view_distance_chunks(8);
    Cubes all;
    for (int64_t x = -3; x <= 3; x++) {
        for (int64_t y = 0; y < 8; y++) {
            for (int64_t z = -3; z <= 3; z++) all.push_back({x, y, z});
        }
    }
    for (const CubePos& c : all) l.server.level.load(c);
    l.cubes.handle_cube_requests(*ann.player, all);
    l.cubes.handle_cube_ack(*ann.player, 0, 0, 20);
    l.ticks(1);
    Got g = got(ann);
    CHECK(g.cubes == Cubes(all.begin(), all.begin() + 20));
    l.cubes.handle_cube_ack(*ann.player, 20, 1, 2.5f);
    l.ticks(2);
    CHECK(got(ann).cubes.size() == 4);  // what is left of the half does not add up
    l.cubes.handle_cube_ack(*ann.player, 4, 1, 1000);
    l.ticks(1);
    CHECK(got(ann).cubes.size() == all.size() - 24);
}

void what_blocks_hold_goes_with_them(const fakes::Game& game) {
    Holding l(game);
    const std::string chest = "chest:grid=I:1001:3";
    l.world().set({1, 33, 2}, game.content().blocks.CHEST);
    l.world().set_raw_state({1, 33, 2}, TextView(chest));
    l.cubes.mark_cube_modified({1, 33, 2});
    l.ticks(1);
    const auto packets = l.ann.take<net::CubeDataS2C>();
    CHECK(packets.size() == 1 && packets[0].cubes.size() == 1 && packets[0].cubes[0].states.size() == 1);
    if (packets.size() == 1 && packets[0].cubes.size() == 1 && packets[0].cubes[0].states.size() == 1) {
        CHECK(packets[0].cubes[0].states[0].cell == Pos({1, 33, 2}).cell() && packets[0].cubes[0].states[0].value == chest);
    }
}

void land_is_loaded_around_players(const fakes::Game& game) {
    struct Centers : fakes::Level {
        using Level::Level;
        void set_centers(std::vector<cv_center> c) override { said.push_back(std::move(c)); }
        std::vector<std::vector<cv_center>> said;
    } level(game);
    fakes::Server server(game);
    server.ctx.set_level(&level);
    CubeHandler cubes(server.ctx);
    cubes.update_stream_centers();
    CHECK(level.said.empty());  // nobody has been anywhere: the level loads what it likes
    fakes::Client& ann = server.join(7, {100.9, 64, 0});
    ann.player->set_view_distance_chunks(12);
    ann.player->set_vertical_view_blocks(64);
    cubes.update_stream_centers();
    CHECK(level.said.size() == 1 && level.said[0].size() == 1);
    const cv_center c = level.said.back()[0];
    CHECK(c.x == 100 && c.radius_h == 192 && c.radius_v == 64 && c.band_below == 16 && c.band_above == 8);
    ann.player->update_state(100.1, 64.5, 0.5, 90, 0);
    cubes.update_stream_centers();
    CHECK(level.said.size() == 1);  // the same block
    server.ctx.remove(*ann.player);
    cubes.update_stream_centers();
    CHECK(level.said.size() == 2 && level.said[1].empty());
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 3) return 2;
    const fakes::Game game(argv[1], argv[2]);
    {
        Land l(game);
        acks_open_the_window_and_set_the_rate(l);
        a_lost_ack_opens_it_after_a_while(l);
        requests_outside_the_view_are_ignored(l);
        asked_again_for_a_held_cube(l);
        unloads_forget_cubes(l);
        a_flood_of_requests(l);
    }
    a_cube_goes_out_once_it_has_settled(game);
    names_go_ahead_of_everything(game);
    known_air_is_answered_by_the_record(game);
    changes_reach_those_who_have_the_cube(game);
    the_record_comes_back_with_the_first_cube(game);
    checksums_find_what_went_wrong(game);
    no_faster_than_the_client_says(game);
    what_blocks_hold_goes_with_them(game);
    land_is_loaded_around_players(game);
    return report();
}
