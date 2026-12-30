package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.rendering.sbo.StampFixtures;
import com.stonebreak.rendering.sbo.SboStamps;
import com.openmason.engine.voxel.world.BlockFlags;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.format.sbo.SBOParseResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every shipped block the client's block table flags as a cube gets cube face textures. A block the native packer
 * draws as a cube without {@code setBlockFaces} packs texture layer = its id: limestone (id 44, two stamp variants
 * through its redundant "Base" state) was once left to the headless rule and drew layer 44 - pine planks. Since the
 * 2026-11-22 VRAM pass limestone is a stamp cube (its "Base" variant has the default geometry), and ores with
 * protruding nuggets are DETAIL cubes: cube faces + their full model, drawn only near the camera.
 */
class CubeRenderAssetsCubeVerdictTest {

    @Test
    void everyBlockFlaggedACubeHasCubeFaceTextures() {
        Map<BlockType, SBOParseResult> stamped = StampFixtures.shipped();
        BlockStamps stamps = SboStamps.of(stamped, StampFixtures.ONE_LAYER);
        SboCubeFaces cubes = new SboCubeFaces(stamps);

        short[] flags = StonebreakBlockTable.flags(CubeRenderAssets.cubeOverride(cubes),
            CubeRenderAssets.detailBlocks(cubes));
        List<String> faceless = new ArrayList<>();
        for (BlockType type : stamped.keySet()) {
            if (type == BlockType.AIR || type == BlockType.WATER || stamps.find(type.getId(), null) == BlockStamps.NONE) {
                continue;
            }
            boolean flaggedCube = (flags[type.getId()] & BlockFlags.CUBE) != 0;
            // install() sets face textures exactly for these (snow is drawn from its layer models)
            boolean hasFaces = cubes.isCube(type) || (cubes.isPerCellCube(type) && type != BlockType.SNOW);
            if (flaggedCube && !hasFaces) {
                faceless.add(type.name() + " (id " + type.getId() + ")");
            }
        }
        assertEquals(List.of(), faceless, "flagged cubes without face textures (would draw texture layer = id)");

        assertTrue(cubes.isCube(BlockType.LIMESTONE), "limestone's redundant 'Base' state is the same cube");
        assertFalse(cubes.isModel(BlockType.LIMESTONE));
        assertTrue((flags[BlockType.LIMESTONE.getId()] & BlockFlags.CUBE) != 0, "limestone takes the cube path");
        assertTrue((flags[BlockType.LIMESTONE.getId()] & BlockFlags.OPAQUE) != 0, "and still hides its neighbours");
        assertEquals(0, flags[BlockType.LIMESTONE.getId()] & BlockFlags.DETAIL, "no relief on limestone");
        assertTrue(cubes.isCube(BlockType.STONE), "a plain cube stays on the cube path");
        assertFalse(cubes.isDetailCube(BlockType.STONE));

        // Ores: protruding nuggets on an opaque cube = DETAIL cubes (faces far away, the nugget model near).
        List<String> ores = new ArrayList<>();
        for (BlockType type : stamped.keySet()) {
            if (!type.name().endsWith("_ORE") || stamps.find(type.getId(), null) == BlockStamps.NONE) continue;
            ores.add(type.name());
            int f = flags[type.getId()];
            assertTrue(cubes.isCube(type) && cubes.isDetailCube(type), type + " is a detail cube");
            assertTrue((f & BlockFlags.CUBE) != 0 && (f & BlockFlags.DETAIL) != 0 && (f & BlockFlags.OPAQUE) != 0,
                type + " flags CUBE | DETAIL | OPAQUE");
            assertTrue(stamps.cube(stamps.find(type.getId(), null)) == BlockStamps.CUBE_WITH_RELIEF, type + " keeps its nugget model for the detail mode");
        }
        assertFalse(ores.isEmpty(), "the shipped ores were checked");
        // No transparent or per-cell block becomes a detail cube.
        for (BlockType type : stamped.keySet()) {
            if (cubes.isDetailCube(type)) {
                assertFalse(type.isTransparent() || cubes.isPerCellCube(type), type + " must be an opaque plain cube");
            }
        }
    }
}
