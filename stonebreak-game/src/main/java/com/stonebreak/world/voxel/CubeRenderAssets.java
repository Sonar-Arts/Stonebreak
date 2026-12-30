package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.openmason.engine.voxel.stamp.BlockStamps.Binding;
import com.openmason.engine.voxel.stamp.BlockStamps.Look;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.multipart.MultipartRegistry;
import com.stonebreak.blocks.multipart.MultipartShape;
import com.stonebreak.config.Settings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/**
 * The client-side render half of the native voxel world's configuration: the face textures of unit cubes and the models
 * of everything that is not a cube, from the blocks' {@link BlockStamps}, which the {@code Renderer} bakes once the block
 * texture array exists. What a stamp is and how it becomes a model is the engine's; which block is drawn how
 * ({@link #look}) and which state shows what is said here.
 *
 * <p><b>Lifecycle.</b> {@link #setStamps} is called by the renderer once, and again after a hot reload of the block models;
 * every world that meshes for display registers with {@link #attach} and gets the assets as soon as both exist. State
 * variants are bound lazily: a state name registered in the world's {@link BlockStateRegistry} after attachment is bound for
 * every block that has a stamp under it.
 *
 * <p>Snow is its stamp squashed to {@code n/8} for n = 1..8, bound to the SNOW layer (0 reads as 1 layer).
 *
 * <p>Threads: owner (render) thread for {@link #setStamps}/{@link #attach}; listener callbacks run on whichever thread
 * registered the state name.
 */
public final class CubeRenderAssets {

    private static final Logger LOGGER = LoggerFactory.getLogger(CubeRenderAssets.class);

    /** The blocks' stamps and which of them are cubes. */
    private record Assets(BlockStamps stamps, SboCubeFaces cubes) {
    }

    private static volatile Assets assets;
    private static final Map<CubeWorld, Attached> ATTACHED = new WeakHashMap<>();

    private CubeRenderAssets() {
    }

    /** One world's model bookkeeping. */
    private static final class Attached implements BlockStateRegistry.Listener {
        final CubeWorld world;
        final BlockStateRegistry states;
        int nextModel = 1;
        boolean installed;
        /** Neighbour shapes defined in this world ({@link CubeShapes}). */
        List<CubeShapes.Bound> shapes = List.of();
        /**
         * Default model of each model block that also has per-state models (block id -> model id). The engine's
         * binding keeps EITHER an every-state model OR per-state models ({@code cv_block_model_bind} drops the
         * former when the first of the latter is bound), so such a block binds its default model to "no state"
         * and to every state that has no model of its own, or those cells would draw nothing.
         */
        final Map<Integer, Integer> stateDefaults = new HashMap<>();

        Attached(CubeWorld world, BlockStateRegistry states) {
            this.world = world;
            this.states = states;
        }

        @Override
        public void onRegistered(int id, String name) {
            Assets now = assets;
            if (now == null || !installed) {
                return;
            }
            synchronized (this) {
                try {
                    Models models = new Models(world, now.stamps);
                    addStateModels(this, models, id, name);
                    models.bind();
                    boolean on = cosmeticShapes();
                    for (CubeShapes.Bound b : shapes) {
                        CubeShapes.bindState(world, b, id, name, on);
                    }
                } catch (RuntimeException ex) {
                    LOGGER.error("[CubeRenderAssets] binding state '{}' failed", name, ex);
                }
            }
        }
    }

    /**
     * Model bindings collected for one change of the world: each change costs the engine a copy of the world's whole mesh
     * configuration.
     */
    private static final class Models {
        private final CubeWorld world;
        private final BlockStamps stamps;
        private final List<Binding> bindings = new ArrayList<>();
        private final List<String> what = new ArrayList<>();

        Models(CubeWorld world, BlockStamps stamps) {
            this.world = world;
            this.stamps = stamps;
        }

        void add(Binding binding, String name) {
            bindings.add(binding);
            what.add(name);
        }

        /** An existing model for one more state; a negative one takes the block's models away. */
        void reuse(int model, BlockType type, int layer, int value) {
            add(new Binding(BlockStamps.NONE, model, Look.OPAQUE, type.getId(), layer, value), type.name());
        }

        /** Makes the changes; returns the models the engine refused, whose blocks draw nothing in that state. */
        Set<Integer> bind() {
            Set<Integer> refused = new HashSet<>();
            for (BlockStamps.Problem p : stamps.bind(world, bindings)) {
                if (p.refused()) {
                    LOGGER.warn("[CubeRenderAssets] model {} refused by the engine, skipped", what.get(p.binding()));
                    refused.add(bindings.get(p.binding()).model());
                } else {
                    LOGGER.warn("[CubeRenderAssets] model {} reaches beyond [{}, {}] of its cell: clipped",
                        what.get(p.binding()), (int) CubeWorld.MODEL_CORNER_MIN, (int) CubeWorld.MODEL_CORNER_MAX);
                }
            }
            return refused;
        }
    }

    /** Sets the blocks' stamps (renderer, once the texture array exists) and installs them into attached worlds. */
    public static void setStamps(BlockStamps stamps) {
        if (stamps == null) {
            return;
        }
        assets = new Assets(stamps, new SboCubeFaces(stamps));
        List<Attached> worlds;
        synchronized (ATTACHED) {
            worlds = new ArrayList<>(ATTACHED.values());
        }
        for (Attached a : worlds) {
            install(a);
        }
    }

    /** Registers a display world; installs the assets now when the stamps exist. */
    public static void attach(CubeWorld world, BlockStateRegistry states) {
        Attached a = new Attached(world, states);
        synchronized (ATTACHED) {
            ATTACHED.put(world, a);
        }
        states.addListener(a);
        if (assets != null) {
            install(a);
        }
    }

    /**
     * Re-applies the setting-dependent half of a display world's configuration: the block table (with the
     * stamps' unit-cube verdict), fluid and face rules, and every unit cube's face textures (their alpha
     * test follows {@code BlockType.isTransparent()}, i.e. the leaf-transparency setting). Models are kept (no
     * setting changes them; redefining would burn model ids). The caller re-meshes ({@code CubeStream.remeshAll}).
     * Falls back to the headless block table when {@code world} is not attached or there are no stamps yet.
     */
    public static void reapply(CubeWorld world) {
        Attached a;
        synchronized (ATTACHED) {
            a = ATTACHED.get(world);
        }
        Assets now = assets;
        StonebreakBlockTable.apply(world, cubeOverride(), detailBlocks());
        if (a == null || now == null || !a.installed) {
            return;
        }
        synchronized (a) {
            try {
                for (BlockType type : BlockType.values()) {
                    if (hasFaces(now.cubes, type)) bindFaces(a.world, now.stamps, type);
                }
                // Shape parts carry the block's alpha test / translucency (the leaf-transparency setting): redefine
                // them in place, then the shapes that copy them, then bind as Cosmetic Shapes says.
                for (CubeShapes.Bound b : a.shapes) {
                    defineShapeParts(a.world, now.stamps, b);
                }
                CubeShapes.bindAll(a.world, a.shapes, cosmeticShapes(), a.states);
            } catch (RuntimeException ex) {
                LOGGER.error("[CubeRenderAssets] re-apply failed", ex);
            }
        }
    }

    /** Back to before the renderer baked any stamps (tests). */
    static void forgetStamps() {
        assets = null;
    }

    /** How many model ids {@code world} uses; 0 when it is not attached (tests). */
    static int modelsDefined(CubeWorld world) {
        synchronized (ATTACHED) {
            Attached a = ATTACHED.get(world);
            return a == null ? 0 : a.nextModel - 1;
        }
    }

    /** Forgets a world (before it closes). */
    public static void detach(CubeWorld world) {
        Attached a;
        synchronized (ATTACHED) {
            a = ATTACHED.remove(world);
        }
        if (a != null) {
            a.states.removeListener(a);
        }
    }

    /**
     * The stamps' verdict on which blocks are unit cubes (indexed by id; null = no stamp, keep the
     * headless rule). Null before there are stamps.
     */
    public static Boolean[] cubeOverride() {
        Assets now = assets;
        return now == null ? null : cubeOverride(now.cubes);
    }

    /**
     * The cube blocks that also keep their relief model (ore nuggets) as a native DETAIL model, indexed by id;
     * null before there are stamps. See {@link SboCubeFaces#isDetailCube}.
     */
    public static boolean[] detailBlocks() {
        Assets now = assets;
        return now == null ? null : detailBlocks(now.cubes);
    }

    static boolean[] detailBlocks(SboCubeFaces c) {
        boolean[] out = new boolean[StonebreakBlockTable.maxId() + 1];
        for (BlockType type : BlockType.values()) {
            if (type != BlockType.AIR && type != BlockType.WATER && c.isDetailCube(type)) {
                out[type.getId()] = true;
            }
        }
        return out;
    }

    /** {@link #cubeOverride()} for the verdicts {@code c}. */
    static Boolean[] cubeOverride(SboCubeFaces c) {
        Boolean[] out = new Boolean[StonebreakBlockTable.maxId() + 1];
        for (BlockType type : BlockType.values()) {
            if (type == BlockType.AIR || type == BlockType.WATER) continue;
            if (hasFaces(c, type)) {
                out[type.getId()] = Boolean.TRUE;
            } else if (c.isModel(type) || type == BlockType.SNOW) {
                // Every stamped non-cube draws from its model, occluding or not: left to the headless rule it
                // would be flagged a cube with no face textures set, and the packer then uses layer = id
                // (limestone, id 44, drew texture layer 44 = pine planks).
                out[type.getId()] = Boolean.FALSE;
            }
        }
        return out;
    }

    /** True for a block that draws as a cube with face textures; snow, a cube too, draws the models of its layers. */
    private static boolean hasFaces(SboCubeFaces c, BlockType type) {
        return type != BlockType.AIR && type != BlockType.WATER && type != BlockType.SNOW
            && (c.isCube(type) || c.isPerCellCube(type));
    }

    private static void bindFaces(CubeWorld world, BlockStamps stamps, BlockType type) {
        stamps.bindFaces(world, type.getId(), stamps.find(type.getId(), null), type.isTransparent() && !type.isTranslucent());
    }

    /** True for a block the world draws from a stamp's model in some state; animated ones are drawn every frame instead. */
    private static boolean hasModels(BlockType type) {
        return type != BlockType.AIR && type != BlockType.WATER && type != BlockType.SNOW
            && !AnimatedBlockRegistry.isAnimatedType(type) && !type.isAnimated();
    }

    private static void install(Attached a) {
        Assets now = assets;
        if (now == null) {
            return;
        }
        BlockStamps stamps = now.stamps;
        SboCubeFaces c = now.cubes;
        synchronized (a) {
            try {
                StonebreakBlockTable.apply(a.world, cubeOverride(c), detailBlocks(c));
                int faces = 0;
                a.stateDefaults.clear();
                Models models = new Models(a.world, stamps);
                if (a.installed) { // hot reload: every model id is given out again, so no old binding may stay
                    for (BlockType type : BlockType.values()) models.reuse(-1, type, -1, 0);
                    a.nextModel = 1;
                }
                for (BlockType type : BlockType.values()) {
                    int stamp = stamps.find(type.getId(), null);
                    if (stamp == BlockStamps.NONE || type == BlockType.AIR || type == BlockType.WATER) continue;
                    if (hasFaces(c, type)) {
                        bindFaces(a.world, stamps, type);
                        faces++;
                        if (c.isDetailCube(type)) {
                            // DETAIL: the full model (flush faces + nuggets) near the camera, the faces above beyond.
                            models.add(new Binding(stamp, a.nextModel++, look(type, null), type.getId(), -1, 0),
                                type + " [detail]");
                        }
                    } else if (type == BlockType.SNOW) {
                        for (int n = 1; n <= 8; n++) {
                            int model = a.nextModel++;
                            models.add(new Binding(stamp, model, snowLook(n), type.getId(), VoxelLayers.SNOW, n),
                                type + " snow " + n);
                            if (n == 1) models.reuse(model, type, VoxelLayers.SNOW, 0);
                        }
                    } else if (hasModels(type)) {
                        int model = a.nextModel++;
                        models.add(new Binding(stamp, model, look(type, null), type.getId(), -1, 0), type.name());
                        if (hasStateModels(stamps, type)) {
                            a.stateDefaults.put(type.getId(), model);
                        }
                    }
                }
                a.stateDefaults.values().removeAll(models.bind());
                a.shapes = defineShapes(a.world, stamps, () -> a.nextModel++, c::isCube, MultipartRegistry.all());
                a.installed = true;
                Models states = new Models(a.world, stamps);
                // Blocks with per-state models: "no state" (STATE value 0) draws the default model too.
                a.stateDefaults.forEach((block, model) -> states.reuse(model, BlockType.getById(block), VoxelLayers.STATE, 0));
                for (String name : a.states.names()) {
                    addStateModels(a, states, a.states.find(name), name);
                }
                states.bind();
                CubeShapes.bindAll(a.world, a.shapes, cosmeticShapes(), a.states);
                LOGGER.info("[CubeRenderAssets] installed {} cube face sets and {} models", faces, a.nextModel - 1);
            } catch (RuntimeException ex) {
                LOGGER.error("[CubeRenderAssets] install failed", ex);
            }
        }
    }

    /** The Cosmetic Shapes setting: whether cosmetic neighbour shapes (rounded leaves) are bound. */
    static boolean cosmeticShapes() {
        return Settings.getInstance().getCosmeticShapes();
    }

    /**
     * Defines the part models and native shape of every block of {@code shapes} that has a stamp
     * (shape ids from 1, model ids from {@code nextModel}). A part state the SBO lacks is logged and left out. For a
     * block {@code cube} calls a unit cube, the first part whose stamp is the default (cube) geometry is the plain
     * cube: those cells stay on the cube path, and the shape is cosmetic.
     */
    static List<CubeShapes.Bound> defineShapes(CubeWorld world, BlockStamps stamps, IntSupplier nextModel,
                                               Predicate<BlockType> cube, Iterable<MultipartShape> shapes) {
        List<CubeShapes.Bound> out = new ArrayList<>();
        int nextShape = 1;
        for (MultipartShape shape : shapes) {
            BlockType type = shape.owner();
            int base = stamps.find(type.getId(), null);
            if (base == BlockStamps.NONE || AnimatedBlockRegistry.isAnimatedType(type) || type.isAnimated()) {
                continue;
            }
            Map<String, Integer> models = new LinkedHashMap<>();
            int cubeModel = -1;
            boolean isCube = cube.test(type);
            for (String state : shape.partStates()) {
                int stamp = stamps.find(type.getId(), state);
                if (stamp == BlockStamps.NONE) {
                    LOGGER.error("[CubeRenderAssets] {}: multipart names state '{}', which the SBO lacks", type, state);
                    continue;
                }
                int model = nextModel.getAsInt();
                models.put(state, model);
                if (cubeModel < 0 && isCube && stamps.same(stamp, base)) {
                    cubeModel = model;
                }
            }
            CubeShapes.Bound b = new CubeShapes.Bound(type, shape, nextShape++, Map.copyOf(models), cubeModel, isCube);
            if (defineShapeParts(world, stamps, b)) {
                out.add(b);
            }
        }
        return out;
    }

    /** (Re)defines a shape's part models from the stamps (current flags), then the shape; false when refused. */
    private static boolean defineShapeParts(CubeWorld world, BlockStamps stamps, CubeShapes.Bound b) {
        Models parts = new Models(world, stamps);
        b.models().forEach((state, model) -> {
            int stamp = stamps.find(b.type().getId(), state);
            if (stamp != BlockStamps.NONE) {
                parts.add(new Binding(stamp, model, look(b.type(), state), -1, -1, 0), b.type() + " [part " + state + "]");
            }
        });
        Set<Integer> missing = parts.bind();
        b.models().forEach((state, model) -> {
            if (stamps.find(b.type().getId(), state) == BlockStamps.NONE) missing.add(model);
        });
        try {
            CubeShapes.define(world, b.shapeId(), b.shape(), state -> {
                Integer model = b.models().get(state);
                return model == null || missing.contains(model) ? -1 : model;
            }, missing.contains(b.cubeModel()) ? -1 : b.cubeModel());
            return true;
        } catch (RuntimeException ex) {
            LOGGER.warn("[CubeRenderAssets] shape of {} refused by the engine, skipped: {}", b.type(), ex.getMessage());
            return false;
        }
    }

    /** True when {@code type} has a state stamp of its own (different from its default model). */
    private static boolean hasStateModels(BlockStamps stamps, BlockType type) {
        int own = stamps.find(type.getId(), null);
        return stamps.states(type.getId()).stream().anyMatch(state -> stamps.find(type.getId(), state) != own);
    }

    /**
     * Adds what every block shows in state {@code name}: its stamp under that name, or for a block that has others but
     * none under this one its default model.
     */
    private static void addStateModels(Attached a, Models models, int id, String name) {
        Set<Integer> named = new HashSet<>();
        for (BlockStamps.Named n : models.stamps.withState(name)) {
            BlockType type = BlockType.getById(n.block());
            if (type == null || !hasModels(type)) continue;
            named.add(n.block());
            models.add(new Binding(n.stamp(), a.nextModel++, look(type, null), n.block(), VoxelLayers.STATE, id),
                type + " [" + name + "]");
        }
        a.stateDefaults.forEach((block, model) -> {
            if (!named.contains(block)) models.reuse(model, BlockType.getById(block), VoxelLayers.STATE, id);
        });
    }

    /** How the world draws a block's stamps; {@code part} is the state of a multipart block's part, else null. */
    static Look look(BlockType type, String part) {
        int rules = 0;
        if (type.isFlower() || type.name().endsWith("SAPLING") || type.growsInWater() || type == BlockType.WHEAT_CROP) {
            rules |= BlockStamps.NEVER_CULL;
        }
        // The half sides of a slab or wall: the half beside them may be the open one, so no neighbour is trusted to hide
        // them (two partial blocks would each take the other for a whole one). The same goes for the sides of tilled dirt,
        // which stands higher than a slab beside it.
        if (type.isPartialBlock() || type == BlockType.TILLED_DIRT) {
            rules |= BlockStamps.OPEN_SIDES;
        }
        // A size 2-3 stalagmite's anchor draws the whole spire through its part cells, which hold the same block and would
        // hide its middle tiers.
        if (type == BlockType.LIMESTONE_STALAGMITE) {
            rules |= BlockStamps.OPEN_COLUMN;
        }
        PlantSway.Bend bend = type == BlockType.WHEAT_CROP ? PlantSway.Bend.WIND
            : part != null && type.growsInWater() ? PlantSway.ofWaterPlant(part) : null;
        return new Look(rules, flags(type), 1f, PlantSway.shift(bend));
    }

    /** Snow {@code layers} eighths high: its top is only hidden when it is full. */
    static Look snowLook(int layers) {
        return new Look(BlockStamps.FLUSH_ONLY, flags(BlockType.SNOW), layers / 8f, 0f);
    }

    private static int flags(BlockType type) {
        return type.isTranslucent() ? CubeWorld.MODEL_TRANSLUCENT : type.isTransparent() ? CubeWorld.MODEL_CUTOUT : 0;
    }
}
