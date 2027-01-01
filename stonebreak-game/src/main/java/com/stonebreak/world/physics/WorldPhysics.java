package com.stonebreak.world.physics;

import com.openmason.engine.physics.FluidSample;
import com.openmason.engine.physics.PhysicsBody;
import com.openmason.engine.physics.PhysicsIntegrator;
import com.openmason.engine.physics.PhysicsWorld;
import com.openmason.engine.physics.RayHit;
import com.stonebreak.util.BlockPos;
import com.stonebreak.blocks.BlockFacing;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.anim.AnimatedBlockShapes;
import com.stonebreak.blocks.multipart.MultipartRegistry;
import com.stonebreak.blocks.multipart.MultipartShape;
import com.stonebreak.blocks.stairs.StairShape;
import com.stonebreak.blocks.stalagmite.Stalagmite;
import com.stonebreak.blocks.stalagmite.StalagmiteShape;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.blocks.waterSystem.WaterHeightUtil;
import com.stonebreak.world.World;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.world.chunk.ChunkWaterLayer;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.BlockIds;
import com.stonebreak.world.voxel.VoxelLayers;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Stonebreak's side of the engine physics (Open Mason {@code cp_*}, OpenMason #117): what each
 * block IS to physics, fed to one native {@link PhysicsWorld} per {@link World}.
 *
 * <p><b>Shapes.</b> A cell's shape follows the same rules {@link com.stonebreak.blocks.BlockShape}
 * states: snow answers its layer height, stairs, slabs and walls the boxes of their model
 * (so a body meets the tread it is really on), stalagmites the tiers of their model, a neighbour-shaped nest the boxes
 * it has among its neighbours, every other block its collision height — all
 * {@link #SOLID} and {@link #PICK}. Blocks without collision but with something to aim at (flowers,
 * grass) are {@link #PICK} only, and {@link #SHOT} too unless a projectile cuts through them
 * ({@link BlockType#passesProjectiles()}: grass, flowers, saplings). Animated cells (doors, torches) collide only as {@link #DOOR_CELL}
 * (mobs and drops) and are aimed at and walked into through their posed model boxes —
 * {@link #PANEL} for doors, {@link #MODEL_PICK} for torches — kept as dynamic boxes. Shapes below a
 * full block (snow below 8 layers) are {@code SHAPE_PARTIAL}: the player climbs them up to a
 * full block. Stairs, slabs and walls are not: their treads are each a normal half-block step. Leaves and logs also
 * carry {@link #LEAVES} / {@link #LOG}, for the leaf-decay flood (no collision mask includes them).
 *
 * <p><b>Fluids.</b> Water cells carry their surface height ({@link WaterHeightUtil}) and the force
 * of their current ({@code bodies.cpp}).
 *
 * <p><b>Cache.</b> The engine pulls cells through {@link #fill} one 16³ brick (an eighth of a cube) at a
 * time and keeps them; {@link #fill} reads the bricks from the native voxel world in one
 * {@code CubeWorld.readBox} ({@code cv_read_box}: known air reads as air, a brick touching unknown cells is
 * not loaded and not cached). The world calls the {@code invalidate*} methods wherever a block, state, snow
 * layer or water level changes and when cubes install, re-mesh (population) or unload. Invalidation is lazy
 * and cheap.
 *
 * <p><b>Coordinates (OpenMason #142).</b> Cells are {@code long}; positions stay {@code float} in the game
 * (Phase 4 converts them) and widen to {@code double} at the engine boundary. The frame origin stays 0.
 *
 * <p><b>Threads.</b> Owned by the thread that simulates the world (the client's main thread, the
 * server's tick thread); invalidation is safe from anywhere.
 */
public final class WorldPhysics implements AutoCloseable {


    // ---- categories (cell shapes and dynamic boxes) -----------------------------------------
    /** Collides with every body. */
    public static final int SOLID = WorldAbi.SBG_BODY_SOLID;
    /** Something to aim at: picking rays and line of sight stop here. */
    public static final int PICK = WorldAbi.SBG_BODY_PICK;
    /** An animated block's cell: mobs and drops treat it as a block, the player and rays use its model. */
    public static final int DOOR_CELL = WorldAbi.SBG_BODY_DOOR_CELL;
    /** A door's posed model box: the player walks into it, rays stop at it. */
    public static final int PANEL = WorldAbi.SBG_BODY_PANEL;
    /** A torch's model box: aimed at, never walked into. */
    public static final int MODEL_PICK = WorldAbi.SBG_BODY_MODEL;
    /** A static scene collider (the battle-test arena): walls and sight blockers, not blocks to target. */
    public static final int SCENE = WorldAbi.SBG_BODY_SCENE;
    /** Foliage that decays when cut off from a log (leaf decay floods through LEAVES | LOG cells). */
    public static final int LEAVES = WorldAbi.SBG_BODY_LEAVES;
    /** A trunk: what holds a canopy up. */
    public static final int LOG = WorldAbi.SBG_BODY_LOG;
    /**
     * A cell without collision that still stops a projectile (a bed, a campfire); every collidable
     * cell already does as {@link #SOLID}. Plants a shot cuts through carry neither.
     */
    public static final int SHOT = WorldAbi.SBG_BODY_SHOT;

    /** Fluid category of water. */
    public static final int WATER = WorldAbi.SBG_FLUID_WATER;

    // ---- masks ---------------------------------------------------------------------------
    public static final int PLAYER_MASK = WorldAbi.SBG_STOPS_PLAYER;
    public static final int MOB_MASK = WorldAbi.SBG_STOPS_MOB;
    public static final int DROP_MASK = WorldAbi.SBG_STOPS_MOB;
    /** Block picking and placement: anything with a surface to aim at. */
    public static final int PICK_MASK = WorldAbi.SBG_STOPS_PICK;
    /** Line of sight (cameras, hitscan): what can be aimed at, and scene colliders. */
    public static final int SIGHT_MASK = WorldAbi.SBG_STOPS_SIGHT;
    /**
     * What a projectile stops at: any block but the plants it cuts through (tall grass, flowers,
     * saplings), door cell, model or scene collider.
     */
    public static final int PROJECTILE_MASK = WorldAbi.SBG_STOPS_PROJECTILE;
    /** {@link #SIGHT_MASK}, but through those plants: how far a shot flies (aiming, hitscan) and a mob sees. */
    public static final int SIGHT_THROUGH_PLANTS_MASK = WorldAbi.SBG_STOPS_SHOT;

    /** The player climbs anything up to half a block, partial shapes (snow, treads) up to a full block. */
    public static final float PLAYER_STEP = com.stonebreak.abi.PlayerAbi.SBG_PLAYER_STEP;
    public static final float PLAYER_PARTIAL_STEP = com.stonebreak.abi.PlayerAbi.SBG_PLAYER_PARTIAL_STEP;

    private static final int BRICK_SHIFT = 4;
    /** 2048 bricks = 2048 chunk sections per world, a few MiB with uniform bricks folded. */
    private static final int CACHE_BRICKS = 2048;
    /** A safety resync of the model boxes every this many syncs, whatever the version says. */
    private static final int FULL_SYNC_EVERY = 32;

    private final World world;
    private final PhysicsWorld engine;

    /** What the blocks are to the physics ({@code sbg_bodies}): it fills {@link #engine}'s cache. */
    private final MemorySegment bodies;

    // Model boxes of animated blocks (owner thread).
    private final Map<BlockPos, ModelBox> modelBoxes = new HashMap<>();
    private int seenAnimatedVersion = -1;
    private int syncsSinceFull;

    // Scratch.
    private final FluidSample sample = new FluidSample();

    private static final class ModelBox {
        int id;
        BlockType type;
        String state;
    }

    private WorldPhysics(World world, boolean throughAccessors) {
        this.world = world;
        MemorySegment own = throughAccessors || world.handle() == null ? MemorySegment.NULL : world.handle();
        MemorySegment made = WorldAbi.sbg_bodies_create(GameContent.handle(), own);
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        this.bodies = made.reinterpret(Arena.ofAuto(), WorldAbi::sbg_bodies_destroy);
        this.engine = own.address() == 0 ? PhysicsWorld.create(this::fill, BRICK_SHIFT, CACHE_BRICKS, 0)
            : PhysicsWorld.create(WorldAbi.sbg_bodies_filler(), bodies, BRICK_SHIFT, CACHE_BRICKS, 0);
        WorldAbi.sbg_bodies_bind(bodies, engine.nativeHandle());
        // Static scene colliders (the battle-test arena): never change, registered once.
        for (float[] b : world.getStaticCollisionBoxes(new Vector3f(), Float.MAX_VALUE)) {
            engine.addBox(b[0], b[1], b[2], b[3], b[4], b[5], SOLID | SCENE, 0, 0L);
        }
    }

    /** A physics world for {@code world}. Throws when Cenda physics is unavailable (no fallback). */
    public static WorldPhysics create(World world) {
        return new WorldPhysics(world, false);
    }

    /**
     * A physics world that reads cells through the world's public accessors ({@code getBlockAt},
     * {@code getBlockStateAt}, {@code getSnowHeight}, {@code getWaterLevelAt}) and treats every
     * region as loaded — for worlds without chunk storage behind them (unit-test stubs). Slower
     * per fill than {@link #create}, identical answers.
     */
    public static WorldPhysics overAccessors(World world) {
        return new WorldPhysics(world, true);
    }

    /** Accessor-backed physics for worlds that have none of their own (stubs), one per world. */
    private static final Map<World, WorldPhysics> DETACHED = new java.util.WeakHashMap<>();

    /**
     * The physics of {@code world}: its own ({@link World#physics()}), or — for a world without one
     * (a unit-test stub) — an {@link #overAccessors} instance kept for that world.
     */
    public static WorldPhysics of(World world) {
        WorldPhysics own = world.physics();
        if (own != null) {
            return own;
        }
        synchronized (DETACHED) {
            return DETACHED.computeIfAbsent(world, WorldPhysics::overAccessors);
        }
    }

    /** The engine world, for callers that drive bodies or rays directly. */
    public PhysicsWorld engine() {
        return engine;
    }

    @Override
    public void close() {
        engine.close();
    }

    /**
     * The cells of a world that has none of its own (a unit-test stub), through what it answers; every one of them counts as loaded. A world's own
     * are read in C++.
     */
    private boolean fill(long x0, long y0, long z0, int sx, int sy, int sz, short[] shapes, short[] fluids) {
        try (Arena arena = Arena.ofConfined()) {
            int cells = sx * sy * sz;
            MemorySegment s = arena.allocate(ValueLayout.JAVA_SHORT, cells), f = arena.allocate(ValueLayout.JAVA_SHORT, cells);
            WorldCells.of(world).lend(lent -> GameLibrary.check(WorldAbi.sbg_bodies_fill(bodies, lent, x0, y0, z0, sx, sy, sz, s, f)));
            MemorySegment.copy(s, ValueLayout.JAVA_SHORT, 0, shapes, 0, cells);
            MemorySegment.copy(f, ValueLayout.JAVA_SHORT, 0, fluids, 0, cells);
            return true;
        }
    }

    // ---- invalidation (any thread) ----------------------------------------------------------

    /**
     * A block (or its state) changed: the cell, the neighbours whose water flow reads it, and the
     * column a stalagmite of up to {@link Stalagmite#MAX_SIZE} cells can share with it.
     */
    public void invalidateBlock(long x, long y, long z) {
        WorldAbi.sbg_physics_touched(engine.nativeHandle(), WorldAbi.SBG_TOUCHED_BLOCK, x, y, z);
    }

    /** A water level changed: the cell and the horizontal neighbours whose flow reads it. */
    public void invalidateWater(long x, long y, long z) {
        WorldAbi.sbg_physics_touched(engine.nativeHandle(), WorldAbi.SBG_TOUCHED_WATER, x, y, z);
    }

    /** Hot reload: any block's shape may be another one now. */
    public void blockShapesReloaded() {
        engine.invalidateAll();
    }

    /** A cell's own shape changed (a snow layer). */
    public void invalidateCell(long x, long y, long z) {
        WorldAbi.sbg_physics_touched(engine.nativeHandle(), WorldAbi.SBG_TOUCHED_CELL, x, y, z);
    }

    /** A whole cube arrived, left, was replaced or re-meshed (one cell of margin: water flow reads across). */
    public void invalidateCube(long cx, long cy, long cz) {
        WorldAbi.sbg_physics_touched(engine.nativeHandle(), WorldAbi.SBG_TOUCHED_CUBE, cx, cy, cz);
    }

    // ---- model boxes of animated blocks ------------------------------------------------------

    /**
     * Brings the door panels and torch models up to date with the world's animated blocks. Cheap
     * when nothing changed (the registry's version says so); every query wrapper below calls it.
     */
    public void syncModelBoxes() {
        AnimatedBlockRegistry registry = world.getAnimatedBlockRegistry();
        if (registry == null) {
            return;
        }
        int version = registry.version();
        boolean full = ++syncsSinceFull >= FULL_SYNC_EVERY;
        if (version == seenAnimatedVersion && !full) {
            return;
        }
        seenAnimatedVersion = version;
        syncsSinceFull = 0;
        for (BlockPos pos : registry.positions()) {
            BlockType type = world.getBlockAt(pos.x(), pos.y(), pos.z());
            ModelBox current = modelBoxes.get(pos);
            if (!AnimatedBlockRegistry.isAnimatedType(type)) {
                continue;
            }
            // Raw: a turn (facing) or a new animation state (block meta) moves the model box too.
            String state = world.getRawBlockStateAt(pos.x(), pos.y(), pos.z());
            if (current != null && current.type == type && Objects.equals(current.state, state)) {
                continue;
            }
            float[] b = AnimatedBlockShapes.worldAabb(world, pos.x(), pos.y(), pos.z(), type);
            if (b == null) {
                continue;
            }
            // Torches and other non-solid models (the campfire) are aimed at, never walked into.
            int category = TorchBlock.isTorch(type) || !type.isSolid() ? MODEL_PICK : PANEL;
            if (current == null) {
                current = new ModelBox();
                current.id = engine.addBox(b[0], b[1], b[2], b[3], b[4], b[5], category, 0, BlockPosKey.pack(pos));
                modelBoxes.put(pos, current);
            } else {
                engine.setBox(current.id, b[0], b[1], b[2], b[3], b[4], b[5], category, 0);
            }
            current.type = type;
            current.state = state;
        }
        for (Iterator<Map.Entry<BlockPos, ModelBox>> it = modelBoxes.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<BlockPos, ModelBox> e = it.next();
            BlockPos pos = e.getKey();
            if (!registry.positions().contains(pos)
                    || !AnimatedBlockRegistry.isAnimatedType(world.getBlockAt(pos.x(), pos.y(), pos.z()))) {
                engine.removeBox(e.getValue().id);
                it.remove();
            }
        }
    }

    // ---- queries ------------------------------------------------------------------------------

    /** Moves a body through the world (see {@link PhysicsWorld#move}). */
    public void move(PhysicsBody body, float dt) {
        syncModelBoxes();
        engine.move(body, dt);
    }

    /** Integrates and moves a body (see {@link PhysicsWorld#step}). */
    public void step(PhysicsBody body, float dt, PhysicsIntegrator params, FluidSample out) {
        syncModelBoxes();
        engine.step(body, dt, params, out);
    }

    public boolean raycast(double ox, double oy, double oz, double dx, double dy, double dz, double maxDistance,
                           int mask, int fluidMask, RayHit out) {
        syncModelBoxes();
        return engine.raycast(ox, oy, oz, dx, dy, dz, maxDistance, mask, fluidMask, out);
    }

    public boolean sweep(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
                         float hx, float hy, float hz, int mask, RayHit out) {
        syncModelBoxes();
        return engine.sweep(fromX, fromY, fromZ, toX, toY, toZ, hx, hy, hz, mask, out);
    }

    public boolean overlaps(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, int mask) {
        syncModelBoxes();
        return engine.overlaps(minX, minY, minZ, maxX, maxY, maxZ, mask);
    }

    /** Height of the tallest box of the cell's shape (in mask) over the XZ footprint; see {@link PhysicsWorld#cellTop}. */
    public float cellTop(long x, long y, long z, double minX, double minZ, double maxX, double maxZ, int mask) {
        return engine.cellTop(x, y, z, minX, minZ, maxX, maxZ, mask);
    }

    /** {@link #cellTop} over the whole cell. */
    public float cellTop(long x, long y, long z, int mask) {
        return engine.cellTop(x, y, z, mask);
    }

    /** Whether the whole cell holds nothing in {@code mask}. */
    public boolean isOpen(long x, long y, long z, int mask) {
        return engine.cellTop(x, y, z, mask) <= 0f;
    }

    /**
     * Water around a body: submersion of {@code height} standing at {@code feetY} and the mean
     * current over the flow samples taken from {@code flowBaseY} up {@code flowHeight}. The returned
     * sample is reused by the next call.
     */
    public FluidSample measureFluid(double x, double feetY, double z, float height, float halfWidth,
                                    double flowBaseY, float flowHeight) {
        return engine.measureFluid(x, feetY, z, height, halfWidth, flowBaseY, flowHeight, WATER, sample);
    }

    /** Packs a block position into a dynamic box's 64-bit host value and back. */
    public static final class BlockPosKey {
        private BlockPosKey() {
        }

        /** Never 0 (the top bit marks it), so a scene box's 0 can never pass for a block. */
        public static long pack(BlockPos p) {
            return com.stonebreak.abi.PlayerAbi.sbg_box_owner(p.x(), p.y(), p.z());
        }

        public static BlockPos unpack(long v) {
            try (com.stonebreak.abi.Scratch s = com.stonebreak.abi.Scratch.open()) {
                MemorySegment at = s.bytes(12);
                com.stonebreak.abi.PlayerAbi.sbg_box_block(v, at);
                return new BlockPos(at.get(ValueLayout.JAVA_INT, 0), at.get(ValueLayout.JAVA_INT, 4), at.get(ValueLayout.JAVA_INT, 8));
            }
        }
    }
}
