package com.stonebreak.blocks.campfire;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.Containers;
import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fires tell their camp anchor when a cube comes, goes and is saved: camps freeze into
 * the cube while it is still resident — ahead of its save — and only once; and a camp an old save
 * kept in the fire's state string goes over to the anchor and leaves the string.
 */
class CampfireFreezeTest {

    private static final int X = 3;
    private static final int Y = 64;
    private static final int Z = 5;
    private static final BlockPos FIRE = new BlockPos(X, Y, Z);

    private World world;
    private Cube cube;
    private Containers containers;
    private final Recorder anchor = new Recorder();

    @BeforeEach
    void open() {
        world = World.createDetached(new WorldConfiguration(), 1L);
        world.setBlockAt(X, Y, Z, BlockType.CAMPFIRE);
        cube = world.getCubeAt(X, Y, Z);
        containers = new Containers(world, null);
        containers.fires().setAnchor(anchor);
    }

    @AfterEach
    void close() {
        containers.close();
        world.cleanup();
    }

    /** What the world does with the cube. */
    private void happens(int what) {
        GameLibrary.check(ContainersAbi.sbg_containers_cube(containers.handle(), what, cube.cx(), cube.cy(), cube.cz()));
    }

    /** An anchor that writes down what it was told, in order. */
    private final class Recorder implements CampAnchor {
        final List<String> calls = new ArrayList<>();
        String stateAtUnload;

        @Override public void cubeInstalled(Cube cube) { calls.add("installed " + cube.pos()); }
        @Override public void legacyCamp(BlockPos fire, String campData) { calls.add("legacy " + fire + " " + campData); }
        @Override public void cubeUnloading(Cube cube) {
            calls.add("unloading " + cube.pos());
            stateAtUnload = world.getBlockStateAt(X, Y, Z);
        }
        @Override public void cubeSaving(Cube cube) { calls.add("saving " + cube.pos()); }
        @Override public void extinguished(BlockPos fire) { calls.add("extinguished " + fire); }
    }

    @Test
    void campsFreezeIntoTheCubeOnceBeforeItUnloads() {
        happens(WorldAbi.SBG_CUBE_INSTALLED);
        containers.fires().onBlockPlaced(world, X, Y, Z);
        world.setBlockStateAt(X, Y, Z, null);
        anchor.calls.clear();

        happens(WorldAbi.SBG_CUBE_LEAVING);
        happens(WorldAbi.SBG_CUBE_GONE);

        assertEquals(List.of("unloading " + cube.pos()), anchor.calls, "frozen once, while resident");
        assertNull(anchor.stateAtUnload, "before the fire is written");
        assertTrue(world.getBlockStateAt(X, Y, Z).startsWith(CampfireState.PREFIX), "the fire itself is written too");
        assertNull(containers.fires().get(FIRE));
    }

    @Test
    void aSavePointAsksTheAnchorToWriteItsCampsIntoTheCube() {
        containers.fires().onBlockPlaced(world, X, Y, Z);
        happens(WorldAbi.SBG_CUBE_SAVING);
        assertEquals(List.of("saving " + cube.pos()), anchor.calls);
    }

    @Test
    void theWorldsOwnFiresAreAskedByTheWorld() {
        Recorder theirs = new Recorder();
        world.getCampfireRegistry().setAnchor(theirs);
        world.freezeCampsForClose();
        GameLibrary.check(WorldAbi.sbg_world_flush(world.handle(), 0));
        assertEquals(List.of("unloading " + cube.pos(), "saving " + cube.pos()), theirs.calls);
        assertEquals(List.of(), anchor.calls, "those of another are not");
    }

    @Test
    void anOldSavesCampGoesToTheAnchorAndLeavesTheFireStateString() {
        world.setBlockStateAt(X, Y, Z, CampfireState.PREFIX + "state=" + CampfireState.LIT + ";camp=abc-DEF_123");

        happens(WorldAbi.SBG_CUBE_INSTALLED);

        assertEquals(List.of("installed " + cube.pos(), "legacy " + FIRE + " abc-DEF_123"), anchor.calls,
                "the cube's own camps first; an old camp only where none is kept the new way");

        happens(WorldAbi.SBG_CUBE_SAVING);
        String now = world.getBlockStateAt(X, Y, Z);
        assertFalse(now.contains("camp="), "the save that writes the camp drops it from the fire: " + now);
    }
}
