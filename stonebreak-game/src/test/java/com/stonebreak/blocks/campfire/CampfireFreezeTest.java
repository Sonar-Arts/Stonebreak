package com.stonebreak.blocks.campfire;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The fire registry tells its camp anchor when a cube comes, goes and is saved: camps freeze into
 * the cube while it is still resident — ahead of its save — and only once; and a camp an old save
 * kept in the fire's state string goes over to the anchor and leaves the string.
 */
class CampfireFreezeTest {

    private static final int X = 3;
    private static final int Y = 64;
    private static final int Z = 5;
    private static final BlockPos FIRE = new BlockPos(X, Y, Z);

    /** A world whose block states live in {@code states} (keyed by block position). */
    private static World worldOver(Map<BlockPos, String> states) {
        World world = mock(World.class);
        when(world.getBlockStateAt(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> states.get(
                new BlockPos((int) (long) inv.getArgument(0), (int) (long) inv.getArgument(1), (int) (long) inv.getArgument(2))));
        doAnswer(inv -> {
            states.put(new BlockPos((int) (long) inv.getArgument(0), (int) (long) inv.getArgument(1),
                    (int) (long) inv.getArgument(2)), inv.getArgument(3));
            return null;
        }).when(world).setBlockStateAt(anyLong(), anyLong(), anyLong(), anyString());
        when(world.voxels()).thenReturn(mock(CubeWorld.class)); // no STATE layer cells: payload states only
        return world;
    }

    /** An anchor that writes down what it was told, in order. */
    private static final class Recorder implements CampAnchor {
        final List<String> calls = new ArrayList<>();

        @Override public void cubeInstalled(Cube cube) { calls.add("installed " + cube.pos()); }
        @Override public void legacyCamp(BlockPos fire, String campData) { calls.add("legacy " + fire + " " + campData); }
        @Override public void cubeUnloading(Cube cube) { calls.add("unloading " + cube.pos()); }
        @Override public void cubeSaving(Cube cube) { calls.add("saving " + cube.pos()); }
        @Override public void extinguished(BlockPos fire) { calls.add("extinguished " + fire); }
    }

    @Test
    void campsFreezeIntoTheCubeOnceBeforeItUnloads() {
        Map<BlockPos, String> states = new HashMap<>();
        World world = worldOver(states);
        Cube cube = new Cube(world, CubePos.ofBlock(X, Y, Z));
        CampfireRegistry fires = new CampfireRegistry(new SmeltingManager());
        Recorder anchor = new Recorder();
        fires.setAnchor(anchor);
        fires.onBlockPlaced(world, X, Y, Z);

        fires.freezeCamps(world, cube);
        fires.onCubeUnloaded(cube);

        assertEquals(List.of("unloading " + cube.pos()), anchor.calls, "frozen once, while resident");
        assertTrue(states.get(FIRE).startsWith(CampfireState.PREFIX), "the fire itself is written too");
    }

    @Test
    void aSavePointAsksTheAnchorToWriteItsCampsIntoTheCube() {
        Map<BlockPos, String> states = new HashMap<>();
        World world = worldOver(states);
        Cube cube = new Cube(world, CubePos.ofBlock(X, Y, Z));
        CampfireRegistry fires = new CampfireRegistry(new SmeltingManager());
        Recorder anchor = new Recorder();
        fires.setAnchor(anchor);
        fires.onBlockPlaced(world, X, Y, Z);

        fires.flushToWorld(world, cube);

        assertEquals(List.of("saving " + cube.pos()), anchor.calls);
    }

    @Test
    void anOldSavesCampGoesToTheAnchorAndLeavesTheFireStateString() {
        Map<BlockPos, String> states = new HashMap<>();
        World world = worldOver(states);
        Cube cube = new Cube(world, CubePos.ofBlock(X, Y, Z));
        String legacy = CampfireState.PREFIX + "state=" + CampfireState.LIT + ";camp=abc-DEF_123";
        cube.setPayloadState(Cube.cellOf(X, Y, Z), legacy);
        states.put(FIRE, legacy);
        CampfireRegistry fires = new CampfireRegistry(new SmeltingManager());
        Recorder anchor = new Recorder();
        fires.setAnchor(anchor);

        fires.onCubeInstalled(cube);

        assertEquals(List.of("installed " + cube.pos(), "legacy " + FIRE + " abc-DEF_123"), anchor.calls,
                "the cube's own camps first; an old camp only where none is kept the new way");

        fires.flushToWorld(world, cube);
        assertFalse(states.get(FIRE).contains("camp="), "the save that writes the camp drops it from the fire: "
                + states.get(FIRE));
    }
}
