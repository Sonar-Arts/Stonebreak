package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.world.BlockFlags;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.abi.WorldAbi.sbg_looks;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.config.Settings;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * What the engine's voxel world is told about the blocks: their flags ({@link BlockFlags}), the game's layers, the water, and the faces that go
 * unseen between neighbours. The rules are libstonebreak's ({@code looks.cpp}).
 *
 * <p>Whether a block draws as a unit cube follows from its file, and on a display from what was baked for it ({@link CubeRenderAssets}, the
 * {@code cubeOverride} here). What stops the light of the sky never depends on that, so a server and its clients agree on the surface.
 */
public final class StonebreakBlockTable {

    private StonebreakBlockTable() {
    }

    /** Highest registered block id. */
    public static int maxId() {
        int max = 0;
        for (BlockType type : BlockType.values()) {
            max = Math.max(max, type.getId());
        }
        return max;
    }

    /** True when the block draws as a unit cube by the headless shape rules. */
    public static boolean isUnitCube(BlockType type) {
        return type != null && type.isUnitCube();
    }

    /** The flags of every block by id, as their files say. */
    public static short[] flags() {
        return flags(null);
    }

    /** The same; {@code cubeOverride} (by id, may be null or shorter) decides what is a cube where it holds a value. */
    public static short[] flags(Boolean[] cubeOverride) {
        return flags(cubeOverride, null);
    }

    /** The same; {@code detail} (by id, may be null or shorter) marks the cubes that also have a relief model ({@link BlockFlags#DETAIL}). */
    public static short[] flags(Boolean[] cubeOverride, boolean[] detail) {
        try (Arena arena = Arena.ofConfined()) {
            int room = maxId() + 1;
            MemorySegment out = arena.allocate(ValueLayout.JAVA_SHORT, room);
            int count = GameLibrary.check(WorldAbi.sbg_block_flags(GameContent.handle(), looks(arena, cubeOverride, detail), out, room));
            return out.asSlice(0, 2L * Math.min(room, count)).toArray(ValueLayout.JAVA_SHORT);
        }
    }

    /** Configures a world. Again (the leaf setting changed) replaces every part. */
    public static void apply(CubeWorld world) {
        apply(world, null);
    }

    public static void apply(CubeWorld world, Boolean[] cubeOverride) {
        apply(world, cubeOverride, null);
    }

    public static void apply(CubeWorld world, Boolean[] cubeOverride, boolean[] detail) {
        try (Arena arena = Arena.ofConfined()) {
            GameLibrary.check(WorldAbi.sbg_voxels_define(GameContent.handle(), world.pointer(), looks(arena, cubeOverride, detail)));
        }
    }

    private static MemorySegment looks(Arena arena, Boolean[] cube, boolean[] relief) {
        int count = Math.max(cube == null ? 0 : cube.length, relief == null ? 0 : relief.length);
        MemorySegment looks = sbg_looks.allocate(arena);
        sbg_looks.set_clear_leaves(looks, clearLeaves() ? 1 : 0);
        sbg_looks.set_count(looks, count);
        if (cube != null) {
            MemorySegment to = arena.allocate(count);
            for (int i = 0; i < count; i++) to.set(ValueLayout.JAVA_BYTE, i, (byte) (i >= cube.length || cube[i] == null ? -1 : cube[i] ? 1 : 0));
            sbg_looks.set_cube(looks, to);
        }
        if (relief != null) {
            MemorySegment to = arena.allocate(count);
            for (int i = 0; i < relief.length; i++) to.set(ValueLayout.JAVA_BYTE, i, (byte) (relief[i] ? 1 : 0));
            sbg_looks.set_relief(looks, to);
        }
        return looks;
    }

    private static boolean clearLeaves() {
        try {
            return Settings.getInstance().getLeafTransparency();
        } catch (RuntimeException e) {
            return true; // no settings this early
        }
    }
}
