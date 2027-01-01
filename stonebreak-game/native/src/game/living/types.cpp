// Every kind of entity. The order is the wire's and the saves': new ones come at the end.
#include "game/living/types.hpp"

#include <array>
#include <charconv>
#include <string>
#include <vector>

namespace stonebreak::living {

namespace {

constexpr float kPlayerHeight = 1.8f, kPlayerWidth = 0.6f;
constexpr const char* kPlayerModel = "stonebreak:Player";

// STR DEX CON INT WIS CHA
struct Attributes {
    int32_t strength, dexterity, constitution, intelligence, wisdom, charisma;
    float health() const { return static_cast<float>(constitution) * 2.0f; }
    float speed() const { return 1.0f + 0.05f * static_cast<float>(dexterity); }
};
struct Size {
    float height, width, length, legs;
};
struct Taken {
    int32_t type;
    float factor;
};
struct Weakness {
    int32_t to;
    const char* text;
};

constexpr const char* kDamageNames[SBG_DAMAGE_TYPES] = {"Slashing", "Piercing", "Blunt", "Fire", "Arcane", "Untyped"};

class Types {
public:
    Types() {
        // A model whose origin is at its feet stands on them: no legs. The height is that of body and head together.
        creature(SBG_COW, "COW", "Cow", "stonebreak:cow", {8, 4, 5, 2, 3, 4}, {0.4f, 1.1f, 1.3f, 0.62f},
                 {SBG_BY_BLEED, "Thick hide resists blows, but bleeds heavily once cut."}, {"Default", "Angus", "Highland"}, {},
                 {{SBG_SLASHING, 1.25f}, {SBG_BLUNT, 0.75f}});
        creature(SBG_SHEEP, "SHEEP", "Sheep", "stonebreak:Sheep", {5, 6, 4, 2, 3, 6}, {0.55f, 0.875f, 1.075f, 0.55f},
                 {SBG_BY_FIRE, "Dry wool catches fire instantly."}, {"Default", "Sheared"}, {}, {{SBG_BLUNT, 0.75f}, {SBG_FIRE, 1.5f}});
        creature(SBG_CHICKEN, "CHICKEN", "Chicken", "stonebreak:chicken", {1, 10, 2, 1, 2, 3}, {0.7f, 0.45f, 0.6f, 0},
                 {SBG_BY_ARROW, "A small, fragile frame: one clean arrow does it."}, {"Default"}, {}, {{SBG_PIERCING, 1.25f}});
        creature(SBG_GOOSE, "GOOSE", "Goose", "stonebreak:goose", {2, 9, 3, 1, 4, 5}, {0.6f, 0.5f, 0.8f, 0},
                 {SBG_BY_ARROW, "Quick and flighty, but an arrow brings it down mid-honk."}, {"Default"}, {}, {{SBG_PIERCING, 1.25f}});
        // Its size in the world: the model is made larger and drawn smaller. What it wears and carries tells one from another, not its look.
        creature(SBG_GOBLIN, "GOBLIN", "Goblin", "stonebreak:goblin", {9, 12, 6, 6, 5, 4}, {1.35f, 0.6f, 0.5f, 0},
                 {SBG_BY_FIRE, "Scrawny and quick; its rags go up like kindling."}, {"Default"}, {"Dagger", "Bow", "Patty Smacker"}, {{SBG_FIRE, 1.25f}});
        creature(SBG_VESTIGE, "VESTIGE", "Vestige", "stonebreak:vestige", {8, 12, 7, 10, 12, 3}, {2.0f, 0.7f, 0.5f, 0},
                 {SBG_BY_ARCANE, "Held together by spite and fog; raw magic unravels it."}, {"Default"},
                 {"Peek-a-boo", "Veil", "Woosh", "Smokescreen", "Will-o'-wisp", "Scratch"}, {{SBG_FIRE, 0.5f}, {SBG_ARCANE, 1.25f}});
        thing(SBG_BLOCK_DROP, "BLOCK_DROP", "Block Drop", nullptr, 1, {0.25f, 0.25f, 0.25f, 0});
        thing(SBG_ITEM_DROP, "ITEM_DROP", "Item Drop", nullptr, 1, {0.25f, 0.25f, 0.25f, 0});
        // Players' figures: the box is the player's own.
        sbg_entity_type& player = thing(SBG_REMOTE_PLAYER, "REMOTE_PLAYER", "Remote Player", kPlayerModel, 20, {kPlayerHeight, kPlayerWidth, kPlayerWidth, 0});
        player.living = 1;
        player.replicated = 0;  // players have a channel of their own
        player.armor_text = player.resistance_text = "Varies";
        // Anything that hits it ends it.
        thing(SBG_ILLUSION_DECOY, "ILLUSION_DECOY", "Illusion Decoy", nullptr, 1, {kPlayerHeight, kPlayerWidth, kPlayerWidth, 0}).living = 1;
        thing(SBG_FIRE_BOLT, "FIRE_BOLT", "Fire Bolt", nullptr, 1, {0.3f, 0.3f, 0.3f, 0});
        thing(SBG_ARROW, "ARROW", "Arrow", nullptr, 1, {0.1f, 0.05f, 0.5f, 0});
        thing(SBG_RUNE_BOLT, "RUNE_BOLT", "Rune Bolt", nullptr, 1, {0.25f, 0.25f, 0.25f, 0});
        thing(SBG_VESTIGE_ORB, "VESTIGE_ORB", "Will-o'-wisp", nullptr, 1, {0.3f, 0.3f, 0.3f, 0});
        thing(SBG_RUNE_ZONE, "RUNE_ZONE", "Rune Zone", nullptr, 1, {0.4f, 0.4f, 0.4f, 0});
        thing(SBG_CALTROP_CLUSTER, "CALTROP_CLUSTER", "Caltrop Cluster", nullptr, 1, {0.25f, 0.25f, 0.25f, 0});
        thing(SBG_BOBBER, "BOBBER", "Bobber", "stonebreak:Bobber", 1, {0.2f, 0.2f, 0.2f, 0});
        // Its health is how many hits it takes; its box is the square the hull is moved as. Hits are tried against the hull as it is turned.
        thing(SBG_DINGHY, "DINGHY", "Dinghy", "stonebreak:dinghy", 3, {0.5f, 1.4f, 1.4f, 0});
        thing(SBG_LIGHT_ORB, "LIGHT_ORB", "Light Orb", nullptr, 1, {0.4f, 0.4f, 0.4f, 0});
        // The box is the body's: wings five and a half blocks wide are neither hit nor walked into.
        creature(SBG_DIRE_VULTURE, "DIRE_VULTURE", "Dire Vulture", "stonebreak:dire_vulture", {16, 14, 20, 4, 14, 6}, {1.4f, 1.0f, 1.6f, 0},
                 {SBG_BY_ARROW, "Hollow bones and a wide spread of wing: hard to miss once it commits to the dive."}, {"Default"}, {"Swoop", "Snatch"},
                 {{SBG_PIERCING, 1.25f}});
        creature(SBG_DIRE_VULTURE_CHICK, "DIRE_VULTURE_CHICK", "Dire Vulture Chick", "stonebreak:dire_vulture_chick", {6, 6, 5, 2, 8, 4}, {1.35f, 0.7f, 0.7f, 0},
                 {SBG_BY_FIRE, "All fluff and appetite; the down burns like tinder."}, {"Default"}, {"Peck"}, {{SBG_FIRE, 1.5f}});
        // A middling fish; each one's health and body are scaled to its own size.
        creature(SBG_BASS, "BASS", "Bass", "stonebreak:bass", {2, 16, 2, 1, 7, 2}, {0.47f, 0.5f, 0.5f, 0},
                 {SBG_BY_ARROW, "Quick as a blink in the water, but a well placed arrow goes clean through it."}, {"Default"}, {"Schooling", "Bolt"},
                 {{SBG_PIERCING, 1.25f}, {SBG_FIRE, 0.5f}});
    }

    const sbg_entity_type* get(int32_t type) const { return type < 0 || type >= SBG_ENTITY_TYPES ? nullptr : &all_[static_cast<size_t>(type)]; }

private:
    sbg_entity_type& thing(int32_t number, const char* id, const char* name, const char* model, float health, const Size& size) {
        sbg_entity_type& t = all_[static_cast<size_t>(number)];
        t = {};
        t.id = id;
        t.name = name;
        t.model = model;
        t.max_health = health;
        t.height = size.height;
        t.width = size.width;
        t.length = size.length;
        t.leg_height = size.legs;
        t.replicated = 1;
        for (float& f : t.taken) f = 1;
        t.weakness = SBG_NONE;
        t.armor_text = "Unarmored";
        t.resistance_text = "None";
        return t;
    }

    void creature(int32_t number, const char* id, const char* name, const char* model, const Attributes& a, const Size& size, const Weakness& weakness,
                  std::vector<const char*> looks, std::vector<const char*> abilities, const std::vector<Taken>& taken) {
        sbg_entity_type& t = thing(number, id, name, model, a.health(), size);
        t.move_speed = a.speed();
        t.living = t.glossary = t.has_attributes = 1;
        t.strength = a.strength;
        t.dexterity = a.dexterity;
        t.constitution = a.constitution;
        t.intelligence = a.intelligence;
        t.wisdom = a.wisdom;
        t.charisma = a.charisma;
        t.weakness = weakness.to;
        t.weakness_text = weakness.text;
        Texts& mine = texts_[static_cast<size_t>(number)];
        mine.looks = std::move(looks);
        mine.abilities = std::move(abilities);
        t.looks = mine.looks.data();
        t.look_count = static_cast<int32_t>(mine.looks.size());
        t.abilities = mine.abilities.data();
        t.ability_count = static_cast<int32_t>(mine.abilities.size());
        for (const Taken& k : taken) {
            t.taken[k.type] = k.factor;
            // Not printf, which writes 1,25 where the process speaks German.
            char factor[16];
            const auto end = std::to_chars(factor, factor + sizeof factor, k.factor, std::chars_format::fixed, 2).ptr;
            mine.resistances += std::string(mine.resistances.empty() ? "" : ", ") + kDamageNames[k.type] + " x" + std::string(factor, end);
        }
        t.resistance_text = mine.resistances.c_str();
    }

    struct Texts {
        std::vector<const char*> looks, abilities;
        std::string resistances;
    };
    std::array<sbg_entity_type, SBG_ENTITY_TYPES> all_{};
    std::array<Texts, SBG_ENTITY_TYPES> texts_;
};

}  // namespace

const sbg_entity_type* type_of(int32_t type) {
    static const Types types;
    return types.get(type);
}

}  // namespace stonebreak::living
