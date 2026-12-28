package com.stonebreak.rendering.lighting;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CendaVoxelWorld;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStore;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.VoxelLayers;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The lights of a saved world are known before any of its cubes loads ({@link SavedLightReader}). */
class SavedLightReaderTest {

    private static final BlockPos WALL_TORCH = new BlockPos(-300, 70, 905);
    private static final BlockPos BARE_TORCH = new BlockPos(5, 64, 5);
    private static final BlockPos FIRE = new BlockPos(6, 64, 9);
    private static final String ON_THE_WEST_WALL = TorchState.STATE_PREFIX + "state=Side;facing=EAST";

    @TempDir
    Path dir;
    private final World world = mock(World.class);
    private final RememberedLights lights = new RememberedLights();

    @BeforeEach
    void setUp() {
        assumeTrue(CendaVoxelWorld.isAvailable(), "native voxel world unavailable");
        when(world.getRememberedLights()).thenReturn(lights);
        when(world.getLoadedCubes()).thenReturn(List.of());
    }

    /** Saves the test world: a torch on a wall far away, a torch without a state, a campfire and a furnace. */
    private CubeStore saved() {
        CubeStore store = CubeStore.open(dir);
        try (CubeWorld scratch = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y, 0, null)) {
            VoxelLayers.define(scratch);
            put(scratch, WALL_TORCH, BlockType.TORCH_PLACED, ON_THE_WEST_WALL);
            put(scratch, BARE_TORCH, BlockType.TORCH_PLACED, null);
            put(scratch, FIRE, BlockType.CAMPFIRE, null);
            put(scratch, new BlockPos(7, 64, 9), BlockType.FURNACE, "furnace:state=Lit;burn=40;burnTotal=200");
            put(scratch, new BlockPos(70, 64, 9), BlockType.STONE, null);
            long[] cubes = scratch.listCubes();
            for (int i = 0; i < cubes.length; i += 3) {
                store.writeCube(cubes[i], cubes[i + 1], cubes[i + 2],
                        scratch.encode(cubes[i], cubes[i + 1], cubes[i + 2], CubeWorld.PARTS_SAVED));
            }
        }
        store.flush();
        return store;
    }

    private static void put(CubeWorld scratch, BlockPos at, BlockType type, String state) {
        CubePos pos = CubePos.ofBlock(at.x(), at.y(), at.z());
        if (!scratch.hasCube(pos.x(), pos.y(), pos.z())) scratch.createCube(pos.x(), pos.y(), pos.z(), 0);
        scratch.set(at.x(), at.y(), at.z(), type.getId());
        if (state == null) return;
        Cube cube = new Cube(null, pos);
        cube.decodeBlob(scratch.getBlob(pos.x(), pos.y(), pos.z()));
        cube.setPayloadState(Cube.cellOf(at.x(), at.y(), at.z()), state);
        scratch.setBlob(pos.x(), pos.y(), pos.z(), cube.encodeBlob());
    }

    @Test
    void torchesAndFiresAreKnownBeforeTheirCubesLoad() throws Exception {
        try (CubeStore store = saved(); SavedLightReader reader = SavedLightReader.start(world, store, dir, 0, 0)) {
            reader.await();
        }
        RememberedLights.Light wall = lights.find(WALL_TORCH);
        assertNotNull(wall);
        assertSame(BlockLightSource.TORCH, wall.source());
        Vector3f ember = TorchState.parse(ON_THE_WEST_WALL)
                .emberPosition(WALL_TORCH.x(), WALL_TORCH.y(), WALL_TORCH.z(), new Vector3f());
        assertEquals(ember, new Vector3f(wall.x(), wall.y(), wall.z()), "leaning off its wall, as it does when loaded");
        assertNotNull(lights.find(BARE_TORCH));
        assertSame(BlockLightSource.CAMPFIRE, lights.find(FIRE).source());
        assertEquals(2, lights.chunkCount(), "cubes without lights are not kept");
        assertEquals(3, lights.chunks().stream().mapToInt(l -> l.length).sum(), "a furnace is not judged from its record");
    }

    @Test
    void aCubeThatWasLoadedIsKnownBetterThanItsRecord() throws Exception {
        when(world.getLoadedCubes()).thenReturn(List.of(new Cube(world, CubePos.ofBlock(5, 64, 5))));
        try (CubeStore store = saved(); SavedLightReader reader = SavedLightReader.start(world, store, dir, 0, 0)) {
            reader.await();
        }
        assertNull(lights.find(BARE_TORCH), "lit from the live cube: twice would be twice as bright");
        assertNotNull(lights.find(WALL_TORCH));

        // Loaded while the records are read, and gone again with its torch broken: the record is out of date.
        RememberedLights meanwhile = new RememberedLights();
        meanwhile.beginSaved(List.of());
        CubePos pos = new CubePos(0, 2, 0);
        meanwhile.onCubeInstalled(new Cube(world, pos));
        RememberedLights.Light torch = new RememberedLights.Light(BARE_TORCH, BlockLightSource.TORCH, 5.5f, 64.6f, 5.5f);
        assertFalse(meanwhile.addSaved(pos, new RememberedLights.Light[] {torch}));
        assertTrue(meanwhile.addSaved(new CubePos(9, 2, 0), new RememberedLights.Light[] {torch}));
        assertEquals(1, meanwhile.chunkCount());
    }

    @Test
    void closingWaitsForTheStoreToBeFree() {
        CubeStore store = saved();
        SavedLightReader reader = SavedLightReader.start(world, store, dir, 0, 0);
        reader.close();
        store.close(); // must not race a read
        reader.close();
    }
}
