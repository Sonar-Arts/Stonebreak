package com.stonebreak.blocks.anim;

import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.door.DoorState;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.model.draw.ClipLayers;
import com.openmason.engine.rendering.model.draw.ModelPoseSolver;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.RigClip;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Model-derived collision/targeting shapes for animated blocks (doors).
 *
 * <p>Nothing here is hardcoded to a particular asset: the shape of a
 * (blockType, state) is the AABB of the SBO's model geometry <em>posed at the
 * state clip's end pose</em> by the engine's native rig — the same posing and
 * skinning {@code SbeEntityRenderer} draws with (skin matrices
 * {@code W_pose · W_rest⁻¹}, deformed on the CPU by {@link Skin#deform}). Re-export
 * the asset with a different hinge, size or swing and collision follows automatically.
 *
 * <p>Shapes are cached per (type, state); a failed computation falls back to
 * the full unit cell (safe, just blocky) and logs once.
 */
public final class AnimatedBlockShapes {

    private static final Logger logger = LoggerFactory.getLogger(AnimatedBlockShapes.class);

    /** Full-cell fallback used when the model/clip cannot be resolved. */
    private static final float[] UNIT_CELL = {0f, 0f, 0f, 1f, 1f, 1f};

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
        String anim = com.stonebreak.blocks.BlockMeta.anim(raw);
        if (anim != null && hasState(type, anim)) {
            return anim;
        }
        String variant = com.stonebreak.blocks.BlockRenderState.meshVariantKey(
                com.stonebreak.blocks.BlockMeta.payload(raw));
        return variant != null ? variant : defaultStateOf(type);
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

    private static boolean hasState(BlockType type, String state) {
        BlockRegistry.BlockEntry entry = BlockRegistry.getInstance().getById(type.getId()).orElse(null);
        SBOParseResult sbo = entry != null ? entry.sboData() : null;
        if (sbo == null || !sbo.hasStates()) return false;
        for (var s : sbo.states()) {
            if (state.equals(s.name())) return true;
        }
        return false;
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
        String key = type.name() + '/' + stateName;
        float[] cached = CACHE.get(key);
        if (cached != null) return cached;
        float[] box;
        try {
            box = computeSettledModelAabb(type, stateName);
        } catch (Exception e) {
            logger.error("Failed to compute settled model bounds for {} state '{}' — "
                    + "falling back to the full cell", type.name(), stateName, e);
            box = UNIT_CELL;
        }
        CACHE.put(key, box);
        return box;
    }

    private static float[] computeSettledModelAabb(BlockType type, String stateName) throws Exception {
        BlockRegistry.BlockEntry entry = BlockRegistry.getInstance().getById(type.getId()).orElse(null);
        SBOParseResult sbo = entry != null ? entry.sboData() : null;
        if (sbo == null || !sbo.hasStates()) {
            return UNIT_CELL;
        }

        // Same geometry the renderer draws: the DEFAULT state's model, with
        // per-state clips posing it (AnimatedBlockRenderer.assetFor mirrors this).
        byte[] omo = sbo.stateOmoBytes(sbo.defaultStateName());
        if (omo == null) {
            return UNIT_CELL;
        }
        EntityGeometry geometry = EntityModelLoader.geometry(omo);

        byte[] clipBytes = sbo.clipBytesFor(stateName);
        RigClip clip = clipBytes != null ? RigClip.read(clipBytes) : null;

        float[] box = settledAabb(geometry, clip);
        logger.info("Settled model bounds for {} '{}': [{}, {}, {}] -> [{}, {}, {}]",
                type.name(), stateName, box[0], box[1], box[2], box[3], box[4], box[5]);
        return box;
    }

    /**
     * Model-space AABB {@code {minX,minY,minZ,maxX,maxY,maxZ}} of the vertices the parts draw, posed at
     * {@code clip}'s end pose (null clip = rest pose) — the pose a play-once clip holds, whatever the
     * clip's own loop flag. {@link #UNIT_CELL} when the geometry draws nothing.
     */
    static float[] settledAabb(EntityGeometry geometry, RigClip clip) {
        // A looping clip would wrap its end time back to the start; the settled pose is the end.
        ClipLayers end = clip == null ? ClipLayers.REST : ClipLayers.single(clip.looping(false), clip.duration());
        float[] box = geometry.posedBox(
                ModelPoseSolver.pose(geometry, end, new Matrix4f(), 0f, 0f, null, new JointPalette()));
        return box != null ? box : UNIT_CELL; // no geometry — shouldn't happen
    }

    private static String defaultStateOf(BlockType type) {
        BlockRegistry.BlockEntry entry = BlockRegistry.getInstance().getById(type.getId()).orElse(null);
        SBOParseResult sbo = entry != null ? entry.sboData() : null;
        return sbo != null && sbo.hasStates() ? sbo.defaultStateName() : "";
    }
}
