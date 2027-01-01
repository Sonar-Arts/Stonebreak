// Characters, vitals and looks as a host without Java has them: what is refused, what stays good how long, and the rules in small. That they are the
// old game's to the last bit is shown against its Java (CharacterParityTest, VitalsParityTest, LooksParityTest). With the engine as argument also the
// records of looks.
#include "check.hpp"

#include "game/character/hash_order.hpp"
#include "stonebreak/character.h"

#include <algorithm>
#include <limits>
#include <string>
#include <vector>

namespace {

constexpr const char* kWeapons[] = {"proficiency.sword", "proficiency.bow"};

sbg_talent_path path(const char* name, int32_t ability) {
    sbg_talent_path p{name, ability, {}};
    constexpr const char* kNames[] = {"First", "Second", "Third", "Last"};
    constexpr int32_t kMost[] = {8, 10, 5, 1};
    for (int i = 0; i < SBG_TIERS; i++) p.talents[i] = {kNames[i], kMost[i]};
    return p;
}

sbg_rules* rules() {
    // The texts are gone after the call: all of it is copied.
    std::string knight = "knight", mage = "mage";
    const sbg_talent_path paths[] = {path("Shield", 0), path("Lance", 1), path("Horse", 0)};
    const sbg_class classes[] = {{knight.c_str(), "Knight", paths, 3, 2}, {mage.c_str(), "Mage", paths, 2, 2}};
    const sbg_feat feats[] = {{"jump", "Jump", 1}, {"fly", "Fly", 9}};
    sbg_rules_data d{};
    d.classes = classes;
    d.class_count = 2;
    d.feats = feats;
    d.feat_count = 2;
    d.weapons = kWeapons;
    d.weapon_count = 2;
    constexpr int32_t kGates[] = {0, 5, 15, 30}, kLevels[] = {1, 1, 5, 10};
    std::copy_n(kGates, 4, d.gates);
    std::copy_n(kLevels, 4, d.weapon_levels);
    d.extra_class_price = 1;
    d.training_at_start = 1;
    d.training_ranks = 5;
    d.training_most = 1000;
    sbg_rules* r = sbg_rules_create(&d);
    CHECK(r != nullptr);

    sbg_rules_data bad = d;
    bad.training_ranks = 0;
    CHECK(sbg_rules_create(&bad) == nullptr);
    bad = d;
    bad.feats = nullptr;
    CHECK(sbg_rules_create(&bad) == nullptr);
    const sbg_talent_path nowhere[] = {path("Nowhere", 2)};
    const sbg_class wrong{"x", "X", nowhere, 1, 2};
    bad = d;
    bad.classes = &wrong;
    bad.class_count = 1;
    CHECK(sbg_rules_create(&bad) == nullptr);
    CHECK(std::string(sbg_last_error()).find("x: path 0 grants ability 2") == 0);
    CHECK(sbg_rules_create(nullptr) == nullptr);
    return r;
}

std::string lock(const sbg_character* c, const char* key) {
    return text([&](char* out, int32_t cap) { return sbg_character_rank_lock(c, key, out, cap); });
}

void characters() {
    sbg_rules* r = rules();
    sbg_character* c = sbg_character_create(r);
    sbg_rules_destroy(r);  // the character has what it needs
    const sbg_character_view* v = sbg_character_get(c);
    CHECK(v->state.level == 1 && v->state.talent_points == 4 && v->state.skill_points == 3 && v->state.feat_points == 1 && v->state.score_points == 27);
    CHECK(v->state.character == nullptr && std::string(v->title) == "Adventurer" && v->max_health == 20 && v->max_stamina == 100 && v->max_mana == 50);

    CHECK(lock(c, "knight:p0:0") == "<none>");
    CHECK(lock(c, "knight:0") == "Comes with Shield or Horse");
    CHECK(lock(c, "knight:p0:1") == "Needs 5 ranks in Tier I");
    CHECK(lock(c, "knight:p0:3") == "Needs 30 ranks in Tiers I\u2013III");
    CHECK(lock(c, "thief:p0:0") == "Unknown talent" && lock(c, nullptr) == "Unknown talent");
    CHECK(lock(c, "knight::p0").starts_with("<error>"));
    for (int i = 0; i < 4; i++) CHECK(sbg_character_rank_add(c, "knight:p0:0") == 1);
    CHECK(sbg_character_rank_add(c, "knight:p0:0") == 0 && lock(c, "knight:p0:0") == "Not enough CP (costs 1)");
    CHECK(sbg_character_rank(c, "knight:p0:0") == 4 && sbg_character_has_ability(c, "knight:0") == 1 && sbg_character_has_ability(c, "knight:1") == 0);
    CHECK(std::string(v->title) == "Knight" && v->undos == 4 && v->talent_points_spent == 4);

    // A third class costs more, and a class that leaves makes it cheaper again.
    sbg_character_level(c, 10);
    CHECK(v->state.talent_points == 27);
    CHECK(sbg_character_class_price(c, "mage") == 1 && sbg_rank_price(nullptr, 2) == SBG_ERROR);
    CHECK(sbg_character_rank_add(c, "knight:p0:0") == 1 && v->training_earned == 2);
    CHECK(sbg_character_rank_add(c, "knight:p0:1") == 1);
    CHECK(sbg_character_rank_removable(c, "knight:p0:0") == 0 && sbg_character_rank_remove(c, "knight:p0:1") == 1);

    // Weapons, for their own points.
    CHECK(sbg_character_weapon_train(c, 0) == 1 && sbg_character_weapon_train(c, 0) == 1 && sbg_character_weapon_train(c, 0) == 0);
    CHECK(sbg_character_weapon(c, 0) == 2 && sbg_character_weapon(c, 2) == SBG_ERROR && sbg_character_weapon_set(c, 0, 4) == SBG_ERROR);
    sbg_character_skill_add(c, "proficiency.BOW");
    CHECK(sbg_character_skill(c, "proficiency.BOW") == 0);

    CHECK(sbg_character_feat_open(c, "fly") == 1);
    sbg_character_feat_add(c, "fly");
    sbg_character_feat_add(c, "nothing");
    CHECK(sbg_character_has_feat(c, "fly") == 1 && v->state.feat_count == 1 && std::string(v->feat_names[0]) == "Fly");

    // A snapshot is put back whole; half a one is refused and changes nothing.
    sbg_character* other = [] {
        sbg_rules* again = rules();
        sbg_character* made = sbg_character_create(again);
        sbg_rules_destroy(again);
        return made;
    }();
    CHECK(sbg_character_differs(other, &v->state) == 1);
    CHECK(sbg_character_restore(other, &v->state) == SBG_OK && sbg_character_differs(other, &v->state) == 0);
    sbg_character_state half = v->state;
    half.scores = nullptr;
    CHECK(sbg_character_restore(other, &half) == SBG_ERROR && sbg_character_differs(other, &v->state) == 0);
    half = v->state;
    half.rank_count = -1;
    CHECK(sbg_character_load(other, &half) == SBG_ERROR && sbg_character_differs(other, &v->state) == 0);
    CHECK(sbg_character_load(other, nullptr) == SBG_ERROR);

    // Its record comes back as it went.
    char json[2048];
    const int32_t size = sbg_character_creation(c, json, sizeof json);
    CHECK(size > 0 && size < static_cast<int32_t>(sizeof json));
    CHECK(sbg_character_join(other, json, size) == SBG_OK && sbg_character_differs(other, &v->state) == 0);
    CHECK(sbg_character_join(other, nullptr, 0) == SBG_OK);

    // A view stays where it is, through its own state too.
    CHECK(sbg_character_restore(c, &v->state) == SBG_OK && sbg_character_get(c) == v && v->state.feat_count == 1);
    const int32_t derived = v->derived;
    CHECK(sbg_character_refund(c, SBG_SPENT_RANK, "knight:p0:0", 0, &v->state) == 0 && v->derived == derived);
    CHECK(sbg_character_refund(c, 9, "x", 0, &v->state) == SBG_ERROR && sbg_character_refund(c, SBG_SPENT_RANK, "x", 0, nullptr) == SBG_ERROR);
    while (sbg_character_undo(c) == 1) {
    }
    // The rank that was removed without an undo is undone all the same, as it always was.
    CHECK(v->undos == 0 && v->state.feat_count == 0 && v->state.rank_count == 1 && sbg_character_rank(c, "knight:p0:1") == -1 && sbg_character_rank(c, "knight:p0:0") == 0);

    CHECK(sbg_character_xp(nullptr, 1) == SBG_ERROR && sbg_character_get(nullptr) == nullptr && sbg_character_create(nullptr) == nullptr);
    CHECK(sbg_character_rank(nullptr, "x") == 0);
    sbg_character_destroy(other);
    sbg_character_destroy(c);
    sbg_character_destroy(nullptr);
}

// The order of a java.util.HashMap: these are what JDK 25 prints.
void order() {
    using stonebreak::character::Counts;
    const auto keys = [](const Counts& m) {
        std::string out;
        m.each([&](const std::string& key, int32_t) { out += key + ' '; });
        return out;
    };
    CHECK(stonebreak::character::java_hash("AaAa") == stonebreak::character::java_hash("BBBB"));
    Counts put, merged;
    for (const char* k : {"AaAa", "BBBB", "AaBB"}) {
        put.put(k, 1);
        merged.add(k, 1);
    }
    CHECK(keys(put) == "AaAa BBBB AaBB " && keys(merged) == "AaBB BBBB AaAa ");
    CHECK(keys(merged.copied()) == "AaBB BBBB AaAa ");
    put.add("BBBB", 4);
    CHECK(put.get("BBBB", 0) == 5 && put.remove("AaAa") && !put.remove("AaAa") && put.size() == 2);
}

void vitals() {
    constexpr int64_t kSecond = 1'000'000'000;
    sbg_vitals v;
    sbg_vitals_init(&v, std::numeric_limits<float>::quiet_NaN(), 20);
    CHECK(v.health == 20 && v.changed == 1);
    sbg_vitals_report(&v, 0, 64, 0, SBG_REPORT_GROUND, 0);
    sbg_vitals_report(&v, 0, 64, 0, SBG_REPORT_GROUND, kSecond);  // lands: protection is over
    for (int i = 0; i < 10; i++) CHECK(sbg_vitals_report(&v, 0, 64 - i, 0, 0, kSecond * (2 + i)) == 0);
    CHECK(sbg_vitals_report(&v, 0, 54, 0, SBG_REPORT_GROUND, kSecond * 20) == 3);
    sbg_vitals_report(&v, 0, 54, 0, SBG_REPORT_GROUND | SBG_REPORT_DODGING, kSecond * 21);
    CHECK(sbg_vitals_hurt(&v, 5, 3, 1, kSecond * 21) == 0 && sbg_vitals_hurt(&v, 5, 1, 0, kSecond * 21) == 5 && v.cause == 1);
    CHECK(sbg_vitals_hurt(&v, 50, 3, 1, kSecond * 22) == 15 && v.health == 0 && sbg_vitals_heal(&v, 5) == 0);

    sbg_health h;
    sbg_health_init(&h);
    CHECK(sbg_health_hurt(&h, 19.5f) == 0 && sbg_health_hearts(&h) == 1 && sbg_health_hurt(&h, 1) == 1 && h.dead == 1 && h.now == 0);
    CHECK(sbg_health_tick(&h, 0.6f, 1) == SBG_PROTECTION_LANDED && sbg_health_tick(&h, 9, 1) == 0);

    sbg_pool p;
    sbg_pool_init(&p, 100, 2);
    CHECK(sbg_pool_spend(&p, 101) == 0 && sbg_pool_spend(&p, 100) == 1 && p.now == 0);
    sbg_mana_tick(&p, 3);
    CHECK(p.now == 6);

    sbg_buffs b{};
    sbg_buffs_put(&b, SBG_BUFF_SPEED, 1, 0.5f);
    sbg_buffs_put(&b, 7, 1, 1);
    CHECK(sbg_buffs_pace(&b) == 1.5f);
    sbg_buffs_tick(&b, 1);
    CHECK(sbg_buffs_pace(&b) == 1);

    sbg_tally t{};
    sbg_tally_kill(&t, 3, 0);
    sbg_tally_kill(&t, 64, 1);
    sbg_tally_kill(&t, -1, 1);
    sbg_tally_count(&t, 99, 1);
    sbg_tally_add(&t, -1, 1);
    CHECK(t.known == 8 && t.counts[0] == 0);
}

void discoveries() {
    sbg_discoveries* d = sbg_discoveries_create();
    const char* const* names = nullptr;
    CHECK(sbg_discoveries_variants(d, 0, &names) == SBG_NONE);
    sbg_discoveries_see(d, 0, "Default");
    sbg_discoveries_see(d, 0, "angus");
    sbg_discoveries_see(d, 0, "ANGUS");
    CHECK(sbg_discoveries_variants(d, 0, &names) == 2 && std::string(names[0]) == "angus" && std::string(names[1]) == "default");
    CHECK(sbg_discoveries_put(d, 1, nullptr, 0) == SBG_OK && sbg_discoveries_variants(d, 1, &names) == 0);
    CHECK(sbg_discoveries_put(d, 1, nullptr, 2) == SBG_ERROR && sbg_discoveries_see(d, 0, nullptr) == SBG_ERROR);
    CHECK(sbg_discoveries_weakness(d, 2) == 0 && sbg_discoveries_find_weakness(d, 2) == SBG_OK && sbg_discoveries_weakness(d, 2) == 1);
    sbg_discoveries_clear(d);
    CHECK(sbg_discoveries_seen(d, 0, "angus") == 0);
    sbg_discoveries_destroy(d);
}

void looks(bool engine) {
    constexpr std::string_view kFile = R"({"format":"stonebreak.cosmetics","version":2,"tints":[{"name":"hair","default":"#102030"}],"groups":["ears"],
        "slots":[{"name":"hat","socket":"Head"},{"name":"coat","kind":"garment","default":"coat","required":true}],
        "items":[{"id":"Cap","slot":"hat","asset":"/cap.sbe"},{"id":"COAT","slot":"coat","asset":"/coat.sbe","covers":["shirt"]}]})";
    sbg_cosmetics* c = sbg_cosmetics_read(kFile.data(), static_cast<int64_t>(kFile.size()));
    CHECK(c != nullptr);
    const sbg_cosmetics_view* v = sbg_cosmetics_get(c);
    CHECK(v->item_count == 2 && v->items[1].cover_count == 1 && std::string(v->items[1].covers[0]) == "shirt" && v->items[0].cover_count == 0);
    CHECK(std::string(v->slots[1].usual) == "COAT" && v->slots[1].socket == nullptr && std::string(v->slots[0].nothing) == "None" && v->tints[0].color == 0x102030);
    for (const std::string_view bad : {"", "{}", "[]", R"({"format":"stonebreak.cosmetics","version":3})", R"({"format":"stonebreak.cosmetics","version":1,"slots":[{"name":"a"}]})",
                                       R"({"format":"stonebreak.cosmetics","version":1,"tints":[{"name":"a","default":"#ff00F"}]})"}) {
        CHECK(sbg_cosmetics_read(bad.data(), static_cast<int64_t>(bad.size())) == nullptr);
    }

    const sbg_look_row cap[] = {{"hat", "CAP", SBG_LOOK_ITEM, 0}};
    const auto problem = [&](const sbg_look_row& row) { return text([&](char* out, int32_t cap_) { return sbg_look_problem(c, &row, 1, out, cap_); }); };
    CHECK(problem(cap[0]) == "<none>");
    CHECK(problem({"coat", "CAP", SBG_LOOK_ITEM, 0}) == "item CAP does not fit slot coat");
    CHECK(problem({"coat", "NONE", SBG_LOOK_ITEM, 0}) == "equipment slot coat cannot be empty");
    CHECK(problem({"tail", nullptr, SBG_LOOK_GROUP, 1}) == "unknown group tail");
    CHECK(problem({"tail", nullptr, 5, 1}).starts_with("<error>") && problem({nullptr, nullptr, 0, 0}).starts_with("<error>"));
    const sbg_look* filled = sbg_look_fill(c, cap, 1);
    sbg_cosmetics_destroy(c);  // a look is its own
    CHECK(filled != nullptr && filled->count == 4 && std::string(filled->rows[0].slot) == "coat" && std::string(filled->rows[1].item) == "CAP");
    if (engine && filled != nullptr) {
        std::string record(1024, '\0');
        const int32_t size = sbg_look_write("game:Body", filled->rows, filled->count, SBG_LOOK_BINARY, record.data(), 1024);
        CHECK(size > 0);
        const sbg_look* read = sbg_look_read(record.data(), size);
        CHECK(read != nullptr && read->count == 4 && read->rows[2].value == 0x102030);
        sbg_look_drop(read);
        CHECK(sbg_look_read("nonsense", 8) == nullptr && sbg_look_read(nullptr, 0) == nullptr);
        CHECK(sbg_look_write("game:Body", filled->rows, filled->count, 7, nullptr, 0) == SBG_ERROR);
        CHECK(sbg_look_write("game:Body", filled->rows, filled->count, SBG_LOOK_JSON, nullptr, 0) > size);
    }
    sbg_look_drop(filled);
    sbg_look_drop(nullptr);
}

}  // namespace

int main(int argc, char** argv) {
    CHECK(sbg_look_read("nonsense", 8) == nullptr);  // without the engine: an error, no crash
    if (argc > 1) CHECK(sbg_engine(engine_at(argv[1])) == SBG_OK);
    characters();
    order();
    vitals();
    discoveries();
    looks(argc > 1);
    return report();
}
