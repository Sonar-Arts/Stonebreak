package com.stonebreak.rendering.lighting;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStore;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.save.io.CubeRegionFiles;
import com.stonebreak.world.voxel.VoxelLayers;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Reads the torches and campfires of a saved world into its {@link RememberedLights}, so they light the far terrain
 * before their cubes were ever loaded this session. Goes once through the committed records of the cube store, nearest
 * region first, on a thread of its own; what is saved later has been loaded, and is remembered from there.
 *
 * <p>{@link #close} before the store closes: it waits for the record being read.
 */
public final class SavedLightReader implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(SavedLightReader.class);

    private final RememberedLights lights;
    private final CubeStore store;
    private final Path cubesDir;
    private final Thread thread;
    private volatile boolean stopped;

    private SavedLightReader(RememberedLights lights, CubeStore store, Path cubesDir, double x, double z) {
        this.lights = lights;
        this.store = store;
        this.cubesDir = cubesDir;
        this.thread = Thread.ofPlatform().daemon().name("saved-lights").priority(Thread.MIN_PRIORITY)
                .unstarted(() -> read(x, z));
    }

    /**
     * Starts reading for the rendered {@code world}, on its owner thread.
     *
     * @param store    the open store of the world's cubes, shared with the server
     * @param cubesDir that store's directory
     */
    public static SavedLightReader start(World world, CubeStore store, Path cubesDir, double x, double z) {
        List<CubePos> loaded = new ArrayList<>();
        for (Cube cube : world.getLoadedCubes()) loaded.add(cube.pos());
        world.getRememberedLights().beginSaved(loaded);
        SavedLightReader reader = new SavedLightReader(world.getRememberedLights(), store, cubesDir, x, z);
        reader.thread.start();
        return reader;
    }

    private void read(double x, double z) {
        long start = System.nanoTime();
        int cubes = 0;
        int found = 0;
        try (CubeWorld scratch = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y, 0, null)) {
            VoxelLayers.define(scratch);
            BlockLightSource[] sources = sourcesById();
            short[] ids = new short[Cube.EDGE * Cube.EDGE * Cube.EDGE];
            for (CubeRegionFiles.Header region : regions(x, z)) {
                long[] keys = region.cubeKeys();
                for (int i = 0; i < keys.length; i += 3) {
                    if (stopped) return;
                    CubePos pos = new CubePos(keys[i], keys[i + 1], keys[i + 2]);
                    RememberedLights.Light[] here = lightsOf(scratch, pos, sources, ids);
                    cubes++;
                    if (here.length > 0 && lights.addSaved(pos, here)) found += here.length;
                }
            }
            LOGGER.info("Saved lights: {} in {} cubes, read in {} ms", found, cubes, (System.nanoTime() - start) / 1_000_000);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Reading the saved lights of {} failed; the rest show once their cubes load", cubesDir, e);
        } finally {
            lights.endSaved();
        }
    }

    /** The store's cube regions, the nearest to (x, z) first. */
    private List<CubeRegionFiles.Header> regions(double x, double z) throws IOException {
        List<CubeRegionFiles.Header> regions = new ArrayList<>();
        for (Path file : CubeRegionFiles.regionFiles(cubesDir)) {
            try {
                CubeRegionFiles.Header region = CubeRegionFiles.read(file);
                if (region.kind() == CubeRegionFiles.KIND_CUBE) regions.add(region);
            } catch (IOException e) {
                LOGGER.warn("Saved lights: skipping {}", e.getMessage());
            }
        }
        regions.sort(Comparator.comparingDouble(r -> {
            double edge = r.regionEdge() * (double) r.cubeEdge();
            return Math.hypot((r.rx() + 0.5) * edge - x, (r.rz() + 0.5) * edge - z);
        }));
        return regions;
    }

    private RememberedLights.Light[] lightsOf(CubeWorld scratch, CubePos pos, BlockLightSource[] sources, short[] ids) {
        try {
            byte[] record = store.readCube(pos.x(), pos.y(), pos.z());
            if (record == null) return NONE; // deleted since its region's header was read
            scratch.decode(pos.x(), pos.y(), pos.z(), record);
            try {
                return lightsIn(scratch, pos, sources, ids);
            } finally {
                scratch.removeCube(pos.x(), pos.y(), pos.z());
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Saved lights: skipping cube {}: {}", pos, e.getMessage());
            return NONE;
        }
    }

    private static final RememberedLights.Light[] NONE = {};

    private static RememberedLights.Light[] lightsIn(CubeWorld scratch, CubePos pos, BlockLightSource[] sources,
                                                     short[] ids) {
        if (scratch.uniformId(pos.x(), pos.y(), pos.z()) != CubeWorld.NOT_UNIFORM
                || !scratch.readIds(pos.x(), pos.y(), pos.z(), ids)) return NONE;
        List<RememberedLights.Light> out = null;
        Cube cube = null;
        Vector3f emitter = new Vector3f();
        for (int cell = 0; cell < ids.length; cell++) {
            int id = Short.toUnsignedInt(ids[cell]);
            BlockLightSource source = id < sources.length ? sources[id] : null;
            if (source == null) continue;
            if (cube == null) {
                // A torch's facing is in the cube's game payload; the state layer only knows its mesh.
                cube = new Cube(null, pos);
                cube.decodeBlob(scratch.getBlob(pos.x(), pos.y(), pos.z()));
                out = new ArrayList<>();
            }
            BlockPos at = new BlockPos(Math.toIntExact(cube.minX() + Cube.localX(cell)),
                    Math.toIntExact(cube.minY() + Cube.localY(cell)), Math.toIntExact(cube.minZ() + Cube.localZ(cell)));
            if (source.rememberEmitter(BlockMeta.payload(cube.payloadState(cell)), at, emitter)) {
                out.add(new RememberedLights.Light(at, source, emitter.x, emitter.y, emitter.z));
            }
        }
        return out == null ? NONE : out.toArray(RememberedLights.Light[]::new);
    }

    /** The light source of each block id, null for blocks that give none. */
    private static BlockLightSource[] sourcesById() {
        int max = 0;
        for (BlockType type : BlockType.values()) max = Math.max(max, type.getId());
        BlockLightSource[] sources = new BlockLightSource[max + 1];
        for (BlockType type : BlockType.values()) sources[type.getId()] = BlockLightSource.of(type);
        return sources;
    }

    /** Waits until every record is read (tests). */
    void await() throws InterruptedException {
        thread.join();
    }

    /** Stops reading; returns once the store is no longer in use. */
    @Override
    public void close() {
        stopped = true;
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
