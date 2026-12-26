package com.stonebreak.blocks;

import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.format.sbo.SBOFormat;
import com.openmason.engine.voxel.RenderLayer;
import com.openmason.engine.voxel.IBlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemCategory;
import com.stonebreak.config.Settings;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Defines all block types in the game.
 *
 * <p><strong>Registry-backed.</strong> The SBO-backed blocks
 * (STONE, GRASS, ...) pull all their data — id, hardness, atlas coords,
 * solid/breakable flags, render pass and transparency
 * ({@link BlockRenderTraits}) — from {@link BlockRegistry} at class-init
 * time. The SBO files under {@code sbo/blocks/} are the single source of truth.
 *
 * <p>{@code AIR} and {@code WATER} are hardcoded sentinels: AIR has no SBO
 * (it's the empty-space null), and WATER has engine-side physics that
 * references the constant directly. Both must exist regardless of what's on
 * disk.
 *
 * <p>SBO files dropped into {@code sbo/blocks/} are auto-registered as
 * {@link BlockType} instances accessible via {@link #getById(int)},
 * {@link #getByName(String)}, {@link #valueOf(String)}, and {@link #values()}
 * — no enum / static-field declaration needed.
 *
 * <p>API mirrors {@link Enum}: {@link #values()}, {@link #valueOf(String)},
 * {@link #name()} all behave as the original enum did.
 */
public final class BlockType implements Item, IBlockType {

    // ----- Registry storage. Initialized FIRST so the static initializer
    //       blocks below can populate them. ---------------------------------

    private static final Map<String, BlockType> BY_NAME = new LinkedHashMap<>();
    private static final Map<Integer, BlockType> BY_ID = new LinkedHashMap<>();
    /**
     * Stable lookup from SBO {@code objectId} (e.g. {@code "stonebreak:dirt"})
     * to the corresponding {@link BlockType}. Populated whenever a block is
     * registered from an SBO source. Used by recipe loading and any other
     * caller that holds an objectId rather than a numericId.
     */
    private static final Map<String, BlockType> BY_OBJECT_ID = new LinkedHashMap<>();

    // Eagerly load the SBO registry before any static-final assignments
    // below. Idempotent — if BlockRegistry was already loaded by another
    // path, this is a no-op.
    static {
        BlockRegistry.getInstance().ensureLoaded();
    }

    // ----- Hardcoded sentinels (no SBO exists for these). -----------------

    public static final BlockType AIR = createSentinel("AIR", 0, "Air", false, false, -1, -1, 0.0f, null,
            new BlockRenderTraits(RenderLayer.OPAQUE, true, false));
    public static final BlockType WATER = createSentinel("WATER", 8, "Water", false, false, 9, 0, 0.0f, "stonebreak:water",
            new BlockRenderTraits(RenderLayer.TRANSLUCENT, true, false));

    // ----- SBO-backed blocks. Data comes from the gameProperties block of
    //       each SBO under sbo/blocks/. The objectId arg below is what's
    //       embedded in the SBO manifest; the second arg is the constant's
    //       SCREAMING_CASE name used by valueOf/name(). ---------------------

    public static final BlockType GRASS = fromRegistry("stonebreak:grass", "GRASS");
    public static final BlockType DIRT = fromRegistry("stonebreak:dirt", "DIRT");
    public static final BlockType STONE = fromRegistry("stonebreak:stone", "STONE");
    public static final BlockType BEDROCK = fromRegistry("stonebreak:bedrock", "BEDROCK");
    public static final BlockType WOOD = fromRegistry("stonebreak:wood", "WOOD");
    public static final BlockType LEAVES = fromRegistry("stonebreak:leaves", "LEAVES");
    public static final BlockType SAND = fromRegistry("stonebreak:sand", "SAND");
    public static final BlockType COAL_ORE = fromRegistry("stonebreak:coal_ore", "COAL_ORE");
    public static final BlockType IRON_ORE = fromRegistry("stonebreak:iron_ore", "IRON_ORE");
    // Metal ores placed as veins by world/generation/features/OreGenerator: copper anywhere,
    // tin near the surface, silver and gold deep down.
    public static final BlockType COPPER_ORE = fromRegistry("stonebreak:copper_ore", "COPPER_ORE");
    public static final BlockType TIN_ORE = fromRegistry("stonebreak:tin_ore", "TIN_ORE");
    public static final BlockType SILVER_ORE = fromRegistry("stonebreak:silver_ore", "SILVER_ORE");
    public static final BlockType GOLD_ORE = fromRegistry("stonebreak:gold_ore", "GOLD_ORE");
    public static final BlockType RED_SAND = fromRegistry("stonebreak:red_sand", "RED_SAND");
    public static final BlockType MAGMA = fromRegistry("stonebreak:magma", "MAGMA");
    public static final BlockType CRYSTAL = fromRegistry("stonebreak:crystal", "CRYSTAL");
    // SBO objectId historically uses "sand_stone" / "red_sand_stone" but the
    // game-side constant name is SANDSTONE / RED_SANDSTONE — explicit mapping.
    public static final BlockType SANDSTONE = fromRegistry("stonebreak:sand_stone", "SANDSTONE");
    public static final BlockType RED_SANDSTONE = fromRegistry("stonebreak:red_sand_stone", "RED_SANDSTONE");
    public static final BlockType ROSE = fromRegistry("stonebreak:rose", "ROSE");
    public static final BlockType DANDELION = fromRegistry("stonebreak:dandelion", "DANDELION");
    public static final BlockType SNOWY_DIRT = fromRegistry("stonebreak:snowy_dirt", "SNOWY_DIRT");
    public static final BlockType PINE_LEAVES = fromRegistry("stonebreak:pine_leaves", "PINE_LEAVES");
    // SBO objectId is "pine_wood_log" but the constant is PINE.
    public static final BlockType PINE = fromRegistry("stonebreak:pine_wood_log", "PINE");
    public static final BlockType ICE = fromRegistry("stonebreak:ice", "ICE");
    public static final BlockType SNOW = fromRegistry("stonebreak:snow", "SNOW");
    public static final BlockType WOOL = fromRegistry("stonebreak:wool", "WOOL");
    public static final BlockType WORKBENCH = fromRegistry("stonebreak:workbench", "WORKBENCH");
    public static final BlockType FURNACE = fromRegistry("stonebreak:furnace", "FURNACE");
    public static final BlockType WOOD_PLANKS = fromRegistry("stonebreak:wood_planks", "WOOD_PLANKS");
    public static final BlockType PINE_WOOD_PLANKS = fromRegistry("stonebreak:pine_wood_planks", "PINE_WOOD_PLANKS");
    public static final BlockType ELM_WOOD_LOG = fromRegistry("stonebreak:elm_wood_log", "ELM_WOOD_LOG");
    public static final BlockType ELM_WOOD_PLANKS = fromRegistry("stonebreak:elm_wood_planks", "ELM_WOOD_PLANKS");
    public static final BlockType ELM_LEAVES = fromRegistry("stonebreak:elm_leaves", "ELM_LEAVES");
    // Swamp biome blocks: cypress trees (world/generation/trees/CypressTree) grow only in
    // SWAMP on SWAMPY_GRASS; saplings grow via world/growth/SaplingGrowthSystem.
    public static final BlockType CYPRESS_LOG = fromRegistry("stonebreak:cypress_log", "CYPRESS_LOG");
    public static final BlockType CYPRESS_LEAVES = fromRegistry("stonebreak:cypress_leaves", "CYPRESS_LEAVES");
    public static final BlockType CYPRESS_SAPLING = fromRegistry("stonebreak:cypress_sapling", "CYPRESS_SAPLING");
    public static final BlockType SWAMPY_GRASS = fromRegistry("stonebreak:swampy_grass", "SWAMPY_GRASS");
    // Dry oak set ("The Shade"): gnarled, nearly bare DryOakTree shapes, grown by the native generator
    // (features.cpp dryOakTree) and from saplings via world/growth/SaplingGrowthSystem.
    public static final BlockType DRY_GRASS = fromRegistry("stonebreak:dry_grass", "DRY_GRASS");
    public static final BlockType DRY_OAK_LOG = fromRegistry("stonebreak:dry_oak_log", "DRY_OAK_LOG");
    public static final BlockType DRY_OAK_LEAVES = fromRegistry("stonebreak:dry_oak_leaves", "DRY_OAK_LEAVES");
    public static final BlockType DRY_OAK_PLANKS = fromRegistry("stonebreak:dry_oak_planks", "DRY_OAK_PLANKS");
    public static final BlockType DRY_OAK_SAPLING = fromRegistry("stonebreak:dry_oak_sapling", "DRY_OAK_SAPLING");
    public static final BlockType COBBLESTONE = fromRegistry("stonebreak:cobblestone", "COBBLESTONE");
    public static final BlockType GRAVEL = fromRegistry("stonebreak:gravel", "GRAVEL");
    public static final BlockType CLAY = fromRegistry("stonebreak:clay", "CLAY");
    public static final BlockType COBBLED_RED_SANDSTONE = fromRegistry("stonebreak:cobbled_red_sandstone", "COBBLED_RED_SANDSTONE");
    public static final BlockType COBBLED_SANDSTONE = fromRegistry("stonebreak:cobbled_sandstone", "COBBLED_SANDSTONE");
    // Brick / stone-brick building blocks (SBO: bricks_block / stone_bricks) —
    // solid stone-family blocks (SBO material "stone", so pickaxes speed them up).
    public static final BlockType BRICKS_BLOCK = fromRegistry("stonebreak:bricks_block", "BRICKS_BLOCK");
    public static final BlockType STONE_BRICKS = fromRegistry("stonebreak:stone_bricks", "STONE_BRICKS");
    // Limestone: natural stone generated in cavern formations, cave coatings, pockets and
    // beds by world/generation/features/LimestoneGenerator.
    public static final BlockType LIMESTONE = fromRegistry("stonebreak:limestone", "LIMESTONE");
    // Limestone stalagmite: 1-3 blocks tall, size in the anchor cell's state, cells above hold
    // an empty "upper" state. Rules in blocks/stalagmite/Stalagmite.
    public static final BlockType LIMESTONE_STALAGMITE = fromRegistry("stonebreak:limestone_stalagmite", "LIMESTONE_STALAGMITE");
    public static final BlockType WILDGRASS = fromRegistry("stonebreak:wildgrass", "WILDGRASS");
    // Animated door (SBO 1.6 per-state clips); interaction special-cased in
    // InputHandler, rendered dynamically by AnimatedBlockRenderer.
    public static final BlockType OAK_DOOR = fromRegistry("stonebreak:oak_door", "OAK_DOOR");
    // Stairs: non-cube SBO models, oriented at placement (see
    // com.stonebreak.blocks.stairs.StairState) and baked into the chunk mesh
    // from a pre-rotated stamp per facing.
    public static final BlockType OAK_STAIRS = fromRegistry("stonebreak:oak_stairs", "OAK_STAIRS");
    public static final BlockType ELM_STAIRS = fromRegistry("stonebreak:elm_stairs", "ELM_STAIRS");
    public static final BlockType PINE_STAIRS = fromRegistry("stonebreak:pine_stairs", "PINE_STAIRS");
    public static final BlockType DRY_OAK_STAIRS = fromRegistry("stonebreak:dry_oak_stairs", "DRY_OAK_STAIRS");
    // Torch: placed by the stonebreak:torch ITEM (see blocks/torch/TorchBlock),
    // Ground/Side states with looping flicker clips drawn by
    // AnimatedBlockRenderer; emits a pulsing point light (rendering/lighting).
    public static final BlockType TORCH_PLACED = fromRegistry("stonebreak:torch_placed", "TORCH_PLACED");
    // Cactus: sparse desert feature (world/generation/features/CactusGenerator) that
    // stacks per-cell; the lower cell's top face is culled when a cactus sits above
    // (Renderer instance cull policy) and contact rules live in blocks/cactus/.
    public static final BlockType CACTUS = fromRegistry("stonebreak:cactus", "CACTUS");
    // Blueberry bush: cross-pane plant whose SBO carries one state per growth stage (see
    // blocks/blueberrybush/BlueberryBushState). Grows via world/growth/BlueberryBushGrowthSystem;
    // a ripe bush is picked with right-click and goes back to Mature instead of breaking.
    public static final BlockType BLUEBERRY_BUSH = fromRegistry("stonebreak:blueberry_bush", "BLUEBERRY_BUSH");
    // Dead bush: cross-pane plant, scattered sparsely on desert / red sand desert sand by the native
    // worldgen (native/src/features.cpp, SBW_DEAD_BUSH).
    public static final BlockType DEAD_BUSH = fromRegistry("stonebreak:dead_bush", "DEAD_BUSH");
    /** Cooks raw meat put on it; a goblin camp gathers round one (blocks.campfire). */
    public static final BlockType CAMPFIRE = fromRegistry("stonebreak:campfire", "CAMPFIRE");
    /** Twenty-seven slots of storage (blocks.container.ChestState). */
    public static final BlockType CHEST = fromRegistry("stonebreak:chest", "CHEST");
    /** Goblin camp structures (mobs.goblin.camp.CampBuilder). */
    public static final BlockType BEDROLL = fromRegistry("stonebreak:bedroll", "BEDROLL");
    /** A single bed: slept in at night to skip to morning (network.server.SleepCoordinator). */
    public static final BlockType BED = fromRegistry("stonebreak:bed", "BED");
    public static final BlockType MEAT_RACK = fromRegistry("stonebreak:meat_rack", "MEAT_RACK");
    public static final BlockType PALISADE = fromRegistry("stonebreak:palisade", "PALISADE");
    /** A Dire Vulture nest, laid three by three; breaking the middle one ends the nest (mobs.vulture.nest). */
    public static final BlockType VULTURE_NEST = fromRegistry("stonebreak:vulture_nest", "VULTURE_NEST");

    // ----- Promote any SBO entries that didn't match a static-final field
    //       above. New SBOs dropped into sbo/blocks/ become BlockType
    //       instances here, so getById/values()/getByName see them. --------

    static {
        for (BlockRegistry.BlockEntry entry : BlockRegistry.getInstance().all()) {
            String enumName = BlockRegistry.sboNameToEnumName(entry.objectId());
            if (BY_NAME.containsKey(enumName) || BY_ID.containsKey(entry.numericId())) {
                continue; // already represented by a sentinel or a static-final field
            }
            SboGameplay.GameProperties gp = entry.properties();
            BlockType bt = new BlockType(
                    enumName, gp.numericId(), entry.displayName(),
                    gp.solid(), gp.breakable(), gp.atlasX(), gp.atlasY(), gp.hardness(),
                    BlockRenderTraits.from(entry));
            registerInternal(bt);
            BY_OBJECT_ID.put(entry.objectId(), bt);
        }
    }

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

    // ----- Instance fields (immutable) -----

    private final String enumName;
    private final int id;
    private final String name;
    private final boolean solid;
    private final boolean breakable;
    private final int atlasX;
    private final int atlasY;
    private final float hardness;
    /** Render pass + occlusion behaviour, resolved from the SBO (see {@link BlockRenderTraits}). */
    private final BlockRenderTraits renderTraits;
    private final boolean slab;
    private final boolean wall;
    private final boolean cornerWall;

    private BlockType(String enumName, int id, String name, boolean solid, boolean breakable,
                      int atlasX, int atlasY, float hardness, BlockRenderTraits renderTraits) {
        this.enumName = enumName;
        this.id = id;
        this.name = name;
        this.solid = solid;
        this.breakable = breakable;
        this.atlasX = atlasX;
        this.atlasY = atlasY;
        this.hardness = hardness;
        this.renderTraits = renderTraits == null ? BlockRenderTraits.OPAQUE_CUBE : renderTraits;
        this.slab = enumName.endsWith("_SLAB");
        this.wall = enumName.endsWith("_WALL");
        this.cornerWall = enumName.endsWith("_CORNER_WALL");
    }

    /**
     * Build a sentinel BlockType (no backing SBO). Used for AIR and WATER —
     * blocks whose data is engine-defined rather than asset-defined.
     */
    private static BlockType createSentinel(String enumName, int id, String name, boolean solid, boolean breakable,
                                            int atlasX, int atlasY, float hardness, String objectId,
                                            BlockRenderTraits renderTraits) {
        BlockType bt = new BlockType(enumName, id, name, solid, breakable, atlasX, atlasY, hardness, renderTraits);
        registerInternal(bt);
        if (objectId != null) {
            BY_OBJECT_ID.put(objectId, bt);
        }
        return bt;
    }

    /**
     * Build a BlockType by reading data from a registered SBO. Throws if the
     * SBO is missing — startup fails loudly rather than silently using stale
     * defaults.
     */
    private static BlockType fromRegistry(String objectId, String enumName) {
        BlockRegistry.BlockEntry entry = BlockRegistry.getInstance().get(objectId)
                .orElseThrow(() -> new IllegalStateException(
                        "BlockType." + enumName + " requires SBO '" + objectId
                                + "' but none is registered. Check sbo/blocks/."));
        SboGameplay.GameProperties gp = entry.properties();
        BlockType bt = new BlockType(
                enumName, gp.numericId(), entry.displayName(),
                gp.solid(), gp.breakable(), gp.atlasX(), gp.atlasY(), gp.hardness(),
                BlockRenderTraits.from(entry));
        registerInternal(bt);
        BY_OBJECT_ID.put(objectId, bt);
        return bt;
    }

    /**
     * Externally-callable register hook. Most SBO promotion happens in the
     * BlockType static initializer; this remains for future paths (e.g.
     * runtime mod loading) that need to add a block after class-init.
     * Idempotent — returns the existing instance if name or id collides.
     */
    public static synchronized BlockType register(String enumName, int id, String name,
                                                  boolean solid, boolean breakable,
                                                  int atlasX, int atlasY, float hardness,
                                                  BlockRenderTraits renderTraits) {
        BlockType existing = BY_NAME.get(enumName);
        if (existing != null) return existing;
        BlockType byIdExisting = BY_ID.get(id);
        if (byIdExisting != null) return byIdExisting;
        BlockType bt = new BlockType(enumName, id, name, solid, breakable, atlasX, atlasY, hardness, renderTraits);
        registerInternal(bt);
        return bt;
    }

    private static void registerInternal(BlockType bt) {
        BY_NAME.put(bt.enumName, bt);
        BY_ID.put(bt.id, bt);
    }

    // ----- Enum-compat static API -----

    public static BlockType[] values() {
        return BY_NAME.values().toArray(new BlockType[0]);
    }

    public static Collection<BlockType> all() {
        return Collections.unmodifiableCollection(BY_NAME.values());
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

    @Override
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
        if (this == SNOW) {
            return Math.min(1.0f, Math.max(0.125f, layerCount * 0.125f));
        }
        return 1.0f;
    }

    public float getVisualHeight() {
        return getVisualHeight(1);
    }

    public float getCollisionHeight(int layerCount) {
        if (this == SNOW) {
            return Math.min(1.0f, Math.max(0.125f, layerCount * 0.125f));
        }
        return solid ? 1.0f : 0.0f;
    }

    public float getCollisionHeight() {
        return getCollisionHeight(1);
    }

    public boolean isStackable() {
        return this == SNOW;
    }

    public boolean isPlaceable() {
        return true;
    }

    public boolean isFlower() {
        return this == ROSE || this == DANDELION || this == WILDGRASS || this == DEAD_BUSH;
    }

    /**
     * True for the plants arrows, bolts and spells fly through rather than stop at: tall grass,
     * flowers, dead and blueberry bushes, saplings — cross-pane plants with no collision.
     */
    public boolean passesProjectiles() {
        return isFlower() || this == BLUEBERRY_BUSH || this == CYPRESS_SAPLING || this == DRY_OAK_SAPLING;
    }

    /**
     * True for stair blocks: shaped (non-cube) SBO models that carry a facing
     * in their per-block state string and collide as a stepped profile rather
     * than a full cell.
     */
    public boolean isStairs() {
        return this == OAK_STAIRS || this == ELM_STAIRS || this == PINE_STAIRS || this == DRY_OAK_STAIRS;
    }

    /** True for slabs ({@code *_slab}): the lower half of the cell. A new slab SBO only has to follow the naming. */
    public boolean isSlab() {
        return slab;
    }

    /**
     * True for walls ({@code *_wall}): the half of the cell away from the placer, full height, turned by the
     * generic facing ({@link SboFacing}). Corner walls are walls too. A new wall SBO only has to follow the naming.
     */
    public boolean isWall() {
        return wall;
    }

    /**
     * True for corner walls ({@code *_corner_wall}): two walls meeting in an L, whose open quarter turns
     * toward the placer ({@link SboFacing#placedFacing(BlockType, float, float)}).
     */
    public boolean isCornerWall() {
        return cornerWall;
    }

    /** True for the blocks whose boxes fill only part of the cell: slabs, walls and corner walls. */
    public boolean isPartialBlock() {
        return slab || wall;
    }

    /**
     * True for the blocks that take exactly half of their cell, so that another can take the other half
     * ({@link com.stonebreak.blocks.slabs.HalfCell}): slabs and straight walls. A corner wall leaves a quarter.
     */
    public boolean fillsHalf() {
        return slab || (wall && !cornerWall);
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
        return this == WOOD || this == PINE || this == ELM_WOOD_LOG || this == CYPRESS_LOG || this == DRY_OAK_LOG;
    }

    /**
     * True for foliage blocks subject to decay when detached from a log.
     */
    public boolean isLeaves() {
        return this == LEAVES || this == PINE_LEAVES || this == ELM_LEAVES || this == CYPRESS_LEAVES
            || this == DRY_OAK_LEAVES;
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
        return solid && !isLeaves() && !isPartialBlock() && this != OAK_DOOR;
    }

    /**
     * Texture atlas coordinates for the given face. Hardcoded for the legacy
     * 35 blocks; returns the default atlas coords for SBO-only blocks (the
     * SBO handles per-face texturing for those).
     */
    public float[] getTextureCoords(Face face) {
        if (this == GRASS) {
            if (face == Face.TOP) return new float[]{0, 0};
            if (face == Face.BOTTOM) return new float[]{2, 0};
            return new float[]{1, 0};
        }
        if (this == WOOD) {
            if (face == Face.TOP || face == Face.BOTTOM) return new float[]{6, 0};
            return new float[]{5, 0};
        }
        if (this == SANDSTONE) {
            if (face == Face.TOP || face == Face.BOTTOM) return new float[]{5, 1};
            return new float[]{7, 1};
        }
        if (this == RED_SANDSTONE) {
            if (face == Face.TOP || face == Face.BOTTOM) return new float[]{6, 1};
            return new float[]{8, 1};
        }
        if (this == SNOWY_DIRT) {
            if (face == Face.TOP) return new float[]{0, 2};
            if (face == Face.BOTTOM) return new float[]{2, 0};
            return new float[]{1, 2};
        }
        if (this == PINE) {
            if (face == Face.BOTTOM) return new float[]{2, 0};
            return new float[]{2, 2};
        }
        if (this == WORKBENCH) {
            if (face == Face.TOP) return new float[]{6, 2};
            if (face == Face.BOTTOM) return new float[]{2, 0};
            return new float[]{7, 2};
        }
        if (this == ELM_WOOD_LOG) {
            if (face == Face.TOP || face == Face.BOTTOM) return new float[]{4, 3};
            return new float[]{7, 3};
        }
        return new float[]{atlasX, atlasY};
    }

    @Override
    public String toString() {
        return enumName;
    }
}
