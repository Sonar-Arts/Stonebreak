// The files of worlds and players where no block and no engine is needed. Against the Java before them they are held by Saved*ParityTest.
#include "check.hpp"

#include "game/saves/blobs.hpp"
#include "game/saves/fields.hpp"
#include "game/saves/files.hpp"
#include "game/saves/player_names.hpp"
#include "game/saves/records.hpp"
#include "game/saves/save_points.hpp"
#include "game/saves/text.hpp"
#include "game/saves/time.hpp"
#include "game/saves/world_files.hpp"

#include <atomic>
#include <chrono>
#include <cmath>
#include <limits>
#include <thread>
#include <vector>

using namespace stonebreak;
using namespace stonebreak::saves;
namespace fs = std::filesystem;

namespace {

// What was JsonParsingUtilTest.
void fields_of_a_record() {
    const auto text_of = [](const char* json, const char* key) { return Fields(json).text(key); };
    CHECK(text_of(R"({"name":"MyWorld"})", "name") == "MyWorld" && !text_of(R"({"other":"value"})", "name") && !text_of(R"({"name":""})", "name"));
    CHECK(Fields(R"({"name":"MyWorld"})").need_text("name") == "MyWorld");
    CHECK(throws<Error>([] { (void)Fields(R"({"name":""})").need_text("name"); }) && throws<Error>([] { (void)Fields("{}").need_long("seed"); }) && throws<Error>([] { (void)Fields("{}").need_double("value"); }));

    CHECK(Fields("{}").whole("level", 99) == 99 && Fields(R"({"level": 42})").whole("level", 0) == 42 && Fields(R"({"seed": 12345})").whole_long("seed", 0) == 12345);
    CHECK(Fields("{}").flag("active", true) && !Fields(R"({"active": false})").flag("active", true));
    CHECK(Fields(R"({"value": 2.5})").need_double("value") == 2.5 && Fields(R"({"h": 1.0E-5})").need_double("h") == 1.0e-5);
    // The whole text is looked through: what is deeper and comes first is taken.
    CHECK(Fields(R"({"nested": {"level": 42}, "level": 7})").whole("level", 0) == 42);
    CHECK(throws<Error>([] { (void)Fields(R"({"level": 99999999999})").whole("level", 1); }));

    const auto at = Fields(R"({"pos": {"x": 1.234567890125E10, "y": -384.0, "z": -0.1}})").xyz("pos");
    CHECK(at && parse_double((*at)[0]) == 12345678901.25 && parse_double((*at)[1]) == -384 && parse_double((*at)[2]) == -0.1);
    CHECK(!Fields(R"({"pos": {"x": 1, "z": 2}})").xyz("pos"));
    // Of a turn "x" may not come right after the brace.
    CHECK(!Fields(R"({"rotation": {"x": 1, "y": 2}})").xy("rotation"));
    // The first one that has both, also among those that share a brace; and a text full of them is not read again for each.
    const auto later = Fields(R"({"rotation": {"rotation": { "x": 1 }, "rotation": { "y": 1, "x": 2 }, "rotation": {"rotation": { "x": 5, "y": 6 }}})").xy("rotation");
    CHECK(later && (*later)[0] == "5" && (*later)[1] == "6");
    std::string full;
    while (full.size() < (1 << 19)) full += R"("rotation":{"y":)";
    const auto began = std::chrono::steady_clock::now();
    CHECK(!Fields(full).xy("rotation") && std::chrono::steady_clock::now() - began < std::chrono::seconds(1));
    const auto turn = Fields(R"({"rotation": { "x": 1.0E-4, "y": 2 }})").xy("rotation");
    CHECK(turn && (*turn)[0] == "1.0" && (*turn)[1] == "2");

    CHECK(Fields(R"({"a": {"b": 1}})").object("a") == R"("b": 1)" && Fields(R"({"a": {}})").object("a") == "" && !Fields(R"({"a": {}})").filled_object("a") && !Fields("{}").object("a"));
    std::vector<std::string> names;
    each_named(R"("mining": 3, "logging" : -5, "none", "x": y, "":1)", [](std::string_view s) { return digits_in(s, true); },
               [&](std::string_view name, std::string_view value) { names.push_back(std::string(name) + "=" + std::string(value)); });
    CHECK((names == std::vector<std::string>{"mining=3", "logging=-5"}));
    names.clear();
    each_quoted(R"("a", "", "b")", false, [&](std::string_view s) { names.emplace_back(s); });
    CHECK((names == std::vector<std::string>{"a", ", "}));  // after an empty one it takes the wrong quotes, and always has

    std::string out;
    escape(out, "a\\\"\n\r\t");
    CHECK(out == "a\\\\\\\"\\n\\r\t");
}

void numbers_and_texts() {
    CHECK(number(4.9e-324) == "4.9E-324" && number(1.4e-45f) == "1.4E-45" && number(1e10) == "1.0E10" && number(-0.0) == "-0.0" && number(100.0f) == "100.0");
    CHECK(parse_double("1E400") == std::numeric_limits<double>::infinity() && parse_double("-1E-400") == 0 && std::signbit(*parse_double("-1E-400")));
    CHECK(parse_float("1.0E-50") == 0 && parse_float("1E9223372036854775807") == std::numeric_limits<float>::infinity() && !parse_float("1.2.3") && !parse_float(""));
    CHECK(to_long(1e30) == std::numeric_limits<int64_t>::max() && to_long(std::nan("")) == 0 && to_long("-9223372036854775808") == std::numeric_limits<int64_t>::min());
    CHECK(repaired("a\xC3") == "a\xEF\xBF\xBD" && repaired("\xED\xA0\x80x") == "\xEF\xBF\xBDx" && repaired("\xF0\x9F\x98\x80") == "\xF0\x9F\x98\x80");
    CHECK(blank(" \t\n") && blank("\xE2\x80\x83") && !blank("\xC2\xA0") && blank(""));
    for (const char* s : {"", "f", "fo", "foo", "foob"}) CHECK(from_base64(base64(s)) == s);
    CHECK(base64("foob") == "Zm9vYg==" && !from_base64("Zm9") && !from_base64("Zm9*") && !from_base64("=m9v"));

    CHECK(jackson(Json::parse_first(R"( {"a" : [1, 2.50, -0, 1E3, null, true], "b":"\u0001\n/"} and more)")) == R"({"a":[1,2.5,0,1000.0,null,true],"b":"\u0001\n/"})");
    CHECK(Json::parse_first("  ").missing() && throws<Error>([] { Json::parse_first("{\"a\":1.}"); }) && throws<Error>([] { Json::parse("{} x"); }));
}

void times() {
    CHECK(LocalTime::read("1970-01-01T00:00") == LocalTime{} && (LocalTime::read("2024-02-29T23:59:59.5") == LocalTime{1709251199, 500000000}));
    for (const char* s : {"2024-03-15T10:30:45", "0000-01-01T00:00:00", "-0001-12-31T23:59:59.000000001", "+12024-01-01T00:00:00.25", "+999999999-12-31T23:59:59", "-999999999-01-01T00:00:00"}) CHECK(LocalTime::read(s).text() == s);
    for (const char* s : {"", "2024-02-30T00:00:00", "2023-02-29T00:00:00", "2024-1-01T00:00:00", "12024-01-01T00:00:00", "+2024-01-01T00:00:00", "-0000-01-01T00:00:00", "2024-01-01T24:00:00", "2024-01-01T12:00:", "2024-01-01 12:00:00",
                          "2024-01-01T12:00:00Z", "2024-01-01T12:00:00.1234567890"}) {
        CHECK(throws<Error>([&] { LocalTime::read(s); }));
    }
}

void what_scripts_keep() {
    Blobs b;
    b.put("quests", std::string("\0\1\xFF", 3));
    b.put("a", "");
    CHECK(b.text() == "a=;quests=AAH/" && Blobs::read(b.text()) == b && *b.find("quests") == std::string("\0\1\xFF", 3) && b.find("x") == nullptr);
    b.remove("a");
    b.remove("nothing");
    CHECK(b.all().size() == 1 && Blobs::read("quests=AAH/;bad;=AA==;y=*").all().size() == 1);
    CHECK(throws<Error>([&] { b.put("a b", ""); }) && throws<Error>([&] { b.put(std::string(65, 'x'), ""); }));
}

WorldRecord a_world() {
    WorldRecord w;
    w.name = "W";
    w.seed = 7;
    w.created = w.last_played = {1700000000, 0};
    w.model = "m";
    w.features = 5;
    w.blobs.put("quests", "x");
    return w;
}

void records() {
    const WorldRecord w = a_world(), back = WorldRecord::read(w.text());
    CHECK(back.text() == w.text() && back.seed == 7 && back.features == 5 && *back.blobs.find("quests") == "x" && back.format == SBG_SAVE_FORMAT);
    CHECK(throws<Error>([] { WorldRecord::read("{\"seed\": 1}"); }));
    const WorldRecord old = WorldRecord::read(R"({"seed": 42, "worldName": "Old", "creationTime": "2024-01-01T12:00:00", "lastPlayed": "2024-06-15T18:30:00", "totalPlayTimeMillis": 100})");
    CHECK(old.format == SBG_OLD_SAVE_FORMAT && old.max_y == 256 && old.generator == SBG_TERRAIN_MODEL && old.model == "checkpoints/v4" && old.ticks == 6000 && old.height_curve == 1 && old.features == 0);

    PlayerRecord p;
    p.slots[3] = {5, 12, "lit"};
    p.skills = {{"b", 2}, {"a", 1}};
    p.runes.fresh[SBG_RUNE_WIND] = 4;
    p.runes.slots[1] = {{SBG_RUNE_FIRE, SBG_RUNE_POWER}, {SBG_RUNE_FRESH, SBG_NONE}};
    p.look = R"({ "hat" : 1 })";
    const PlayerRecord again = PlayerRecord::read(p.text(), {1, 2});
    CHECK(again.text() == p.text() && again.slots[3].state == "lit" && again.saved == LocalTime{} && again.runes.slots[1].origins[1] == SBG_NONE && again.look == R"({"hat":1})");
    CHECK(PlayerRecord::read("{\"inventory\": []}", {1, 2}).saved == (LocalTime{1, 2}) && throws<Error>([] { PlayerRecord::read("{}", {}); }));
    CHECK(entity_types().size() == 22 && entity_type("COW") == 0 && !entity_type("cow"));
}

void names_of_files() {
    CHECK(file_of_player(u"Bob_1 \u00e9") == "@_bob__1_.0020_.00e9" && file_of_player(u"") == "@" && decoded_name("_bob__1_.0020_.00e9") == u"Bob_1 \u00e9");
    CHECK(old_file_of_player(u"Bob Smith!") == "Bob_Smith_" && old_file_of_player(std::nullopt) == "_anonymous" && old_file_of_player(u" ") == "_anonymous" && old_file_of_player(std::u16string(70, u'a')).size() == 64);
    for (const char* bad : {"bob_", "_A", "_.12", "_.12g4"}) CHECK(throws<Error>([&] { decoded_name(bad); }));
}

void files(const fs::path& folder) {
    const fs::path file = folder / "deeper" / "f.json";
    replace_file(file, "one", true);
    replace_file(file, std::string("t\0o", 3), false);
    CHECK(read_file(file) == std::string("t\0o", 3));
    // A reader and writers at once: whole files only, and nothing left beside them.
    std::atomic<bool> done{false};
    std::atomic<int> torn{0};
    std::thread reader([&] {
        while (!done) {
            const std::string s = read_file(file);
            if (s.size() != 3 && s != std::string(5000, s.front())) torn++;
        }
    });
    std::vector<std::thread> writers;
    for (const char c : {'a', 'b', 'c'}) {
        writers.emplace_back([&, c] {
            for (int i = 0; i < 50; i++) replace_file(file, std::string(5000, c), false);
        });
    }
    for (auto& w : writers) w.join();
    done = true;
    reader.join();
    CHECK(torn == 0 && std::distance(fs::directory_iterator(file.parent_path()), fs::directory_iterator()) == 1);

    CHECK(set_aside(file).filename() == "f.json.corrupt");
    replace_file(file, "x", false);
    CHECK(set_aside(file).filename() == "f.json.corrupt.1" && read_file(folder / "deeper" / "f.json.corrupt").size() == 5000 && throws<Error>([&] { set_aside(file); }));
    fs::create_directories(folder / "blocked" / "f.json" / "x");
    CHECK(throws<Error>([&] { replace_file(folder / "blocked" / "f.json", "x", true); }) && std::distance(fs::directory_iterator(folder / "blocked"), fs::directory_iterator()) == 1);
}

void opening(const fs::path& folder) {
    fs::create_directories(folder);
    const WorldFiles w(folder);
    CHECK(w.open({}).outcome == SBG_NO_WORLD);
    w.write(a_world());
    fs::copy_file(folder / "metadata.json", folder / "world.json");
    Opened o = w.open({});
    CHECK(o.outcome == SBG_OPENED && o.world && o.world->seed == 7 && !o.player && !o.world_notice);
    replace_file(folder / "metadata.json", "{\"seed\": ", false);
    replace_file(folder / "player.json", "{}", false);
    o = w.open({});
    CHECK(o.outcome == SBG_OPENED && o.world_notice && o.world_notice->find("metadata.json.corrupt") != std::string::npos && o.player_notice && !o.player && fs::exists(folder / "player.json.corrupt"));
    fs::remove(folder / "world.json");
    CHECK(w.open({}).outcome == SBG_NOT_OPENED);
    WorldRecord other = a_world();
    other.format = 3;
    w.write(other);
    CHECK(w.open({}).outcome == SBG_INCOMPATIBLE && fs::exists(folder / "metadata.json"));

    w.write_player(u"Bob", "b");
    replace_file(folder / "players" / "Al_Ice.json", "old", false);
    CHECK(w.read_player(u"Bob") == "b" && !w.read_player(u"bob") && w.read_player(u"Al Ice") == "old" && fs::exists(folder / "players" / "@_al_.0020_ice.json"));
    CHECK(w.set_player_aside(u"Bob") == fs::path("players") / "@_bob.json.corrupt" && !w.read_player(u"Bob"));
}

void beginning(const fs::path& folder) {
    fs::create_directories(folder);
    const WorldFiles w(folder);
    w.begin(a_world());
    fs::create_directories(folder / "cubes");
    replace_file(folder / "cubes" / "r.0.0.0.cvr", "cubes", false);
    CHECK(w.open({}).outcome == SBG_OPENED && !w.open({}).world_notice);
    fs::remove(folder / "metadata.json");
    const auto o = w.open({});
    CHECK(o.outcome == SBG_OPENED && o.world && o.world->seed == a_world().seed && o.world_notice);
}

void when_to_save() {
    constexpr int32_t kAll = SBG_SAVE_WORLD | SBG_SAVE_PLAYER | SBG_SAVE_CUBES;
    SavePoints s(1000);
    CHECK(s.begin(SBG_SAVE_ALL, kAll) == kAll && throws<Error>([&] { s.begin(SBG_SAVE_ALL, SBG_SAVE_WORLD); }));
    CHECK(s.begin(SBG_SAVE_FLUSH, SBG_SAVE_CUBES) == SBG_SAVE_CUBES && s.begin(SBG_SAVE_FLUSH, SBG_SAVE_WORLD) == 0 && s.begin(SBG_SAVE_ONLY_CUBES, kAll) == SBG_SAVE_CUBES);
    CHECK(s.played(3500) == 2500 && s.played(3500) == 0);
    // One autosave at a time.
    CHECK(s.begin(SBG_SAVE_AUTO, SBG_SAVE_WORLD) == 0 && s.begin(SBG_SAVE_AUTO, kAll) == kAll && s.begin(SBG_SAVE_AUTO, kAll) == 0 && s.auto_runs());
    s.auto_end();
    CHECK(!s.auto_runs());
    s.suspend();
    CHECK(s.begin(SBG_SAVE_ALL, 0) == 0 && s.begin(SBG_SAVE_FLUSH, kAll) == 0 && s.begin(SBG_SAVE_AUTO, kAll) == 0 && s.suspended());
    s.resume(9000);
    CHECK(s.played(9100) == 100 && !s.suspended());
    CHECK(s.close() && !s.close() && s.begin(SBG_SAVE_AUTO, kAll) == 0 && s.begin(SBG_SAVE_FLUSH, kAll) == kAll);
}

}  // namespace

int main() {
    const fs::path folder = fs::temp_directory_path() / ("sbg-saves-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    fields_of_a_record();
    numbers_and_texts();
    times();
    what_scripts_keep();
    records();
    names_of_files();
    files(folder / "files");
    opening(folder / "w\xC3\xB6rld");
    beginning(folder / "begins");
    when_to_save();
    std::error_code error;
    fs::remove_all(folder, error);
    return report();
}
