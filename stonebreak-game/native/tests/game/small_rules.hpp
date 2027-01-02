// A few classes, feats and backgrounds for tests that need some and not the game's.
#pragma once

#include "rule_tables.hpp"

inline stonebreak::RuleTables small_rules() {
    const auto cls = [](const std::string& id) {
        const std::string talent = R"({"name":"t","most":5})";
        const std::string path = R"({"name":"p","ability":0,"talents":[)" + talent + "," + talent + "," + talent + "," + talent + "]}";
        return R"({"id":")" + id + R"(","name":")" + id + R"(","abilities":1,"paths":[)" + path + "," + path + "]}";
    };
    return stonebreak::RuleTables(stonebreak::Json::parse(
        R"({"classes":[)" + cls("berserker") + "," + cls("ranger") + "," + cls("rogue") + R"(],
        "feats":[{"id":"double_jump","name":"Double Jump","level":1},{"id":"tough","name":"Tough","level":3},{"id":"titan","name":"Titan","level":5}],
        "weapons":["proficiency.swords","proficiency.axes"],"gates":[0,5,15,30],"weaponLevels":[1,1,5,10],
        "extraClassPrice":1,"trainingAtStart":1,"trainingRanks":5,"trainingMost":2147483647,
        "backgrounds":[{"id":"adventurer","scores":[0,0,0,0,0,0],"skills":{},"items":[]},
                       {"id":"mercenary","scores":[2,0,1,-2,0,0],"skills":{},"items":[{"item":1001,"count":3}]},
                       {"id":"tinkerer","scores":[-1,1,0,1,0,0],"skills":{"tinkering":1},"items":[]}]})"));
}
