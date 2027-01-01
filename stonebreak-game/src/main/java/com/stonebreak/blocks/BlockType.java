package com.stonebreak.blocks;

import com.stonebreak.abi.BlocksAbi;
import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ContentAbi;
import com.stonebreak.abi.ContentAbi.sbg_block;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.AssetCaches;
import com.stonebreak.assets.GameContent;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemCategory;
import com.stonebreak.config.Settings;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * The game's blocks, with what is asked of them all the time. Everything here is libstonebreak's ({@code sbg_block}, {@code stonebreak/content.h},
 * #479): which blocks there are, their values out of the SBOs in {@code sbo/blocks/}, and the rules a kind of block follows ({@code names.hpp}
 * and {@code content.cpp} there). This class gives each a Java object, so that blocks can be compared and named in code.
 *
 * <p>{@code AIR} and {@code WATER} have no SBO. An SBO without a constant here is a block all the same: {@link #getById(int)},
 * {@link #getByName(String)}, {@link #valueOf(String)} and {@link #values()} have it.
 *
 * <p>The API is that of an {@link Enum}, which this once was.
 */
public final class BlockType implements Item {

    // Filled before the constants, which take their objects from here.
    private static final Map<String, BlockType> BY_NAME = new LinkedHashMap<>();
    private static final Map<Integer, BlockType> BY_ID = new LinkedHashMap<>();
    private static final Map<String, BlockType> BY_OBJECT_ID = new LinkedHashMap<>();

    static {
        eachRow((row, at) -> {
            BlockType type = new BlockType(row, at);
            BY_NAME.put(type.enumName, type);
            BY_ID.put(type.id, type);
            if (type.objectId != null) BY_OBJECT_ID.put(type.objectId, type);
        });
        AssetCaches.onReload(AssetCaches.From.SBO, () -> eachRow((row, at) -> BY_NAME.get(NativeApi.text(sbg_block.get_name(row, at))).rules = sbg_block.get_rules(row, at)));
    }

    private static void eachRow(BiConsumer<MemorySegment, Long> action) {
        MemorySegment content = GameContent.handle();
        try (Arena once = Arena.ofConfined()) {
            MemorySegment pointer = once.allocate(ValueLayout.ADDRESS);
            int count = GameLibrary.check(ContentAbi.sbg_content_blocks(content, pointer));
            MemorySegment rows = pointer.get(ValueLayout.ADDRESS, 0).reinterpret(sbg_block.BYTES * count);
            for (int i = 0; i < count; i++) action.accept(rows, sbg_block.BYTES * i);
        }
    }

    private static BlockType named(String name) {
        BlockType type = BY_NAME.get(name);
        if (type == null) throw new IllegalStateException("libstonebreak knows no block " + name + ": it is older or newer than these classes");
        return type;
    }

    /** Empty space. */
    public static final BlockType AIR = named("AIR");
    public static final BlockType WATER = named("WATER");

    // The list in names.hpp, in its order (BlockTableParityTest).

    public static final BlockType GRASS = named("GRASS");
    public static final BlockType DIRT = named("DIRT");
    public static final BlockType STONE = named("STONE");
    public static final BlockType BEDROCK = named("BEDROCK");
    public static final BlockType WOOD = named("WOOD");
    public static final BlockType LEAVES = named("LEAVES");
    public static final BlockType SAND = named("SAND");
    public static final BlockType COAL_ORE = named("COAL_ORE");
    public static final BlockType IRON_ORE = named("IRON_ORE");
    // Metal ores placed as veins by world/generation/features/OreGenerator: copper anywhere,
    // tin near the surface, silver and gold deep down.
    public static final BlockType COPPER_ORE = named("COPPER_ORE");
    public static final BlockType TIN_ORE = named("TIN_ORE");
    public static final BlockType SILVER_ORE = named("SILVER_ORE");
    public static final BlockType GOLD_ORE = named("GOLD_ORE");
    public static final BlockType RED_SAND = named("RED_SAND");
    public static final BlockType MAGMA = named("MAGMA");
    public static final BlockType CRYSTAL = named("CRYSTAL");
    // Their object ids are "sand_stone" and "red_sand_stone".
    public static final BlockType SANDSTONE = named("SANDSTONE");
    public static final BlockType RED_SANDSTONE = named("RED_SANDSTONE");
    public static final BlockType ROSE = named("ROSE");
    public static final BlockType DANDELION = named("DANDELION");
    public static final BlockType SNOWY_DIRT = named("SNOWY_DIRT");
    public static final BlockType PINE_LEAVES = named("PINE_LEAVES");
    // Its object id is "pine_wood_log".
    public static final BlockType PINE = named("PINE");
    public static final BlockType ICE = named("ICE");
    public static final BlockType SNOW = named("SNOW");
    public static final BlockType WOOL = named("WOOL");
    public static final BlockType WORKBENCH = named("WORKBENCH");
    public static final BlockType FURNACE = named("FURNACE");
    public static final BlockType WOOD_PLANKS = named("WOOD_PLANKS");
    public static final BlockType PINE_WOOD_PLANKS = named("PINE_WOOD_PLANKS");
    public static final BlockType ELM_WOOD_LOG = named("ELM_WOOD_LOG");
    public static final BlockType ELM_WOOD_PLANKS = named("ELM_WOOD_PLANKS");
    public static final BlockType ELM_LEAVES = named("ELM_LEAVES");
    // Swamp biome blocks: cypress trees (game/generation/trees.cpp) grow only in
    // SWAMP on SWAMPY_GRASS; saplings grow via game/world/growth.cpp.
    public static final BlockType CYPRESS_LOG = named("CYPRESS_LOG");
    public static final BlockType CYPRESS_LEAVES = named("CYPRESS_LEAVES");
    public static final BlockType CYPRESS_SAPLING = named("CYPRESS_SAPLING");
    // Oak, elm and pine saplings grow the worldgen trees' shapes (RegularTree, ElmTree, PineTree).
    public static final BlockType OAK_SAPLING = named("OAK_SAPLING");
    public static final BlockType ELM_SAPLING = named("ELM_SAPLING");
    public static final BlockType PINE_SAPLING = named("PINE_SAPLING");
    public static final BlockType SWAMPY_GRASS = named("SWAMPY_GRASS");
    // Dry oak set ("The Shade"): gnarled, nearly bare DryOakTree shapes, grown by the native generator
    // (features.cpp dryOakTree) and from saplings via game/world/growth.cpp.
    public static final BlockType DRY_GRASS = named("DRY_GRASS");
    public static final BlockType DRY_OAK_LOG = named("DRY_OAK_LOG");
    public static final BlockType DRY_OAK_LEAVES = named("DRY_OAK_LEAVES");
    public static final BlockType DRY_OAK_PLANKS = named("DRY_OAK_PLANKS");
    public static final BlockType DRY_OAK_SAPLING = named("DRY_OAK_SAPLING");
    public static final BlockType COBBLESTONE = named("COBBLESTONE");
    public static final BlockType GRAVEL = named("GRAVEL");
    public static final BlockType CLAY = named("CLAY");
    public static final BlockType COBBLED_RED_SANDSTONE = named("COBBLED_RED_SANDSTONE");
    public static final BlockType COBBLED_SANDSTONE = named("COBBLED_SANDSTONE");
    // Brick / stone-brick building blocks (SBO: bricks_block / stone_bricks) —
    // solid stone-family blocks (SBO material "stone", so pickaxes speed them up).
    public static final BlockType BRICKS_BLOCK = named("BRICKS_BLOCK");
    public static final BlockType STONE_BRICKS = named("STONE_BRICKS");
    // Limestone: natural stone generated in cavern formations, cave coatings, pockets and
    // beds by world/generation/features/LimestoneGenerator.
    public static final BlockType LIMESTONE = named("LIMESTONE");
    // Limestone stalagmite: 1-3 blocks tall, size in the anchor cell's state, cells above hold
    // an empty "upper" state. Rules in blocks/stalagmite/Stalagmite.
    public static final BlockType LIMESTONE_STALAGMITE = named("LIMESTONE_STALAGMITE");
    public static final BlockType WILDGRASS = named("WILDGRASS");
    // Animated door (SBO 1.6 per-state clips); interaction special-cased in
    // InputHandler, rendered dynamically by AnimatedBlockRenderer.
    public static final BlockType OAK_DOOR = named("OAK_DOOR");
    // Stairs: non-cube SBO models, oriented at placement (see
    // com.stonebreak.blocks.stairs.StairState) and baked into the chunk mesh
    // from a pre-rotated stamp per facing.
    public static final BlockType OAK_STAIRS = named("OAK_STAIRS");
    public static final BlockType ELM_STAIRS = named("ELM_STAIRS");
    public static final BlockType PINE_STAIRS = named("PINE_STAIRS");
    public static final BlockType DRY_OAK_STAIRS = named("DRY_OAK_STAIRS");
    // Torch: placed by the stonebreak:torch ITEM (see blocks/torch/TorchBlock),
    // Ground/Side states with looping flicker clips drawn by
    // AnimatedBlockRenderer; emits a pulsing point light (rendering/lighting).
    public static final BlockType TORCH_PLACED = named("TORCH_PLACED");
    // Cactus: sparse desert feature (world/generation/features/CactusGenerator) that
    // stacks per-cell; the lower cell's top face is culled when a cactus sits above
    // (Renderer instance cull policy) and contact rules live in blocks/cactus/.
    public static final BlockType CACTUS = named("CACTUS");
    // Blueberry bush: cross-pane plant whose SBO carries one state per growth stage (see
    // blocks/blueberrybush/BlueberryBushState). Grows via game/world/growth.cpp;
    // a ripe bush is picked with right-click and goes back to Mature instead of breaking.
    public static final BlockType BLUEBERRY_BUSH = named("BLUEBERRY_BUSH");
    // Dead bush: cross-pane plant, scattered sparsely on desert / red sand desert sand by the native
    // worldgen (native/src/features.cpp, SBW_DEAD_BUSH).
    public static final BlockType DEAD_BUSH = named("DEAD_BUSH");
    // Seaweed: cross-pane plant growing under water, 1-3 tall from worldgen (native/src/features.cpp,
    // SBW_SEAWEED). Its cell stays full of water (holdsWater); rules in blocks/waterplants/WaterPlants.
    public static final BlockType SEAWEED = named("SEAWEED");
    // Kelp: as seaweed, but it grows until just below the surface (game/world/growth.cpp); worldgen plants
    // forests of it full-grown (native/src/features.cpp, SBW_KELP).
    public static final BlockType KELP = named("KELP");
    // Tilled dirt: what a hoe makes of soil, 15/16 tall; the only ground wheat grows on (blocks/farming/Farmland).
    public static final BlockType TILLED_DIRT = named("TILLED_DIRT");
    // Planted wheat: one SBO state per growth stage (blocks/farming/WheatStage), grown by
    // game/world/growth.cpp; planted with the wheat seeds ITEM and sways in the wind (world.vert).
    public static final BlockType WHEAT_CROP = named("WHEAT_CROP");
    /** Cooks raw meat put on it; a goblin camp gathers round one (blocks.campfire). */
    public static final BlockType CAMPFIRE = named("CAMPFIRE");
    /** Twenty-seven slots of storage (blocks.container.ChestState). */
    public static final BlockType CHEST = named("CHEST");
    /** Goblin camp structures (mobs.goblin.camp.CampBuilder). */
    public static final BlockType BEDROLL = named("BEDROLL");
    /** A single bed: slept in at night to skip to morning (network.server.SleepCoordinator). */
    public static final BlockType BED = named("BED");
    public static final BlockType MEAT_RACK = named("MEAT_RACK");
    public static final BlockType PALISADE = named("PALISADE");
    /** A Dire Vulture nest, laid three by three; breaking the middle one ends the nest (mobs.vulture.nest). */
    public static final BlockType VULTURE_NEST = named("VULTURE_NEST");

    /**
     * Face identifier for per-face texture lookups. Stays an enum because it
     * is small, closed, and used in switch expressions throughout the
     * rendering pipeline.
     */
    public enum Face {
        TOP(0), BOTTOM(1), SIDE_NORTH(2), SIDE_SOUTH(3), SIDE_EAST(4), SIDE_WEST(5);
        private final int index;
        Face(int index) { this.index = index; }
        public int getIndex() { return index; }
    }

    private final String enumName;
    private final int id;
    private final String name;
    private final String objectId;
    private final boolean solid;
    private final boolean breakable;
    private final int atlasX;
    private final int atlasY;
    private final float hardness;
    /** Render pass + occlusion behaviour, resolved from the SBO (see {@link BlockRenderTraits}). */
    private final BlockRenderTraits renderTraits;
    private final float height;
    /** {@code SBG_FLOWER} ...; those the file decides follow a hot reload. */
    private volatile int rules;

    private BlockType(MemorySegment row, long at) {
        enumName = NativeApi.text(sbg_block.get_name(row, at));
        id = sbg_block.get_number(row, at);
        name = NativeApi.text(sbg_block.get_title(row, at));
        objectId = NativeApi.text(sbg_block.get_object(row, at));
        solid = sbg_block.get_solid(row, at) != 0;
        breakable = sbg_block.get_breakable(row, at) != 0;
        atlasX = sbg_block.get_atlas_x(row, at);
        atlasY = sbg_block.get_atlas_y(row, at);
        hardness = sbg_block.get_hardness(row, at);
        renderTraits = new BlockRenderTraits(RenderLayer.values()[sbg_block.get_render_layer(row, at)], sbg_block.get_transparent(row, at) != 0,
            sbg_block.get_animated(row, at) != 0);
        height = sbg_block.get_height(row, at);
        rules = sbg_block.get_rules(row, at);
    }

    private boolean is(int rule) {
        return (rules & rule) != 0;
    }

    // ----- Enum-compat static API -----

    public static BlockType[] values() {
        return BY_NAME.values().toArray(new BlockType[0]);
    }

    public static BlockType valueOf(String name) {
        BlockType bt = BY_NAME.get(name);
        if (bt == null) {
            throw new IllegalArgumentException("No BlockType named " + name);
        }
        return bt;
    }

    /**
     * Look up a BlockType by its SBO {@code objectId} (e.g. {@code "stonebreak:dirt"}).
     * Returns {@code null} if no SBO-backed block has that id.
     */
    public static BlockType getByObjectId(String objectId) {
        return objectId == null ? null : BY_OBJECT_ID.get(objectId);
    }

    public static BlockType getById(int id) {
        return BY_ID.get(id);
    }

    public static BlockType getByName(String name) {
        if (name == null) return null;
        for (BlockType type : BY_NAME.values()) {
            if (type.name.equalsIgnoreCase(name)) {
                return type;
            }
        }
        return null;
    }

    // ----- Instance accessors -----

    public String name() {
        return enumName;
    }

    @Override
    public int getId() {
        return id;
    }

    @Override
    public String getName() {
        return name;
    }

    public boolean isSolid() {
        return solid;
    }

    public boolean isBreakable() {
        return breakable;
    }

    public boolean isAir() {
        return this == AIR;
    }

    /**
     * Whether neighbouring blocks must keep the faces that border this block
     * (it cannot hide them). Sourced from the SBO — see {@link BlockRenderTraits}
     * — so a new see-through block only needs its asset flagged, never a code
     * change. The one code-side exception is foliage, whose transparency the
     * player can switch off ("Leaf Transparency" setting): with it off, leaves
     * become plain opaque cubes.
     */
    public boolean isTransparent() {
        if (isLeaves()) {
            try {
                return Settings.getInstance().getLeafTransparency();
            } catch (Exception e) {
                return true;
            }
        }
        return renderTraits.transparent();
    }

    /**
     * {@link #isTransparent()} as authored in the asset, ignoring the leaf
     * transparency user setting. For rules that must not flip with a visual
     * preference (e.g. sky-light occlusion).
     */
    public boolean isAuthoredTransparent() {
        return renderTraits.transparent();
    }

    /**
     * The chunk render pass this block's mesh geometry belongs to: OPAQUE,
     * CUTOUT (alpha-tested) or TRANSLUCENT (alpha-blended, sorted). Resolved
     * from the SBO, with foliage forced OPAQUE while the leaf transparency
     * setting is off.
     */
    public RenderLayer getRenderLayer() {
        if (isLeaves() && !isTransparent()) {
            return RenderLayer.OPAQUE;
        }
        return renderTraits.renderLayer();
    }

    /** True when this block is drawn in the alpha-blended translucent pass (ice, glass). */
    public boolean isTranslucent() {
        return getRenderLayer() == RenderLayer.TRANSLUCENT;
    }

    /** True when the SBO embeds per-state animation clips (drawn per frame, not baked). */
    public boolean isAnimated() {
        return renderTraits.animated();
    }

    /** The raw SBO-resolved render traits (no user-setting overrides applied). */
    public BlockRenderTraits getRenderTraits() {
        return renderTraits;
    }

    @Override
    public int getAtlasX() {
        return atlasX;
    }

    @Override
    public int getAtlasY() {
        return atlasY;
    }

    public float getHardness() {
        return hardness;
    }

    @Override
    public int getMaxStackSize() {
        return 64;
    }

    @Override
    public ItemCategory getCategory() {
        return ItemCategory.BLOCKS;
    }

    public float getVisualHeight(int layerCount) {
        return this == SNOW ? BlocksAbi.sbg_snow_height(layerCount) : 1.0f;
    }

    public float getVisualHeight() {
        return getVisualHeight(1);
    }

    public float getCollisionHeight(int layerCount) {
        return this == SNOW ? BlocksAbi.sbg_snow_height(layerCount) : height;
    }

    public float getCollisionHeight() {
        return getCollisionHeight(1);
    }

    public boolean isPlaceable() {
        return true;
    }

    public boolean isFlower() {
        return is(ContentAbi.SBG_FLOWER);
    }

    /**
     * True for the blocks whose cell is full of water: water itself, and seaweed and kelp, which stand in a full
     * (source) cell of it. Whatever asks "is this water?" about a place - swimming, currents, fish, the view under water - asks this;
     * comparing with {@link #WATER} asks whether there is nothing but water.
     */
    public boolean holdsWater() {
        return is(ContentAbi.SBG_HOLDS_WATER);
    }

    /** Soil a sapling may be planted on and grow from. */
    public boolean isSoil() {
        return com.stonebreak.abi.WorldAbi.sbg_block_is_soil(com.stonebreak.assets.GameContent.handle(), getId()) > 0;
    }

    public boolean isSapling() {
        return com.stonebreak.abi.WorldAbi.sbg_block_is_sapling(com.stonebreak.assets.GameContent.handle(), getId()) > 0;
    }

    /** True for the plants that stand in water ({@code blocks.waterplants.WaterPlants}). */
    public boolean growsInWater() {
        return is(ContentAbi.SBG_GROWS_IN_WATER);
    }

    /**
     * True for the plants arrows, bolts and spells fly through rather than stop at: tall grass,
     * flowers, dead and blueberry bushes, saplings, wheat, seaweed, kelp — cross-pane plants with no collision.
     */
    public boolean passesProjectiles() {
        return is(ContentAbi.SBG_PASSES_SHOTS);
    }

    /**
     * True for stair blocks: shaped (non-cube) SBO models that carry a facing
     * in their per-block state string and collide as a stepped profile rather
     * than a full cell.
     */
    public boolean isStairs() {
        return is(ContentAbi.SBG_STAIRS);
    }

    /** True for slabs ({@code *_slab}): the lower half of the cell. A new slab SBO only has to follow the naming. */
    public boolean isSlab() {
        return is(ContentAbi.SBG_SLAB);
    }

    /**
     * True for walls ({@code *_wall}): the half of the cell away from the placer, full height, turned by the
     * generic facing ({@link SboFacing}). Corner walls are walls too. A new wall SBO only has to follow the naming.
     */
    public boolean isWall() {
        return is(ContentAbi.SBG_WALL);
    }

    /**
     * True for corner walls ({@code *_corner_wall}): two walls meeting in an L, whose open quarter turns
     * toward the placer ({@link SboFacing#placedFacing(BlockType, float, float)}).
     */
    public boolean isCornerWall() {
        return is(ContentAbi.SBG_CORNER_WALL);
    }

    /** True for the blocks whose boxes fill only part of the cell: slabs, walls and corner walls. */
    public boolean isPartialBlock() {
        return is(ContentAbi.SBG_SLAB | ContentAbi.SBG_WALL);
    }

    /**
     * True for the blocks that take exactly half of their cell, so that another can take the other half
     * ({@link com.stonebreak.blocks.slabs.HalfCell}): slabs and straight walls. A corner wall leaves a quarter.
     */
    public boolean fillsHalf() {
        return isPartialBlock() && !isCornerWall();
    }

    /**
     * True for the blocks that collide, are aimed at and are stood on by the upward faces of their
     * model, turned to their facing ({@link com.stonebreak.blocks.stairs.StairShape}): stairs, slabs and walls.
     */
    public boolean collidesByModel() {
        return isStairs() || isPartialBlock();
    }

    /**
     * True for log/trunk blocks — the blocks that anchor leaf canopies. A leaf is
     * "supported" (won't decay) while it remains connected to one of these.
     */
    public boolean isLog() {
        return is(ContentAbi.SBG_LOG);
    }

    /**
     * True for foliage blocks subject to decay when detached from a log.
     */
    public boolean isLeaves() {
        return is(ContentAbi.SBG_LEAVES);
    }

    /**
     * True when this block can hold up a placed torch (issue #247). Full-cube
     * solids only: foliage decays away (leaves never support a torch) and the
     * door's panel swings on its state change (the type never changes, so a
     * torch mounted on it would hang off the moved panel), and a torch over or
     * beside a slab or wall would hang in the half cell it leaves open. The raw
     * {@link #isSolid()} flag still governs the pop sweep's "cell still holds
     * things up" early-return and the apply gate — only the placement-time
     * support tests use this predicate.
     */
    public boolean canHoldTorch() {
        return is(ContentAbi.SBG_HOLDS_TORCH);
    }

    /** True when how high it is depends on its cell: its snow, its facing or its neighbours ({@link BlockShape}). */
    public boolean isShaped() {
        return is(ContentAbi.SBG_SHAPED);
    }

    /** True when it fills its cell and draws as a cube by the rules that need no renderer. */
    public boolean isUnitCube() {
        return is(ContentAbi.SBG_UNIT_CUBE);
    }

    /** True when its SBO asks for the generic facing ({@link SboFacing}). */
    public boolean facesPlacer() {
        return is(ContentAbi.SBG_FACES_PLACER);
    }

    /** True when a state of its SBO, as it is now, has a clip ({@link #isAnimated} is as it was at the start). */
    public boolean hasClips() {
        return is(ContentAbi.SBG_HAS_CLIPS);
    }

    /** Its SBO's object id, e.g. {@code "stonebreak:dirt"}; null for air. */
    public String objectId() {
        return objectId;
    }

    @Override
    public String toString() {
        return enumName;
    }
}

