// Every shipped block and item in a native game: loaded, used, and one of them changed while it runs.
//   game_content_test <the engine's library> <the game's resources>
#include "check.hpp"

#include "game/content.hpp"
#include "game/halves.hpp"
#include "game/inventory.hpp"
#include "game/items.hpp"
#include "game/shapes.hpp"

#include <chrono>
#include <filesystem>
#include <fstream>
#include <thread>

using namespace stonebreak;
namespace fs = std::filesystem;

namespace {

void stacks_and_inventories(const Content& c) {
    Inventory v(c);
    sbg_slot_change change{};
    CHECK(v.add({c.blocks.STONE, 100, {}}, true, change) == 0 && v.view()[0].count == 64 && v.view()[1].count == 36);
    CHECK(v.count(c.blocks.STONE) == 100);
    CHECK(v.remove(c.blocks.STONE, 64, change) && change.from == 1 && change.to == 0);  // the next stack comes into the hand
    CHECK(v.view()[0].count == 36 && v.view()[1].count == 0);
    CHECK(!v.remove(c.blocks.STONE, 50, change) && v.count(c.blocks.STONE) == 0);
    v.set(20, {c.blocks.DIRT, 3, {}});
    v.set(30, {c.blocks.DIRT, 4, {}});
    v.sort(true);
    CHECK(v.get(9).item == c.blocks.DIRT && v.get(9).count == 7);
    CHECK(!v.select(9) && v.select(8) && v.selected() == 8);
    // Full: what does not fit is left over, and nothing is lost.
    for (int32_t i = 0; i < SBG_FIRST_WORN; i++) v.set(i, {c.blocks.STONE, 64, {}});
    v.set(5, {c.blocks.DIRT, 60, {}});
    CHECK(v.add({c.blocks.DIRT, 10, {}}, false, change) == 6 && v.get(5).count == 60 && v.add({c.blocks.DIRT, 10, {}}, true, change) == 6);

    const ItemStack back = stacks::decode(c, stacks::encode(c, {c.blocks.DIRT, 12, {}}));
    CHECK(back.item == c.blocks.DIRT && back.count == 12 && !back.state && stacks::decode(c, "rubbish").empty());
}

void rules(const Content& c, Shapes& shapes) {
    CHECK(c.block_table().rows.size() >= 114 && c.item_table().rows.size() >= 47);
    for (const sbg_block& b : c.block_table().rows) {
        CHECK(b.name != nullptr && c.block(b.number) != nullptr);
        CHECK(mining::seconds(c, 0, b.number) >= 0);
    }
    CHECK(items::find(c, "stone") == c.blocks.STONE && !items::find(c, "no such thing"));
    int32_t eaten = 0, armed = 0;
    for (const sbg_item& i : c.item_table().rows) {
        CHECK(items::has_icon(c, i.number));
        eaten += items::food(c, i.number) ? 1 : 0;
        armed += combat::weapon(c, i.number) ? 1 : 0;
    }
    CHECK(eaten > 5 && armed > 3 && !items::starting(c).empty());
    for (const sbg_block& b : c.block_table().rows) {
        if ((b.rules & SBG_STAIRS) != 0) CHECK(shapes.steps(b.number).size() > 1 && shapes.step_height(b.number, 0, 0, 0, 1, 1) == 1.0f);
        if (!halves::fills_half(c, b.number)) continue;
        const auto one = halves::of(c, b.number, std::nullopt);
        CHECK(one && !halves::full(*one));
        const auto both = one ? halves::filled(c, *one, b.number) : std::nullopt;
        CHECK(both && halves::full(*both) && halves::breaks_whole(*both));
        if (both) CHECK(halves::same(*halves::of(c, both->low, halves::to_state(c, *both)), *both));
    }
}

}  // namespace

int main(int, char** argv) {
    if (sbg_engine(engine_at(argv[1])) != SBG_OK) {
        std::fprintf(stderr, "%s\n", sbg_last_error());
        return 1;
    }
    const fs::path resources = argv[2], over = fs::temp_directory_path() / ("sbg-content-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    fs::create_directories(over / "sbo");
    for (const char* folder : {"blocks", "items"}) fs::copy(resources / "sbo" / folder, over / "sbo" / folder);
    {
        mason::host::Assets assets(mason::host::folders({over}), 4);
        Content content(assets);
        Shapes shapes(content);
        content.start();
        content.load();
        stacks_and_inventories(content);
        rules(content, shapes);

        const sbg_block before = *content.block(content.blocks.STONE);
        const Sbo* old = content.block_file(content.blocks.STONE);
        assets.changed("/sbo/blocks/SB_Stone.sbo", MAS_FILE_MODIFIED);
        for (int i = 0; i < 10000 && !content.changed(); i++) {
            assets.update();
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        CHECK(content.changed() && content.block_file(content.blocks.STONE) == old);  // nothing moves before the game takes it
        content.take();
        CHECK(!content.changed() && content.block_file(content.blocks.STONE) != old);
        CHECK(std::string(old->id) == "stonebreak:stone");  // who still has the old one may read it
        CHECK(content.block(content.blocks.STONE)->number == before.number && content.block(content.blocks.STONE)->hardness == before.hardness);
    }
    fs::remove_all(over);
    return report();
}
