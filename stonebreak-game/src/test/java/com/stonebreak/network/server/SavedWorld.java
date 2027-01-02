package com.stonebreak.network.server;

import com.openmason.engine.voxel.world.StreamCenter;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.save.WorldStorage;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A world a server has left on the disk, opened with the Java game's own classes and held as it is: nothing in it moves on and nothing is written.
 */
final class SavedWorld implements AutoCloseable {

    final ServerLevel level;
    final World world;
    private final String dataDirBefore = System.getProperty(WorldStorage.DATA_DIR_PROPERTY);

    SavedWorld(Path home, String name) throws InterruptedException {
        System.setProperty(WorldStorage.DATA_DIR_PROPERTY, home.toString());
        try {
            level = ServerLevel.createAndLoad(name, RunningServer.SEED, true);
        } catch (RuntimeException | InterruptedException e) {
            restore();
            throw e;
        }
        world = level.world();
    }

    private void restore() {
        if (dataDirBefore == null) System.clearProperty(WorldStorage.DATA_DIR_PROPERTY);
        else System.setProperty(WorldStorage.DATA_DIR_PROPERTY, dataDirBefore);
    }

    /** Loads what these viewers see. */
    void look(List<StreamCenter> from, List<Cube> wanted) throws InterruptedException {
        world.setStreamCenters(from);
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (!wanted.stream().allMatch(c -> world.hasCube(c.cx(), c.cy(), c.cz()))) {
            level.tickPreview();
            if (System.nanoTime() > deadline) throw new AssertionError("the saved cubes did not load: " + world.streamStats());
            Thread.sleep(2);
        }
    }

    /** What a comparison saw. */
    record Compared(int cubes, int saved, long cells, long states, List<String> differences) { }

    private static Map<String, String> states(Cube cube) {
        Map<String, String> out = new TreeMap<>();
        cube.forEachRawState((x, y, z, state) -> out.put(x + " " + y + " " + z, state));
        return out;
    }

    /** Every cell a client holds against the saved one: block, state, water and snow. */
    Compared compare(World client) throws InterruptedException {
        List<Cube> cubes = new ArrayList<>(client.getLoadedCubes());
        look(client.streamCenters(), cubes);
        int saved = 0;
        long cells = 0, states = 0;
        List<String> differences = new ArrayList<>();
        int edge = Cube.EDGE;
        short[] is = new short[edge * edge * edge], was = new short[is.length];
        for (Cube c : cubes) {
            if (world.cubeStore().readCube(c.cx(), c.cy(), c.cz()) != null) saved++;
            client.voxels().readIds(c.cx(), c.cy(), c.cz(), is);
            world.voxels().readIds(c.cx(), c.cy(), c.cz(), was);
            for (int i = 0; i < is.length; i++) {
                cells++;
                long x = c.minX() + Cube.localX(i), y = c.minY() + Cube.localY(i), z = c.minZ() + Cube.localZ(i);
                if (is[i] != was[i]) {
                    differences.add("%d %d %d: the client has block %d, saved is %d".formatted(x, y, z, is[i], was[i]));
                } else if (is[i] == BlockType.WATER.getId() && client.getWaterValueAt(x, y, z) != world.getWaterValueAt(x, y, z)) {
                    differences.add("%d %d %d: the client has water %d, saved is %d".formatted(x, y, z, client.getWaterValueAt(x, y, z), world.getWaterValueAt(x, y, z)));
                } else if (is[i] == BlockType.SNOW.getId() && client.getSnowLayers(x, y, z) != world.getSnowLayers(x, y, z)) {
                    differences.add("%d %d %d: the client has snow %d, saved is %d".formatted(x, y, z, client.getSnowLayers(x, y, z), world.getSnowLayers(x, y, z)));
                }
            }
            Map<String, String> here = states(c), there = states(world.getCube(c.cx(), c.cy(), c.cz()));
            states += here.size();
            for (String at : here.keySet()) {
                if (!here.get(at).equals(there.get(at))) differences.add(at + ": the client has the state " + here.get(at) + ", saved is " + there.get(at));
            }
            for (String at : there.keySet()) {
                if (!here.containsKey(at)) differences.add(at + ": the client has no state, saved is " + there.get(at));
            }
        }
        return new Compared(cubes.size(), saved, cells, states, differences.subList(0, Math.min(20, differences.size())));
    }

    @Override
    public void close() {
        try {
            level.cleanup();
        } finally {
            restore();
        }
    }
}
