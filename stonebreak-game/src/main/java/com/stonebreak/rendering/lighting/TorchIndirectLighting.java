package com.stonebreak.rendering.lighting;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.door.DoorState;
import com.stonebreak.world.World;
import com.stonebreak.world.voxel.BlockIds;
import com.stonebreak.world.lighting.BlockOpacity;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3f;

/**
 * Bounce light for the near lights. The volumes, when they go stale and their atlas are the engine's
 * (OpenMason #131, {@link MasonLights.Indirect}); this class says what blocks light: opaque blocks and closed doors
 * reflect it, unloaded space blocks it and reflects none. Never creates chunks.
 */
public final class TorchIndirectLighting implements AutoCloseable {
    private static final int SIZE = MasonLights.INDIRECT_SIZE;
    private static final int MISSING_ID = 0xFFFF;
    private final Vector3f position = new Vector3f();
    private final short[] ids = new short[SIZE * SIZE * SIZE];
    private final byte[] cells = new byte[SIZE * SIZE * SIZE];
    private MasonLights.Indirect volumes;
    private World previousWorld;

    public void update(World world) {
        if (world != previousWorld) { suspend(); previousWorld = world; }
        if (world == null || DynamicLights.count() == 0) { suspend(); return; }
        int count = DynamicLights.count();
        volumes().retain(count);
        for (int i = 0; i < count; i++) {
            DynamicLights.position(i, position);
            refresh(world, i, position);
        }
        volumes.bind(DynamicLights.INDIRECT_TEXTURE_UNIT);
        DynamicLights.enableIndirectLight();
    }

    private MasonLights.Indirect volumes() {
        if (volumes == null) volumes = MasonLights.Indirect.create(PointLightGlsl.MAX_LIGHTS);
        return volumes;
    }

    /**
     * Brings slot {@code slot}'s volume up to date for a light at {@code source}; true when it was rebuilt. GL-free
     * (the atlas takes rebuilt volumes at the next bind).
     */
    boolean refresh(World world, int slot, Vector3f source) {
        // The native world revision is monotonic over every block/layer write and cube install/unload
        // (cv_world_revision), so it subsumes per-chunk metadata/mesh/revision identities.
        if (!volumes().check(slot, source.x, source.y, source.z, world.voxels().worldRevision())) return false;
        classify(world, volumes.originX(), volumes.originY(), volumes.originZ(), cells);
        return volumes.submit(slot, cells, PointLightGlsl.RADIUS);
    }

    /** Slot {@code slot}'s radiance ({@code SIZE^3}, x fastest), for tests. */
    float[] volume(int slot) {
        float[] out = new float[SIZE * SIZE * SIZE];
        volumes().volume(slot, out);
        return out;
    }

    /**
     * The volume at {@code origin} as the engine's cells ({@code cells[(z * SIZE + y) * SIZE + x]}): what light
     * passes, what blocks and reflects it, and what is unknown.
     */
    void classify(World world, int originX, int originY, int originZ, byte[] out) {
        world.voxels().readBox(originX, originY, originZ, SIZE, SIZE, SIZE, ids, MISSING_ID);
        for (int z = 0; z < SIZE; z++) for (int x = 0; x < SIZE; x++) {
            int wx = originX + x, wz = originZ + z;
            // Cells of absent cubes at or above the column TOP are KNOWN AIR (readBox reports every
            // absent cube as missing): light passes there. One top query per column, only when needed.
            long columnTop = Long.MIN_VALUE;
            for (int y = 0; y < SIZE; y++) {
                int wy = originY + y;
                int id = Short.toUnsignedInt(ids[(y * SIZE + z) * SIZE + x]);
                if (id == MISSING_ID && WorldConfiguration.inBounds(wy)) {
                    if (columnTop == Long.MIN_VALUE) columnTop = world.topY(wx, wz);
                    if (wy >= columnTop || world.isKnown(wx, wy, wz)) id = BlockType.AIR.getId();
                }
                int cell = (z * SIZE + y) * SIZE + x;
                boolean known = id != MISSING_ID && WorldConfiguration.inBounds(wy);
                if (!known) { out[cell] = MasonLights.CELL_UNKNOWN; continue; }
                BlockType type = BlockIds.of(id);
                boolean blocked = BlockOpacity.isOpaque(type);
                if (type == BlockType.OAK_DOOR) {
                    blocked = !DoorState.parse(world.getBlockStateAt(wx, wy, wz)).isOpen();
                } else if (type == BlockType.AIR && y > 0
                        && BlockIds.of(Short.toUnsignedInt(ids[((y - 1) * SIZE + z) * SIZE + x])) == BlockType.OAK_DOOR) {
                    // Door models occupy two vertical cells but are anchored in the lower one.
                    blocked = !DoorState.parse(world.getBlockStateAt(wx, wy - 1, wz)).isOpen();
                }
                out[cell] = blocked ? MasonLights.CELL_SOLID : MasonLights.CELL_OPEN;
            }
        }
    }

    public void suspend() {
        if (volumes != null) volumes.reset();
        previousWorld = null;
    }

    @Override public void close() {
        if (volumes != null) { volumes.close(); volumes = null; }
        previousWorld = null;
    }
}
