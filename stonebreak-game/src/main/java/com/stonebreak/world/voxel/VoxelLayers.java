package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.world.chunk.ChunkWaterLayer;

/**
 * Stonebreak's per-cell game layers on the native {@link CubeWorld} ({@code cv_layer_*}): which host layer
 * holds what, and the WATER layer's raw encoding. One source of truth for the world, the native generator
 * config ({@code NativeCubeGenerator.Config.waterLayer/stateLayer/snowLayer}), saves and the network.
 *
 * <h2>Layers</h2>
 * <ul>
 *   <li>{@link #WATER} - water flow state of WATER cells, in the engine's {@code cv_fluid} encoding (so the
 *       native fluid mesher reads it directly): {@code level(0..7) | falling << 3 | source << 4 |
 *       (river flow octant + 1) << 5}; 0 = source. The game's own vocabulary is {@link ChunkWaterLayer}
 *       (0 source, 1..7 flowing, 8 falling, 9..16 river + octant); {@link #waterToGame} /
 *       {@link #waterToRaw} convert. Worldgen writes 0 for sources (config {@code waterSourceValue = 0})
 *       so an ocean cube's layer stays empty.</li>
 *   <li>{@link #STATE} - block-state id of the cell (its mesh-variant key, {@link BlockStateRegistry});
 *       0 = no state. Payload-carrying state strings (furnace inventories, crafting grids) keep their full
 *       text in the cube's game payload ({@code Cube}), the layer only holds the variant id.</li>
 *   <li>{@link #SNOW} - snow layer count 1..8 of SNOW cells; 0 = untracked (reads as 1).</li>
 * </ul>
 * All three are {@code SAVED | NETWORK | MESHED}: they are part of the cube record, travel with the cube
 * and change geometry.
 */
public final class VoxelLayers {

    public static final int WATER = WorldAbi.SBG_LAYER_WATER;
    public static final int STATE = WorldAbi.SBG_LAYER_STATE;
    public static final int SNOW = WorldAbi.SBG_LAYER_SNOW;

    /** Flags every Stonebreak layer is defined with. */
    public static final int FLAGS = CubeWorld.LAYER_SAVED | CubeWorld.LAYER_NETWORK | CubeWorld.LAYER_MESHED;

    private VoxelLayers() {
    }

    /** Defines the Stonebreak layers on a world. */
    public static void define(CubeWorld world) {
        world.defineLayer(WATER, FLAGS);
        world.defineLayer(STATE, FLAGS);
        world.defineLayer(SNOW, FLAGS);
    }

    /**
     * Raw WATER layer value -> the game's {@link ChunkWaterLayer} vocabulary (0 source, 1..7 flowing,
     * {@link ChunkWaterLayer#FALLING}, {@link ChunkWaterLayer#RIVER} + octant).
     */
    public static int waterToGame(int raw) {
        return WorldAbi.sbg_water_of(raw);
    }

    /** The game's water value -> raw WATER layer value (inverse of {@link #waterToGame}). */
    public static int waterToRaw(int game) {
        if (game > ChunkWaterLayer.MAX_VALUE) {
            throw new IllegalArgumentException("water value " + game);
        }
        return WorldAbi.sbg_water_stored(game);
    }
}
