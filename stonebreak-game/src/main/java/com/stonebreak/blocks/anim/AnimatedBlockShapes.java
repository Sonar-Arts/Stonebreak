package com.stonebreak.blocks.anim;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.door.DoorState;
import com.stonebreak.world.World;

import java.lang.foreign.MemorySegment;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Model-derived collision/targeting shapes for animated blocks (doors).
 *
 * <p>Nothing here is hardcoded to a particular asset: the shape of a
 * (blockType, state) is the AABB of the SBO's model geometry <em>posed at the
 * state clip's end pose</em> by the engine's native rig — the same posing and
 * skinning {@code SbeEntityRenderer} draws with (skin matrices
 * {@code W_pose · W_rest⁻¹}, deformed on the CPU by the native skinning). Re-export
 * the asset with a different hinge, size or swing and collision follows automatically.
 *
 * <p>Shapes are cached per (type, state); a failed computation falls back to
 * the full unit cell (safe, just blocky) and logs once.
 */
public final class AnimatedBlockShapes {

    /** (blockTypeName + "/" + stateName) → settled model-space AABB. */
    private static final Map<String, float[]> CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, CACHE::clear);
    }

    private AnimatedBlockShapes() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * World-space AABB {@code {minX,minY,minZ,maxX,maxY,maxZ}} of the animated
     * block at {@code (x, y, z)} in its settled pose, honoring the door's
     * facing orientation. This is the single shape used by player collision,
     * raycast targeting and the breaking overlay.
     */
    public static float[] worldAabb(World world, int x, int y, int z, BlockType type) {
        String full = world.getRawBlockStateAt(x, y, z);
        String raw = com.stonebreak.blocks.BlockMeta.payload(full);
        if (type == BlockType.OAK_DOOR || DoorState.isDoorState(raw)) {
            DoorState door = DoorState.parse(raw);
            return door.modelBoxToWorld(settledModelAabb(type, door.renderState()), x, y, z);
        }
        if (com.stonebreak.blocks.torch.TorchBlock.isTorch(type)) {
            // Hand-sized targeting box (the model is only 2 px wide), no collision.
            return com.stonebreak.blocks.torch.TorchState.parse(raw).worldAabb(x, y, z);
        }
        float[] m = turned(settledModelAabb(type, plainRenderState(type, full)),
                com.stonebreak.blocks.BlockFacing.quarterTurns(type, full));
        // Plain block SBOs are centred on the model origin; AnimatedBlockRenderer draws that
        // origin at the cell centre, so the box sits there too.
        float c = PLAIN_MODEL_ANCHOR;
        return new float[]{x + c + m[0], y + c + m[1], z + c + m[2],
                x + c + m[3], y + c + m[4], z + c + m[5]};
    }

    /**
     * The SBO state a plain (non-door, non-torch) animated block shows for its whole raw state: the animation
     * state the server set ({@code World.setBlockAnimState}) when the SBO has it; else the clip its own state
     * names ({@code prefix:state=<clip>;payload}, a campfire's cooking - keyed by the state alone so every
     * payload doesn't miss the clip); else the SBO's default state. Shared with the renderer.
     */
    public static String plainRenderState(BlockType type, String raw) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_block_shown_state(GameContent.handle(), type.getId(), s.of(raw), out, cap));
        }
    }

    /** A model-space box turned {@code quarterTurns} x 90 degrees about +Y (JOML rotateY, as the renderer's yaw). */
    static float[] turned(float[] m, int quarterTurns) {
        int t = Math.floorMod(quarterTurns, 4);
        if (t == 0) return m;
        float[] a = turnXZ(m[0], m[2], t);
        float[] b = turnXZ(m[3], m[5], t);
        return new float[]{Math.min(a[0], b[0]), m[1], Math.min(a[1], b[1]),
                Math.max(a[0], b[0]), m[4], Math.max(a[1], b[1])};
    }

    private static float[] turnXZ(float x, float z, int t) {
        return switch (t) {
            case 1 -> new float[]{z, -x};
            case 2 -> new float[]{-x, -z};
            default -> new float[]{-z, x};
        };
    }

    /**
     * Where a plain (non-door, non-torch) animated block's model origin sits in its cell, on every
     * axis: such SBOs are authored like static blocks, spanning -0.5..0.5 about the origin. The
     * renderer and this class's world boxes must agree, or the block is targeted off its model.
     */
    public static final float PLAIN_MODEL_ANCHOR = 0.5f;

    /**
     * Model-space AABB of the block's geometry posed at the given state
     * clip's end pose (the pose a play-once clip holds). Cached.
     */
    public static float[] settledModelAabb(BlockType type, String stateName) {
        return CACHE.computeIfAbsent(type.name() + '/' + stateName, key -> {
            try (Scratch s = Scratch.open()) {
                MemorySegment box = s.bytes(24);
                GameLibrary.check(BlocksAbi.sbg_block_settled_box(GameContent.handle(), type.getId(), s.of(stateName), box));
                return Scratch.floats(box, 6);
            }
        });
    }
}
