package com.stonebreak.frozen;

import com.openmason.engine.physics.PhysicsWorld;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.ServerMutationSinks;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.voxel.BlockIds;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The block changes of {@code World.java} as they were before #480, with the systems that listened to them, over the voxels of a detached world that
 * is used for nothing else. What torches, animated blocks and containers did is left out. Never edit it to make a test pass.
 */
public final class FrozenWorld {

    private static final int WATER = 0, STATE = 1, SNOW = 2;
    private static final String PAYLOAD_ONLY = "#payload";

    private final World under;
    private final CubeWorld voxels;
    private final boolean detached;
    private final Map<CubePos, FrozenCube> cubes = new TreeMap<>(
        java.util.Comparator.comparingLong(CubePos::y).thenComparingLong(CubePos::z).thenComparingLong(CubePos::x));
    private final ServerMutationSinks sinks = new ServerMutationSinks();
    /** What fell off: position, block, state. */
    public final List<String> broken = new ArrayList<>();
    public interface SaveHook {
        void save(FrozenWorld world, FrozenCube cube);
    }

    private final List<SaveHook> saveHooks = new ArrayList<>();

    public final FrozenWaterSim waterSim;
    public final FrozenLeafDecaySystem leafDecay;
    public final FrozenSaplingGrowthSystem saplingGrowth;
    public final FrozenBlueberryBushGrowthSystem blueberryBushGrowth;
    public final FrozenKelpGrowthSystem kelpGrowth;
    public final FrozenWheatGrowthSystem wheatGrowth;
    public final FrozenSoilHydration soilHydration;

    public FrozenWorld(World under, WorldRandom random) {
        this.under = under;
        this.voxels = under.voxels();
        this.detached = true;
        waterSim = new FrozenWaterSim(new FrozenWorldFlowWorld(this));
        leafDecay = new FrozenLeafDecaySystem(new FrozenWorldLeafWorld(this));
        saplingGrowth = new FrozenSaplingGrowthSystem(new FrozenWorldSaplingWorld(this), random.stream("saplings"));
        blueberryBushGrowth = new FrozenBlueberryBushGrowthSystem(new FrozenWorldSaplingWorld(this), random.stream("blueberries"));
        kelpGrowth = new FrozenKelpGrowthSystem(new FrozenWorldSaplingWorld(this), random.stream("kelp"));
        wheatGrowth = new FrozenWheatGrowthSystem(new FrozenWorldSaplingWorld(this), random.stream("wheat"));
        soilHydration = new FrozenSoilHydration(new FrozenWorldSaplingWorld(this));
    }

    public void tick(float seconds) {
        waterSim.tick(seconds);
        leafDecay.tick(seconds);
        saplingGrowth.tick(seconds);
        blueberryBushGrowth.tick(seconds);
        kelpGrowth.tick(seconds);
        soilHydration.tick(seconds);
        wheatGrowth.tick(seconds);
    }

    /** A cube went and came back with what was saved of it. */
    public void reload(CubePos pos) {
        FrozenCube cube = getCube(pos.x(), pos.y(), pos.z());
        for (SaveHook h : saveHooks) h.save(this, cube);
        byte[] blob = cube.encodeBlob();
        cubes.remove(pos);
        waterSim.onCubeUnloaded(cube);
        leafDecay.onCubeUnloaded(cube);
        saplingGrowth.onCubeUnloaded(cube);
        blueberryBushGrowth.onCubeUnloaded(cube);
        kelpGrowth.onCubeUnloaded(cube);
        wheatGrowth.onCubeUnloaded(cube);
        soilHydration.onCubeUnloaded(cube);
        FrozenCube back = getCube(pos.x(), pos.y(), pos.z());
        back.decodeBlob(blob);
        waterSim.onCubeInstalled(back);
        leafDecay.onCubeInstalled(back);
        saplingGrowth.onCubeInstalled(back);
        blueberryBushGrowth.onCubeInstalled(back);
        kelpGrowth.onCubeInstalled(back);
        wheatGrowth.onCubeInstalled(back);
        soilHydration.onCubeInstalled(back);
    }

    public byte[] blob(CubePos pos) {
        FrozenCube cube = getCube(pos.x(), pos.y(), pos.z());
        for (SaveHook h : saveHooks) h.save(this, cube);
        return cube.encodeBlob();
    }

    void broken(Vector3dc at, BlockType block) {
        broken(at, block, null, null, 0, null);
    }

    void broken(Vector3dc at, BlockType block, String state, ItemType tool, int layers, Vector3dc near) {
        broken.add(at.x() + " " + at.y() + " " + at.z() + " " + block.name() + " " + state);
    }

    public ServerMutationSinks serverSinks() {
        return sinks;
    }

    CubeWorld voxels() {
        return voxels;
    }

    PhysicsWorld physics() {
        return under.physics().engine();
    }

    boolean isAuthoritative() {
        return true;
    }

    void addSaveHook(SaveHook hook) {
        saveHooks.add(hook);
    }

    String stateName(int id) {
        return under.blockStates().nameOf(id);
    }

    boolean hasCube(long cx, long cy, long cz) {
        return voxels.hasCube(cx, cy, cz);
    }

    boolean isLoaded(long x, long y, long z) {
        return WorldConfiguration.inBounds(y) && voxels.hasCube(x >> 5, y >> 5, z >> 5);
    }

    boolean isKnown(long x, long y, long z) {
        return voxels.get(x, y, z) != CubeWorld.MISSING;
    }

    FrozenCube getCube(long cx, long cy, long cz) {
        FrozenCube cube = cubes.get(new CubePos(cx, cy, cz));
        if (cube == null && voxels.hasCube(cx, cy, cz)) {
            cube = cubes.computeIfAbsent(new CubePos(cx, cy, cz), p -> new FrozenCube(this, p));
        }
        return cube;
    }

    private void ensureCube(long cx, long cy, long cz) {
        if (!voxels.hasCube(cx, cy, cz) && (cy << 5) + 32 > WorldConfiguration.MIN_Y && (cy << 5) < WorldConfiguration.MAX_Y) {
            voxels.createCube(cx, cy, cz, BlockType.AIR.getId());
        }
    }

    BlockType getBlockAt(long x, long y, long z) {
        int id = voxels.get(x, y, z);
        return id <= 0 ? BlockType.AIR : BlockIds.of(id);
    }

    public boolean setBlockAt(long x, long y, long z, BlockType type) {
        return setBlockAt(x, y, z, type, false, null);
    }

    boolean setBlockAt(long x, long y, long z, BlockType type, boolean player) {
        return setBlockAt(x, y, z, type, player, null);
    }

    public boolean setBlockAt(long x, long y, long z, BlockType blockType, boolean isPlayerModification, String placementState) {
        if (blockType == null || !WorldConfiguration.inBounds(y)) {
            return false;
        }
        if (detached) {
            ensureCube(x >> 5, y >> 5, z >> 5);
        }
        if (blockType == BlockType.AIR && getBlockAt(x, y, z).growsInWater()) {
            blockType = BlockType.WATER;
        }
        int prevId = voxels.set(x, y, z, blockType.getId());
        if (prevId == CubeWorld.MISSING) {
            return false;
        }
        BlockType previous = BlockIds.of(prevId);
        if (previous == blockType) {
            if (placementState != null && !placementState.isEmpty()) {
                setBlockStateAt(x, y, z, placementState);
            }
            return true;
        }
        clearCellLayers(x, y, z, blockType);
        touched(x, y, z);
        waterSim.onBlockChanged(x, y, z, previous, blockType);
        leafDecay.onBlockChanged(x, y, z, previous, blockType);
        saplingGrowth.onBlockChanged(x, y, z, previous, blockType);
        blueberryBushGrowth.onBlockChanged(x, y, z, previous, blockType);
        kelpGrowth.onBlockChanged(x, y, z, previous, blockType);
        wheatGrowth.onBlockChanged(x, y, z, previous, blockType);
        soilHydration.onBlockChanged(x, y, z, previous, blockType);
        if (placementState != null && !placementState.isEmpty()) {
            setBlockStateAt(x, y, z, placementState);
        }
        FrozenWaterPlants.popLoose(this, x, y, z);
        FrozenFarmland.onBlockChanged(this, x, y, z);
        return true;
    }

    private void clearCellLayers(long x, long y, long z, BlockType now) {
        if (voxels.getLayer(STATE, x, y, z) > 0) {
            voxels.setLayer(STATE, x, y, z, 0);
        }
        FrozenCube cube = cubes.get(CubePos.ofBlock(x, y, z));
        if (cube != null && cube.payloadState(FrozenCube.cellOf(x, y, z)) != null) {
            cube.setPayloadState(FrozenCube.cellOf(x, y, z), null);
        }
        if (now != BlockType.WATER && voxels.getLayer(WATER, x, y, z) > 0) {
            voxels.setLayer(WATER, x, y, z, 0);
        }
        if (now != BlockType.SNOW && voxels.getLayer(SNOW, x, y, z) > 0) {
            voxels.setLayer(SNOW, x, y, z, 0);
        }
    }

    boolean setBlockRaw(long x, long y, long z, BlockType blockType) {
        if (!WorldConfiguration.inBounds(y)) {
            return false;
        }
        ensureCube(x >> 5, y >> 5, z >> 5);
        int prev = voxels.set(x, y, z, blockType.getId());
        if (prev == CubeWorld.MISSING) {
            return false;
        }
        if (prev != blockType.getId()) {
            clearCellLayers(x, y, z, blockType);
            touched(x, y, z);
        }
        return true;
    }

    private void touched(long x, long y, long z) {
        under.physics().invalidateBlock(x, y, z);
    }

    public String getBlockStateAt(long x, long y, long z) {
        return BlockMeta.payload(getRawBlockStateAt(x, y, z));
    }

    public String getRawBlockStateAt(long x, long y, long z) {
        if (!WorldConfiguration.inBounds(y)) {
            return null;
        }
        FrozenCube cube = cubes.get(CubePos.ofBlock(x, y, z));
        if (cube != null) {
            String payload = cube.payloadState(FrozenCube.cellOf(x, y, z));
            if (payload != null) {
                return payload;
            }
        }
        int id = voxels.getLayer(STATE, x, y, z);
        return id > 0 ? under.blockStates().nameOf(id) : null;
    }

    public void setBlockStateAt(long x, long y, long z, String state) {
        if (!WorldConfiguration.inBounds(y)) {
            return;
        }
        if (!BlockMeta.hasMeta(state)) {
            String meta = BlockMeta.meta(getRawBlockStateAt(x, y, z));
            if (meta != null) {
                state = BlockMeta.compose(state == null || state.isBlank() ? null : state, meta);
            }
        }
        setRawBlockStateAt(x, y, z, state);
    }

    public void setRawBlockStateAt(long x, long y, long z, String state) {
        if (!WorldConfiguration.inBounds(y)) {
            return;
        }
        ensureCube(x >> 5, y >> 5, z >> 5);
        if (!voxels.hasCube(x >> 5, y >> 5, z >> 5)) {
            return;
        }
        String raw = state == null || state.isBlank() ? null : state;
        if (raw != null) {
            raw = BlockMeta.compose(BlockMeta.payload(raw), BlockMeta.meta(raw));
        }
        String variant = BlockRenderState.meshVariantKey(raw);
        int id = under.blockStates().idOf(variant);
        if (id == 0 && raw != null) {
            id = under.blockStates().idOf(PAYLOAD_ONLY);
        }
        int previousId = voxels.setLayer(STATE, x, y, z, id);
        FrozenCube cube = getCube(x >> 5, y >> 5, z >> 5);
        if (cube != null) {
            cube.setPayloadState(FrozenCube.cellOf(x, y, z), raw != null && !Objects.equals(raw, variant) ? raw : null);
            if (previousId != id) {
                cube.markPayloadDirty();
            }
        }
        touched(x, y, z);
    }

    int getWaterValueAt(long x, long y, long z) {
        int id = voxels.get(x, y, z);
        if (id == BlockType.SEAWEED.getId() || id == BlockType.KELP.getId()) {
            return 0;
        }
        if (id != BlockType.WATER.getId()) {
            return -1;
        }
        int raw = voxels.getLayer(WATER, x, y, z);
        return raw < 0 ? -1 : FrozenVoxelLayers.waterToGame(raw);
    }

    boolean setWaterValueAt(long x, long y, long z, int value) {
        if (!WorldConfiguration.inBounds(y)) {
            return false;
        }
        int prev = voxels.setLayer(WATER, x, y, z, FrozenVoxelLayers.waterToRaw(value));
        if (prev == CubeWorld.MISSING) {
            return false;
        }
        under.physics().invalidateWater(x, y, z);
        return true;
    }

    boolean isWaterSourceAt(long x, long y, long z) {
        int value = getWaterValueAt(x, y, z);
        return value >= 0 && com.stonebreak.world.chunk.ChunkWaterLayer.level(value) == 0;
    }
}
