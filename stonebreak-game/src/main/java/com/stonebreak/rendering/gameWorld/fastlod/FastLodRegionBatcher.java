package com.stonebreak.rendering.gameWorld.fastlod;

import com.openmason.engine.voxel.mms.mmsCore.MmsMeshData;
import com.openmason.engine.voxel.mms.mmsCore.MmsVertexFormat;
import com.openmason.engine.voxel.terrain.MasonTerrain;
import com.openmason.engine.voxel.terrain.TerrainMeshes;
import com.openmason.engine.vram.VramPolicy;
import com.stonebreak.world.operations.WorldConfiguration;

/**
 * The FastLOD nodes' meshes on the GPU: two {@link TerrainMeshes} of the engine's terrain pass, ground and sea sheets, in
 * regions of 16x16 chunk columns with one draw call each. A frame: {@link #begin}, {@link #add} the solid nodes that show,
 * {@link #end}, then {@link #drawTerrain} and {@link #drawWater} as often as wanted. Nodes under a cross-fade draw alone
 * ({@link TerrainMeshes.Mesh#draw}), with their own {@code u_lodFade}.
 *
 * <p>GL thread only. Owned by {@code WorldRenderer}; survives world swaps (nodes free their meshes through the LOD
 * manager's clean-up queue).
 */
public final class FastLodRegionBatcher {

    /** LOD regions span 16x16 chunk columns. */
    public static final int LOD_REGION_SHIFT = 4;

    /** Nearest region first, so that near hills hide far ground before it is shaded. */
    private static final boolean SORT_REGIONS = OctreeLodRenderer.frontToBack()
            && !"off".equalsIgnoreCase(System.getProperty("stonebreak.fastlod.sortRegions", "on"));

    private static volatile FastLodRegionBatcher active;

    /** The live batcher, for the overlay and the capture hooks. */
    public static FastLodRegionBatcher active() {
        return active;
    }

    /** World origin of the LOD region holding a chunk column, along one axis. */
    public static float regionOrigin(int chunkCoord) {
        return (float) (((chunkCoord >> LOD_REGION_SHIFT) << LOD_REGION_SHIFT) * WorldConfiguration.CHUNK_SIZE);
    }

    private final TerrainMeshes terrain = MasonTerrain.shared().createMeshes(MmsVertexFormat.active().lodFormat(),
            VramPolicy.Pool.LOD_TERRAIN);
    private final TerrainMeshes water = MasonTerrain.shared().createMeshes(MmsVertexFormat.active().waterFormat(),
            VramPolicy.Pool.LOD_WATER);
    /** This frame's nodes are picked. */
    private boolean picked;
    private int publishedDraws, publishedCommands;

    public FastLodRegionBatcher() {
        active = this;
    }

    /** Uploads one packed node mesh; null when it cannot join a region (the caller then draws it on its own). */
    public TerrainMeshes.Mesh upload(boolean ofWater, int chunkX, int chunkZ, MmsMeshData mesh) {
        if (mesh == null || mesh.isEmpty() || !mesh.isPacked() || !mesh.hasShortIndices()) return null;
        return (ofWater ? water : terrain).add(chunkX >> LOD_REGION_SHIFT, 0, chunkZ >> LOD_REGION_SHIFT, mesh);
    }

    /** Starts a frame: closes the last one's counters, gives unused memory back, picks nothing yet. */
    public void begin() {
        TerrainMeshes.Stats ground = terrain.stats(), sheets = water.stats();
        publishedDraws = ground.draws() + sheets.draws();
        publishedCommands = ground.commands() + sheets.commands();
        terrain.trim();
        water.trim();
        terrain.begin();
        water.begin();
        picked = false;
    }

    /** Picks a solid node's mesh. */
    public void add(boolean ofWater, TerrainMeshes.Mesh mesh) {
        (ofWater ? water : terrain).list(mesh);
    }

    /** Ends picking; {@code eyeX}, {@code eyeZ} = the camera's block. */
    public void end(double eyeX, double eyeZ) {
        if (SORT_REGIONS) {
            terrain.endNearestFirst(eyeX, 0, eyeZ);
        } else {
            terrain.end();
        }
        water.end();
        picked = true;
    }

    public void drawTerrain() {
        if (picked) terrain.draw();
    }

    /** Twice a frame: the water pass's depth and colour rounds. */
    public void drawWater() {
        if (picked) water.draw();
    }

    public TerrainMeshes.Stats stats(boolean ofWater) {
        return (ofWater ? water : terrain).stats();
    }

    public int publishedRegionDraws() {
        return publishedDraws;
    }

    public int publishedCommands() {
        return publishedCommands;
    }

    public void cleanup() {
        terrain.close();
        water.close();
        if (active == this) active = null;
    }
}
