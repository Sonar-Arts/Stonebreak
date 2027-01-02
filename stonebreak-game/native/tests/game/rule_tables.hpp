// The tables of the rules as Java has them (src/test/resources/network/rules.json), for servers in tests: classes, feats, weapon groups and backgrounds.
// The functions of the rules stay empty.
//
//     const RuleTables tables = RuleTables::read(path);   // outlives every server it is given to
//     server::Server server(content, tables.host());
#pragma once

#include "game/error.hpp"
#include "game/json.hpp"
#include "stonebreak/rules.h"

#include <algorithm>
#include <deque>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <memory>
#include <string>
#include <vector>

namespace stonebreak {

class RuleTables {
public:
    static RuleTables read(const std::filesystem::path& file) {
        std::ifstream in(file, std::ios::binary);
        if (!in) throw Error("no " + file.string());
        return RuleTables(Json::parse(std::string(std::istreambuf_iterator<char>(in), {})));
    }

    explicit RuleTables(const Json& j) {
        sbg_rules_data d{};
        for (const Json& c : need(j, "classes").items()) {
            std::vector<sbg_talent_path>& paths = paths_.emplace_back();
            for (const Json& p : need(c, "paths").items()) {
                sbg_talent_path path{keep(p["name"]), p["ability"].as_int(), {}};
                const auto& talents = need(p, "talents").items();
                if (talents.size() != SBG_TIERS) throw Error("a path has " + std::to_string(SBG_TIERS) + " talents");
                for (size_t t = 0; t < talents.size(); t++) path.talents[t] = {keep(talents[t]["name"]), talents[t]["most"].as_int()};
                paths.push_back(path);
            }
            classes_.push_back({keep(c["id"]), keep(c["name"]), paths.data(), static_cast<int32_t>(paths.size()), c["abilities"].as_int()});
        }
        for (const Json& f : need(j, "feats").items()) feats_.push_back({keep(f["id"]), keep(f["name"]), f["level"].as_int()});
        for (const Json& w : need(j, "weapons").items()) weapons_.push_back(keep(w));
        d.classes = classes_.data();
        d.class_count = static_cast<int32_t>(classes_.size());
        d.feats = feats_.data();
        d.feat_count = static_cast<int32_t>(feats_.size());
        d.weapons = weapons_.data();
        d.weapon_count = static_cast<int32_t>(weapons_.size());
        numbers(need(j, "gates"), d.gates);
        numbers(need(j, "weaponLevels"), d.weapon_levels);
        d.extra_class_price = need(j, "extraClassPrice").as_int();
        d.training_at_start = need(j, "trainingAtStart").as_int();
        d.training_ranks = need(j, "trainingRanks").as_int();
        d.training_most = need(j, "trainingMost").as_int();
        rules_.reset(sbg_rules_create(&d));
        if (!rules_) throw Error(sbg_last_error());

        for (const Json& b : need(j, "backgrounds").items()) {
            sbg_background to{};
            to.id = keep(b["id"]);
            numbers(need(b, "scores"), to.scores);
            std::vector<sbg_named_count>& skills = skills_.emplace_back();
            for (const auto& [name, count] : b["skills"].members()) skills.push_back({texts_.emplace_back(name).c_str(), count.as_int()});
            std::vector<sbg_stack>& items = items_.emplace_back();
            for (const Json& i : b["items"].items()) items.push_back({i["item"].as_int(), std::max(1, i["count"].as_int(1)), i.has_value("state") ? keep(i["state"]) : nullptr});
            to.skills = skills.data();
            to.skill_count = static_cast<int32_t>(skills.size());
            to.items = items.data();
            to.item_count = static_cast<int32_t>(items.size());
            backgrounds_.push_back(to);
        }
    }

    sbg_rules_host host() const {
        sbg_rules_host h{};
        h.builds = rules_.get();
        h.backgrounds = backgrounds_.data();
        h.background_count = static_cast<int32_t>(backgrounds_.size());
        return h;
    }

private:
    static const Json& need(const Json& of, const char* name) {
        if (!of.has_value(name)) throw Error(std::string("the rules have no ") + name);
        return of[name];
    }
    template <size_t N>
    static void numbers(const Json& from, int32_t (&to)[N]) {
        if (from.items().size() != N) throw Error("there have to be " + std::to_string(N) + " numbers");
        for (size_t i = 0; i < N; i++) to[i] = from.items()[i].as_int();
    }
    const char* keep(const Json& text) { return texts_.emplace_back(text.as_text()).c_str(); }

    struct Drop {
        void operator()(sbg_rules* r) const { sbg_rules_destroy(r); }
    };
    std::deque<std::string> texts_;  // these stay where they are, also when all of it moves
    std::deque<std::vector<sbg_talent_path>> paths_;
    std::deque<std::vector<sbg_named_count>> skills_;
    std::deque<std::vector<sbg_stack>> items_;
    std::vector<sbg_class> classes_;
    std::vector<sbg_feat> feats_;
    std::vector<const char*> weapons_;
    std::vector<sbg_background> backgrounds_;
    std::unique_ptr<sbg_rules, Drop> rules_;
};

}  // namespace stonebreak
