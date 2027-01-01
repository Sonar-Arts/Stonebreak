package com.stonebreak.world;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.world.voxel.VoxelLayers;

/**
 * The layers of snow in a world's cells, 1 to 8; 0 is stored where nothing is known of any, which reads as 1. They are part of the cube: saved,
 * sent and meshed with it. A change here is told to the physics and, on a server, to the clients; {@link #putRaw} tells nobody. Writes to cubes
 * that are not loaded are dropped.
 */
public class SnowLayerManager {

    private static final int MOST = 8;

    private final World world;

    public SnowLayerManager(World world) {
        this.world = world;
    }

    /** Layer count 1..8 at a position (1 when untracked or unloaded). */
    public int getSnowLayers(long x, long y, long z) {
        return world.isClosed() ? 1 : WorldAbi.sbg_world_snow(world.handle(), x, y, z);
    }

    /** Sets the layer count (1..8). */
    public void setSnowLayers(long x, long y, long z, int layers) {
        if (layers < 1 || layers > MOST) {
            throw new IllegalArgumentException("Snow layers must be between 1 and 8");
        }
        set(x, y, z, layers);
    }

    /** Clears the layer count (back to untracked). */
    public void removeSnowLayers(long x, long y, long z) {
        set(x, y, z, 0);
    }

    private void set(long x, long y, long z, int layers) {
        if (!world.isClosed()) WorldHost.check(WorldAbi.sbg_world_snow_set(world.handle(), x, y, z, layers));
    }

    /** Adds one layer; false when already at 8. */
    public boolean addSnowLayer(long x, long y, long z) {
        int current = getSnowLayers(x, y, z);
        if (current >= MOST) return false;
        setSnowLayers(x, y, z, current + 1);
        return true;
    }

    /** Visual height of snow at a position (0.125 to 1.0). */
    public float getSnowHeight(long x, long y, long z) {
        return BlocksAbi.sbg_snow_height(getSnowLayers(x, y, z));
    }

    /** Writes a count that came from a save or the network, clamped to 1..8. */
    public void putRaw(long x, long y, long z, int layers) {
        if (world.isClosed() || !com.stonebreak.world.operations.WorldConfiguration.inBounds(y)) {
            return;
        }
        world.voxels().setLayer(VoxelLayers.SNOW, x, y, z, Math.clamp(layers, 1, MOST));
    }
}
