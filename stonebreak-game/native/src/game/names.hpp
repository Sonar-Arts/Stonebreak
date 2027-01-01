// The blocks and items the game names itself: C++ as Content::blocks.STONE, Java as BlockType.STONE. Their values come from their files; one that
// has none stops the game at the start. The order is that of the tables, and Java's constants are held to these lists by a test. Every other file
// in sbo/blocks and sbo/items becomes a block or an item by itself, named after its object id.
#pragma once

#include "stonebreak/content.h"

// name, object id, rules that follow from no value in the file
#define STONEBREAK_BLOCKS(B) \
    B(GRASS, "stonebreak:grass", 0) \
    B(DIRT, "stonebreak:dirt", 0) \
    B(STONE, "stonebreak:stone", 0) \
    B(BEDROCK, "stonebreak:bedrock", 0) \
    B(WOOD, "stonebreak:wood", SBG_LOG) \
    B(LEAVES, "stonebreak:leaves", SBG_LEAVES) \
    B(SAND, "stonebreak:sand", 0) \
    B(COAL_ORE, "stonebreak:coal_ore", 0) \
    B(IRON_ORE, "stonebreak:iron_ore", 0) \
    B(COPPER_ORE, "stonebreak:copper_ore", 0) \
    B(TIN_ORE, "stonebreak:tin_ore", 0) \
    B(SILVER_ORE, "stonebreak:silver_ore", 0) \
    B(GOLD_ORE, "stonebreak:gold_ore", 0) \
    B(RED_SAND, "stonebreak:red_sand", 0) \
    B(MAGMA, "stonebreak:magma", 0) \
    B(CRYSTAL, "stonebreak:crystal", 0) \
    B(SANDSTONE, "stonebreak:sand_stone", 0) \
    B(RED_SANDSTONE, "stonebreak:red_sand_stone", 0) \
    B(ROSE, "stonebreak:rose", SBG_FLOWER) \
    B(DANDELION, "stonebreak:dandelion", SBG_FLOWER) \
    B(SNOWY_DIRT, "stonebreak:snowy_dirt", 0) \
    B(PINE_LEAVES, "stonebreak:pine_leaves", SBG_LEAVES) \
    B(PINE, "stonebreak:pine_wood_log", SBG_LOG) \
    B(ICE, "stonebreak:ice", 0) \
    B(SNOW, "stonebreak:snow", 0) \
    B(WOOL, "stonebreak:wool", 0) \
    B(WORKBENCH, "stonebreak:workbench", 0) \
    B(FURNACE, "stonebreak:furnace", 0) \
    B(WOOD_PLANKS, "stonebreak:wood_planks", 0) \
    B(PINE_WOOD_PLANKS, "stonebreak:pine_wood_planks", 0) \
    B(ELM_WOOD_LOG, "stonebreak:elm_wood_log", SBG_LOG) \
    B(ELM_WOOD_PLANKS, "stonebreak:elm_wood_planks", 0) \
    B(ELM_LEAVES, "stonebreak:elm_leaves", SBG_LEAVES) \
    B(CYPRESS_LOG, "stonebreak:cypress_log", SBG_LOG) \
    B(CYPRESS_LEAVES, "stonebreak:cypress_leaves", SBG_LEAVES) \
    B(CYPRESS_SAPLING, "stonebreak:cypress_sapling", SBG_PASSES_SHOTS) \
    B(OAK_SAPLING, "stonebreak:oak_sapling", SBG_PASSES_SHOTS) \
    B(ELM_SAPLING, "stonebreak:elm_sapling", SBG_PASSES_SHOTS) \
    B(PINE_SAPLING, "stonebreak:pine_sapling", SBG_PASSES_SHOTS) \
    B(SWAMPY_GRASS, "stonebreak:swampy_grass", 0) \
    B(DRY_GRASS, "stonebreak:dry_grass", 0) \
    B(DRY_OAK_LOG, "stonebreak:dry_oak_log", SBG_LOG) \
    B(DRY_OAK_LEAVES, "stonebreak:dry_oak_leaves", SBG_LEAVES) \
    B(DRY_OAK_PLANKS, "stonebreak:dry_oak_planks", 0) \
    B(DRY_OAK_SAPLING, "stonebreak:dry_oak_sapling", SBG_PASSES_SHOTS) \
    B(COBBLESTONE, "stonebreak:cobblestone", 0) \
    B(GRAVEL, "stonebreak:gravel", 0) \
    B(CLAY, "stonebreak:clay", 0) \
    B(COBBLED_RED_SANDSTONE, "stonebreak:cobbled_red_sandstone", 0) \
    B(COBBLED_SANDSTONE, "stonebreak:cobbled_sandstone", 0) \
    B(BRICKS_BLOCK, "stonebreak:bricks_block", 0) \
    B(STONE_BRICKS, "stonebreak:stone_bricks", 0) \
    B(LIMESTONE, "stonebreak:limestone", 0) \
    B(LIMESTONE_STALAGMITE, "stonebreak:limestone_stalagmite", 0) \
    B(WILDGRASS, "stonebreak:wildgrass", SBG_FLOWER) \
    B(OAK_DOOR, "stonebreak:oak_door", 0) \
    B(OAK_STAIRS, "stonebreak:oak_stairs", SBG_STAIRS) \
    B(ELM_STAIRS, "stonebreak:elm_stairs", SBG_STAIRS) \
    B(PINE_STAIRS, "stonebreak:pine_stairs", SBG_STAIRS) \
    B(DRY_OAK_STAIRS, "stonebreak:dry_oak_stairs", SBG_STAIRS) \
    B(TORCH_PLACED, "stonebreak:torch_placed", 0) \
    B(CACTUS, "stonebreak:cactus", 0) \
    B(BLUEBERRY_BUSH, "stonebreak:blueberry_bush", SBG_PASSES_SHOTS) \
    B(DEAD_BUSH, "stonebreak:dead_bush", SBG_FLOWER) \
    B(SEAWEED, "stonebreak:seaweed", SBG_GROWS_IN_WATER) \
    B(KELP, "stonebreak:kelp", SBG_GROWS_IN_WATER) \
    B(TILLED_DIRT, "stonebreak:tilled_dirt", 0) \
    B(WHEAT_CROP, "stonebreak:wheat_crop", SBG_PASSES_SHOTS) \
    B(CAMPFIRE, "stonebreak:campfire", 0) \
    B(CHEST, "stonebreak:chest", 0) \
    B(BEDROLL, "stonebreak:bedroll", 0) \
    B(BED, "stonebreak:bed", 0) \
    B(MEAT_RACK, "stonebreak:meat_rack", 0) \
    B(PALISADE, "stonebreak:palisade", 0) \
    B(VULTURE_NEST, "stonebreak:vulture_nest", 0)

// Older than their files: number, name to show, icon, category and stack size are said here.
// name, object id, number, title, atlas x, atlas y, category, stack
#define STONEBREAK_OLD_ITEMS(I) \
    I(STICK, "stonebreak:stick", 1001, "Stick", 1, 3, SBG_CATEGORY_MATERIALS, 64) \
    I(WOODEN_PICKAXE, "stonebreak:wooden_pickaxe", 1002, "Wooden Pickaxe", 3, 3, SBG_CATEGORY_TOOLS, 1) \
    I(WOODEN_AXE, "stonebreak:wooden_axe", 1003, "Wooden Axe", 8, 3, SBG_CATEGORY_TOOLS, 1)

// name, object id
#define STONEBREAK_ITEMS(I) \
    I(PATTY_SMACKER, "stonebreak:patty_smacker") \
    I(SNOWBALL, "stonebreak:snowball") \
    I(STONE_SHOVEL, "stonebreak:stone_shovel") \
    I(STONE_PICKAXE, "stonebreak:stone_pickaxe") \
    I(STONE_AXE, "stonebreak:stone_axe") \
    I(WOODEN_HOE, "stonebreak:wooden_hoe") \
    I(STONE_HOE, "stonebreak:stone_hoe") \
    I(WHEAT_SEEDS, "stonebreak:wheat_seeds") \
    I(WHEAT, "stonebreak:wheat") \
    I(SWORD, "stonebreak:sword") \
    I(WAR_AXE, "stonebreak:war_axe") \
    I(WOODEN_SHOVEL, "stonebreak:wooden_shovel") \
    I(BANANA, "stonebreak:banana") \
    I(BLUEBERRY, "stonebreak:blueberry") \
    I(WOODEN_BUCKET, "stonebreak:wooden_bucket") \
    I(STAFF, "stonebreak:staff") \
    I(FISHING_ROD, "stonebreak:fishing_rod") \
    I(BASS, "stonebreak:bass") \
    I(FEATHER, "stonebreak:feather") \
    I(LEATHER, "stonebreak:leather") \
    I(BOW, "stonebreak:bow") \
    I(ARROW, "stonebreak:arrow") \
    I(CLAY_CHUNK, "stonebreak:clay_chunk") \
    I(SHEARS, "stonebreak:shears") \
    I(DINGHY, "stonebreak:dinghy") \
    I(TINKERING_TOOLS, "stonebreak:tinkering_tools") \
    I(RAW_MUTTON, "stonebreak:raw_mutton") \
    I(COOKED_MUTTON, "stonebreak:cooked_mutton") \
    I(RAW_BEEF, "stonebreak:raw_beef") \
    I(COOKED_BEEF, "stonebreak:cooked_beef") \
    I(RAW_CHICKEN, "stonebreak:raw_chicken") \
    I(COOKED_CHICKEN, "stonebreak:cooked_chicken") \
    I(RAW_GOOSE, "stonebreak:raw_goose") \
    I(COOKED_GOOSE, "stonebreak:cooked_goose") \
    I(RAW_VULTURE, "stonebreak:raw_vulture") \
    I(COOKED_VULTURE, "stonebreak:cooked_vulture") \
    I(VULTURE_FEATHER, "stonebreak:vulture_feather") \
    I(BONE, "stonebreak:bone")
