// Figures in a native game: files, what a reload does to who uses them, and that everything a body is made of stays as long as the body.
//   game_figures_test <the engine's library> <the game's resources>
#include "check.hpp"

#include "game/content.hpp"
#include "game/figures/behaviours.hpp"
#include "game/figures/first_person.hpp"
#include "game/figures/handles.hpp"
#include "stonebreak/living.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <map>
#include <memory>
#include <thread>
#include <vector>

using namespace stonebreak;
namespace fs = std::filesystem;

namespace {

constexpr const char* kCow = "/sbe/Mobs/SB_Cow.sbe";
constexpr const char* kGoblin = "/sbe/Mobs/SB_Goblin.sbe";
constexpr const char* kHat = "/sbe/Clothing/SB_PirateHat.sbe";
constexpr const char* kEarring = "/sbe/Clothing/SB_GoldEarring.sbe";

std::string bytes_of(const fs::path& file) {
    std::ifstream in(file, std::ios::binary);
    return {std::istreambuf_iterator<char>(in), {}};
}

void write(const fs::path& file, std::string_view bytes) {
    std::ofstream(file, std::ios::binary | std::ios::trunc).write(bytes.data(), static_cast<std::streamsize>(bytes.size()));
}

struct Pose {
    explicit Pose(int32_t joints) : skin(static_cast<size_t>(joints) * 16), world(skin.size()) {}
    bool sound() const {
        for (const auto* all : {&skin, &world}) {
            for (const float v : *all) {
                if (!std::isfinite(v)) return false;
            }
        }
        return true;
    }
    std::vector<float> skin, world;
};

// A game's assets over a folder of its own, which the test changes.
struct Game {
    explicit Game(const fs::path& resources)
        : folder(fs::temp_directory_path() / ("sbg-figures-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()))) {
        for (const char* file : {kCow, kGoblin, kHat, kEarring, SBG_PLAYER_FIGURE, "/animgraphs/SB_Player.omanimgraph"}) {
            fs::create_directories((folder / (file + 1)).parent_path());
            fs::copy_file(resources / (file + 1), folder / (file + 1));
        }
        fs::create_directories(folder / "sbe/Vehicles");
        assets = std::make_unique<mason::host::Assets>(mason::host::folders({folder}), 2, [](const std::string&) {});
        content = std::make_unique<Content>(*assets);
        figures = std::make_unique<Figures>(*assets, *content);
    }
    ~Game() {
        figures.reset();
        content.reset();
        assets.reset();
        fs::remove_all(folder);
    }
    fs::path at(const char* path) const { return folder / (path + 1); }
    // A changed file, until everything of it has landed, or has failed to.
    void reload(const char* path) {
        assets->changed(path);
        int32_t quiet = 0;
        for (int i = 0; i < 10000 && quiet < 20; i++) {
            assets->update();
            quiet = assets->stats().loading > 0 ? 0 : quiet + 1;
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
    }

    fs::path folder;
    std::unique_ptr<mason::host::Assets> assets;
    std::unique_ptr<Content> content;
    std::unique_ptr<Figures> figures;
};

void files(Game& game) {
    Figures& f = *game.figures;
    CHECK(f.of("stonebreak:cow") == nullptr);  // nobody took the catalog yet
    const auto cow = f.at(kCow);
    CHECK(std::string(cow->id) == "stonebreak:cow" && cow->has_character == 0 && cow->is_asset() && f.at(kCow) == cow);
    CHECK(cow->look("ANGUS") == cow->look("Angus") && cow->look("Angus") != cow->look() && cow->look("no such look") == cow->look());
    CHECK(cow->clip("Walking") && !cow->clip("walking") && cow->clip("Walking")->loops());
    CHECK(throws<Error>([&] { (void)cow->character(); }));
    CHECK(throws<mason::host::Error>([&] { f.at("/sbe/Mobs/SB_Nobody.sbe"); }));

    const int32_t version = f.version();
    CHECK(f.take() == 3 && f.version() != version && f.of("stonebreak:cow") == cow && f.of("stonebreak:nobody") == nullptr);

    const sbg_measures m = f.player()->character().measures();
    CHECK(std::abs(m.eyes - 1.628f) < 1e-3f && m.eyes < m.height && m.hips < m.eyes && m.width > 0);

    const std::string sbe = bytes_of(game.at(kHat));
    CHECK(throws<Error>([&] { Figure::read(sbe, "hat.txt"); }));
    CHECK(throws<Error>([&] { Figure::read(std::string_view(sbe).substr(0, sbe.size() / 2), "hat.sbe"); }));
    CHECK(throws<Error>([&] { Figure::read("", "hat.sbe"); }));
    CHECK(throws<Error>([&] { Figure::read("no model", "hat.omo"); }));
    std::string damaged = sbe;  // a container whose checksums are wrong is refused
    for (size_t i = damaged.size() / 3; i < damaged.size() / 3 + 64; i++) damaged[i] = static_cast<char>(damaged[i] ^ 0x5a);
    CHECK(throws<Error>([&] { Figure::read(damaged, "hat.sbe"); }));
}

// Bodies go on with what they were made of, after everybody else let go of it.
void lifetimes(Game& game) {
    std::weak_ptr<const Figure> cow_gone;
    {
        auto cow = Figure::read(bytes_of(game.at(kCow)), "cow.sbe");
        cow_gone = cow;
        ClipBody body(cow, "Angus", 0.2f);
        Pose pose(cow->look("Angus")->joints());
        cow.reset();
        CHECK(!cow_gone.expired());
        for (int i = 0; i < 20; i++) body.update(0.05f, i < 10 ? "Idle" : "Walking", static_cast<float>(i) * 0.05f, pose.skin.data(), pose.world.data());
        body.update(0.05f, std::nullopt, 0, pose.skin.data(), pose.world.data());
        CHECK(pose.sound());
    }
    CHECK(cow_gone.expired());

    std::unique_ptr<MobBody> goblin;
    std::unique_ptr<PlayerBody> player;
    std::unique_ptr<FirstPerson> eyes;
    {
        Figures& f = *game.figures;
        goblin = std::make_unique<MobBody>(f.mob_graph(Figure::read(bytes_of(game.at(kGoblin)), "goblin.sbe"), SBG_GOBLIN, {"stonebreak:Player", 1.0f, 2.5f, 0}));
        player = std::make_unique<PlayerBody>(f.player_graph(), false);
        eyes = std::make_unique<FirstPerson>(f.player_graph());
        CHECK(throws<Error>([&] { f.mob_graph(f.at(kCow), SBG_COW, {nullptr, 1, 2, 0}); }));
        CHECK(throws<Error>([&] { f.mob_graph(f.at(kGoblin), SBG_GOBLIN, {"stonebreak:nobody", 1, 2, 0}); }));
        f.forget();
    }
    Pose small(goblin->graph().joints()), big(player->graph().joints()), drawn(player->graph().joints());
    sbg_pose_inputs in{};
    in.grounded = in.attacking = 1;
    in.gait_rate = in.first_person = 1;
    in.speed = 4;
    int32_t steps = 0;
    for (int i = 0; i < 240; i++) {
        in.gesture = i < 120 ? SBG_GESTURE_GUST : 999;  // a number of a newer game is no gesture
        goblin->update({1 / 60.0f, 2.0f, 1.4f, 0.75f, i / 60, 0}, small.skin.data(), small.world.data());
        const int32_t did = player->update(1 / 60.0f, in, 2, big.skin.data(), big.world.data());
        CHECK((did != 0) == (i == 0 || i % 2 == 0));
        steps += (did & SBG_BODY_STEPPED) != 0 ? 1 : 0;
    }
    const float camera[] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, -5, -60, 7, 1};
    const float lens[] = {1, 0, 0, 0, 0, 1.4f, 0, 0, 0, 0, -1.0002f, -1, 0, 0, -0.20002f, 0};
    eyes->update(player->graph(), Mat4::of(camera), lens, {big.skin.data(), big.world.data()}, {drawn.skin.data(), drawn.world.data()});
    CHECK(small.sound() && big.sound() && drawn.sound() && steps > 4);
    const std::vector<float> shown = eyes->shown();
    CHECK(shown.size() * 16 == big.skin.size() && std::count(shown.begin(), shown.end(), 1.0f) > 10 && std::count(shown.begin(), shown.end(), 0.0f) > 10);
}

// A host that reads the models itself gets each back once, when nobody has anything of it any more.
void lent_models(const Game& game) {
    std::map<const void*, int> lent;
    const std::string bytes = bytes_of(game.at(kCow));
    const ModelReader reader = [&](const uint8_t* omo, int64_t size, const std::string& called) -> std::shared_ptr<const mml_model> {
        const auto mine = read_model(omo, size, called);
        lent[mine.get()]++;
        return {mine.get(), [&lent, mine](const mml_model* m) { lent[m]--; }};
    };
    const auto out = [&] {
        int n = 0;
        for (const auto& [model, count] : lent) n += count;
        return n;
    };
    auto cow = Figure::read(bytes, "cow.sbe", reader);
    CHECK(out() == 3);  // its looks
    auto body = std::make_unique<ClipBody>(cow, "", 0.1f);
    cow.reset();
    CHECK(out() == 3);
    body.reset();
    CHECK(out() == 0);
}

void worn(Game& game) {
    Figures& f = *game.figures;
    Worn w;
    const std::shared_ptr<const Outfit> nothing = w.now();
    w.wear(f, "hat", "Hatzone", kHat, nullptr);
    w.wear(f, "Earring", "Earring", kEarring, nullptr);
    w.dress(f, "shirt", kHat, nullptr, {"covered_shirt", "covered_arms"});
    w.dress(f, "vest", kHat, nullptr, {"covered_shirt"});
    CHECK(nothing->mount_count == 0 && w.now()->mount_count == 2 && w.now()->garment_count == 2 && w.now()->hidden_count == 2);
    w.wear(f, "HAT", "Hatzone", kEarring, nullptr);  // one of a name; it goes to the end, as it was taken off first
    CHECK(w.now()->mount_count == 2 && std::string(w.now()->mounts[1].name) == "HAT");
    CHECK(w.unhang("hat") && !w.unhang("hat") && w.take_off("VEST") && !w.take_off("vest"));
    CHECK(w.now()->hidden_count == 2);

    const auto player = f.player();
    Pose pose(player->look()->joints());
    (void)cr_rig_pose_locals(player->look()->rig(), nullptr, nullptr, 0, nullptr, pose.skin.data(), pose.world.data(), nullptr);
    Mount torch;
    torch.name = "held";
    torch.socket = "no such socket";
    torch.points.emplace_back("flame", Numbers16{1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0.5f, 0, 1});
    w.hang(torch);
    sbg_hung hung = w.resolve(w.now(), player->sockets(""), pose.skin.data(), player->look()->joints(), nullptr, nullptr);
    CHECK(hung.mounts == 2 && hung.valid[0] == 1 && hung.valid[1] == 0 && hung.point_count == 1);
    torch.socket = "GRIP_R";
    w.hang(torch);
    hung = w.resolve(w.now(), player->sockets(""), pose.skin.data(), player->look()->joints(), nullptr, nullptr);
    CHECK(hung.valid[1] == 1 && hung.points[13] != hung.frames[16 + 13]);
    CHECK(w.clear() && !w.clear() && w.now()->mount_count == 0);
}

void reload(Game& game) {
    Figures& f = *game.figures;
    f.take();
    const auto old = f.at(kHat);
    Worn w;
    w.wear(f, "hat", "Hatzone", kHat, nullptr);
    const int64_t number = w.now()->mounts[0].number;
    CHECK(!f.changed());

    // Saved half: the version before stays.
    const std::string good = bytes_of(game.at(kHat)), other = bytes_of(game.at(kEarring));
    write(game.at(kHat), std::string_view(other).substr(0, other.size() / 2));
    game.reload(kHat);
    CHECK(f.at(kHat) == old && !f.changed());

    write(game.at(kHat), other);
    game.reload(kHat);
    CHECK(f.changed() && f.at(kHat) != old);
    CHECK(w.now()->mounts[0].figure == old.get());  // until it is told
    w.renew(f);
    CHECK(w.now()->mounts[0].figure == f.at(kHat).get() && w.now()->mounts[0].number != number);
    const int32_t version = w.version();
    w.renew(f);
    CHECK(w.version() == version);
    f.forget();
    CHECK(!f.changed());

    // One in the catalog: who is in it changes when it is taken again.
    const auto cow = f.of("stonebreak:cow");
    write(game.at(kCow), bytes_of(game.at(kGoblin)));
    game.reload(kCow);
    CHECK(f.changed() && f.of("stonebreak:cow") == cow);
    CHECK(f.take() == 2 && f.of("stonebreak:cow") == nullptr);
    write(game.at(kHat), good);
}

// What the C API answers to nonsense.
void refused() {
    Pose pose(4);
    sbg_mob_step step{};
    CHECK(sbg_mob_body_update(nullptr, &step, pose.skin.data(), pose.world.data()) == SBG_ERROR);
    sbg_body* const empty = new sbg_body;
    CHECK(sbg_mob_body_update(empty, &step, pose.skin.data(), pose.world.data()) == SBG_ERROR && sbg_body_view(empty, 0, nullptr, pose.skin.data(), pose.world.data()) == SBG_ERROR);
    sbg_body_close(empty);
    sbg_body_close(empty);
    sbg_body_close(nullptr);
    sbg_body_destroy(empty);
    sbg_body_destroy(nullptr);
    CHECK(sbg_body_event(nullptr, 0) == nullptr && sbg_mob_graph_make(nullptr, nullptr, 0, nullptr) == nullptr && sbg_clip_body_create(nullptr, nullptr, 0) == nullptr);
    CHECK(sbg_figure_at(nullptr, kCow) == nullptr && sbg_figure_measures(nullptr, nullptr) == SBG_ERROR);
    CHECK(sbg_mob_clip(SBG_COW, -1) == nullptr && sbg_mob_clip(SBG_COW, SBG_MOB_BEHAVIOURS) == nullptr && std::string(sbg_mob_clip(SBG_GOOSE, SBG_MOB_IDLE)) == "idle");
    CHECK(sbg_gesture_get(-1) == nullptr && sbg_gesture_get(SBG_GESTURES) == nullptr && sbg_gesture_hold_of(SBG_CONE_GALE) == SBG_GESTURE_WIND_HOLD);

    sbg_worn* const worn = sbg_worn_create();
    sbg_mount mount{};
    CHECK(sbg_worn_hang(worn, &mount) == SBG_ERROR && sbg_worn_hang(worn, nullptr) == SBG_ERROR);
    mount.name = "hat";
    mount.shows = SBG_SHOWS_FIGURE;  // without one
    CHECK(sbg_worn_hang(worn, &mount) == SBG_ERROR && sbg_worn_version(worn) == 0);
    mount.shows = SBG_SHOWS_ITEM;
    CHECK(sbg_worn_hang(worn, &mount) == 1);
    const sbg_outfit* const outfit = sbg_worn_now(worn);
    CHECK(sbg_worn_clear(worn) == 1 && sbg_worn_clear(worn) == 0);
    sbg_worn_destroy(worn);
    CHECK(outfit->mount_count == 1 && std::string(outfit->mounts[0].name) == "hat");  // somebody still has it
    sbg_outfit_drop(outfit);
    CHECK(text([](char* out, int32_t cap) { return sbg_covered_group(" Boots ", out, cap); }) == "covered_boots");
}

}  // namespace

int main(int, char** argv) {
    if (sbg_engine(engine_at(argv[1])) != SBG_OK) {
        std::fprintf(stderr, "%s\n", sbg_last_error());
        return 1;
    }
    Game game(argv[2]);
    files(game);
    lifetimes(game);
    lent_models(game);
    worn(game);
    reload(game);
    refused();
    return report();
}
