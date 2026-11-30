package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.IBlockType;
import com.openmason.engine.voxel.ILayerIndexProvider;
import com.openmason.engine.voxel.ITextureCoordProvider;
import com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.openmason.engine.voxel.stamp.render.StampEmitter;
import com.openmason.engine.voxel.stamp.render.StampRendererAPI;
import com.openmason.engine.voxel.world.BlockFlags;
import com.openmason.engine.voxel.world.CendaVoxelWorld;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.blueberrybush.BlueberryBushState.Stage;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import com.stonebreak.rendering.sbo.SBOBlockRegistry;
import com.stonebreak.rendering.sbo.SboBlockModels;
import com.stonebreak.rendering.sbo.StampVariants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Regression for #461 (a placed torch culled the face of the block it touched) and #465 (a blueberry bush culled
 * the top of the grass under it). A see-through shape never hides a neighbour's face, whatever its model covers -
 * the pre-cubic {@code MmsFaceCullingService.shouldRenderAgainst} rule ({@code BlockType.isTransparent()}).
 *
 * <p>The cause was the block table: shaped blocks were {@code HOST_GEOMETRY} without {@code TRANSPARENT}, so the
 * native mesher's one-way shape rule decided, and a shaped cell WITHOUT a model counts as filling every plane.
 * The torch never binds a model (it is animated). A bush cell has none when its STATE holds no bound variant:
 * binding the stage variants on the STATE layer drops the default model ({@code cv_block_model_bind} clears it
 * when the binding's layer changes), so such a cell draws through the host path and hid the ground's top.
 *
 * <p>Meshed through the native mesher with the client's block table (the shipped SBO stamps' cube verdicts) and
 * the shipped models bound the way {@link CubeRenderAssets} binds them.
 */
class SeeThroughShapeCullingTest {

    /** Unit UVs and layer 0: only geometry and culling are checked (no GL). */
    private static final class Textures implements ITextureCoordProvider, ILayerIndexProvider {
        @Override
        public float[] getBlockFaceUVs(IBlockType blockType, int face) {
            return new float[]{0f, 0f, 1f, 1f};
        }

        @Override
        public int getBlockFaceLayer(IBlockType blockType, int face) {
            return 0;
        }
    }

    private static final int[][] ABOVE = {{0, 1, 0}};
    private static final int[][] ALL_SIDES = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    private static StampCache cache;
    private static Boolean[] cubeOverride;
    private static int nextModel = 1;

    @BeforeAll
    static void buildStamps() {
        SBOBlockRegistry registry = new SBOBlockRegistry();
        assumeTrue(registry.scanAndLoad() > 0, "no SBO blocks on the classpath");
        BlockRegistry.getInstance().loadFrom(registry);
        SBOBlockBridge bridge = new SBOBlockBridge();
        bridge.initialize(registry);
        Map<BlockType, SBOParseResult> stamped = new LinkedHashMap<>();
        for (BlockType type : BlockType.values()) {
            if (bridge.isSBOBlock(type) && !AnimatedBlockRegistry.isAnimatedType(type)) {
                stamped.put(type, bridge.getSBODefinition(type));
            }
        }
        StampRendererAPI api = new StampRendererAPI();
        Textures textures = new Textures();
        assertTrue(api.initialize(SboBlockModels.of(stamped), textures, textures) > 0);
        cache = api.getStampCache();
        StampVariants.registerAll(cache, stamped.keySet());
        cubeOverride = CubeRenderAssets.cubeOverride(new SboCubeFaces(new StampEmitter(cache, (b, x, y, z, f, c) -> true)));
    }

    /** A client-like world: the stamp cube verdicts, one empty cube at the origin. */
    private static CubeWorld world() {
        assumeTrue(CendaVoxelWorld.hasMesher(), "library without the native mesher");
        CubeWorld w = CubeWorld.create(-384, 640, BlockType.AIR.getId(), null);
        StonebreakBlockTable.apply(w, cubeOverride);
        w.createCube(0, 0, 0, BlockType.AIR.getId());
        return w;
    }

    /** Defines {@code stamp}'s model quads as {@link CubeRenderAssets} does; returns the model id. */
    private static int define(CubeWorld w, BlockType type, BlockStamp stamp) {
        assertNotNull(stamp, type + " has a stamp");
        int model = nextModel++;
        w.defineModel(model, CubeRenderAssets.quads(stamp, type, false));
        return model;
    }

    /** Binds the bush as {@code CubeRenderAssets.install} does: the default model, then each stage on STATE. */
    private static void bindBush(CubeWorld w) {
        BlockType bush = BlockType.BLUEBERRY_BUSH;
        w.bindBlockModel(bush.getId(), -1, 0, define(w, bush, cache.get(bush)));
        for (Stage stage : Stage.values()) {
            BlockStamp variant = cache.get(bush, stage.sboStateName());
            w.bindBlockModel(bush.getId(), VoxelLayers.STATE, stateId(stage), define(w, bush, variant));
        }
    }

    /** The test's STATE id of a stage (any distinct non-zero ids do). */
    private static int stateId(Stage stage) {
        return stage.ordinal() + 1;
    }

    /** Opaque cube faces of a lone {@code ground} block at (5, 5, 5) with {@code type} at each offset. */
    private static int groundFacesWith(CubeWorld w, BlockType ground, BlockType type, int state, int[][] offsets) {
        w.set(5, 5, 5, ground.getId());
        for (int[] o : offsets) {
            w.set(5 + o[0], 5 + o[1], 5 + o[2], type.getId());
            if (state > 0) {
                w.setLayer(VoxelLayers.STATE, 5 + o[0], 5 + o[1], 5 + o[2], state);
            }
        }
        return w.meshCube(0, 0, 0, 0).opaqueCount();
    }

    @Test
    void seeThroughShapesAreTransparentInTheBlockTable() {
        short[] flags = StonebreakBlockTable.flags(cubeOverride);
        for (BlockType t : new BlockType[]{BlockType.TORCH_PLACED, BlockType.BLUEBERRY_BUSH, BlockType.ROSE,
                BlockType.OAK_DOOR}) {
            int f = flags[t.getId()];
            assertTrue((f & BlockFlags.HOST_GEOMETRY) != 0, t + " is host geometry");
            assertTrue((f & BlockFlags.TRANSPARENT) != 0, t + " must not hide its neighbours' faces");
        }
        assertEquals(0, flags[BlockType.OAK_STAIRS.getId()] & BlockFlags.TRANSPARENT, "stairs stay occluding");
    }

    @Test
    void aPlacedTorchKeepsTheFacesOfTheBlockItTouches() {
        // #461: the torch is animated, so it binds no model.
        try (CubeWorld w = world()) {
            assertEquals(6, groundFacesWith(w, BlockType.STONE, BlockType.TORCH_PLACED, 0, ABOVE),
                "standing torch on top");
        }
        try (CubeWorld w = world()) {
            assertEquals(6, groundFacesWith(w, BlockType.STONE, BlockType.TORCH_PLACED, 0, ALL_SIDES),
                "wall torches on every side");
        }
    }

    @Test
    void aBlueberryBushWithoutABoundVariantKeepsTheGrassTopUnderIt() {
        // #465: a bush cell whose state has no bound variant has no model (see the class comment).
        try (CubeWorld w = world()) {
            bindBush(w);
            assertEquals(6, groundFacesWith(w, BlockType.GRASS, BlockType.BLUEBERRY_BUSH, 0, ABOVE),
                "grass top under a model-less bush");
        }
    }

    @Test
    void aBlueberryBushKeepsTheGrassTopUnderItInEveryStage() {
        for (Stage stage : Stage.values()) {
            try (CubeWorld w = world()) {
                bindBush(w);
                assertEquals(6, groundFacesWith(w, BlockType.GRASS, BlockType.BLUEBERRY_BUSH, stateId(stage), ABOVE),
                    "grass top under a " + stage.sboStateName() + " bush");
            }
        }
    }

    @Test
    void anOpaqueShapeStillHidesTheFaceItCovers() {
        // Control: the one-way shape rule still culls under a non-transparent shape whose model fills the plane.
        try (CubeWorld w = world()) {
            w.bindBlockModel(BlockType.OAK_STAIRS.getId(), -1, 0,
                define(w, BlockType.OAK_STAIRS, cache.get(BlockType.OAK_STAIRS)));
            assertEquals(5, groundFacesWith(w, BlockType.STONE, BlockType.OAK_STAIRS, 0, ABOVE),
                "a stair's full bottom covers the stone top");
        }
    }
}
