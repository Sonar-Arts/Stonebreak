package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.meatrack.MeatRackState;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Draws the food hanging on meat racks: each filled hook shows its food's voxelized sprite under
 * the twine loop on the crossbar, so a rack shows what it stores.
 *
 * <p>Voxelized items draw with the world shader in the drop pass, so each one is queued on the
 * {@link SocketItemQueue} like a mob's held item. The held frame stands a sprite's handle-to-tip diagonal
 * upright; the hook untilts it, so the food hangs the way its icon looks, its front toward the rack's south side.
 */
final class MeatRackItemRenderer {

    /** Hook centres across the rack in block units, matching the twine loops in SB_Meat_Rack. */
    private static final float[] HOOK_X = {4.5f / 16f, 8.0f / 16f, 11.5f / 16f};
    /** Where a hanging sprite is centred, just under the loops. */
    private static final float HANG_Y = 8.0f / 16f;
    /** Neighbouring pieces overlap a little: the middle one hangs a hair in front. */
    private static final float[] HOOK_Z = {0.5f, 0.5f + 0.6f / 16f, 0.5f};
    /** Sprite size in blocks (the 16-pixel icon is one socket unit). */
    private static final float SCALE = 0.3f;
    /** No point drawing food the size of a pixel. */
    private static final float MAX_DISTANCE = 48.0f;
    /** Undoes the held frame's tilt ({@link HeldItemFrames#SPRITE} turns the diagonal -45° about Z). */
    private static final float UNTILT = (float) Math.toRadians(45.0);
    /** The side hanging food shows its front to (the rack has no front of its own). */
    private static final com.openmason.engine.model.Facing FOOD_FACES = com.openmason.engine.model.Facing.SOUTH;

    private final SocketItemQueue queue;
    private final Matrix4f hook = new Matrix4f();
    private final Matrix4f local = new Matrix4f();

    MeatRackItemRenderer(SocketItemQueue queue) {
        this.queue = queue;
    }

    /** Hook {@code i}'s frame in the rack's cell (min corner at the origin): where its food hangs and how. */
    static Matrix4f hookFrame(int i, Matrix4f dest) {
        return dest.translation(HOOK_X[i], HANG_Y, HOOK_Z[i])
                .rotateY((float) Math.toRadians(FOOD_FACES.yawDegrees()))
                .rotateZ(UNTILT)
                .scale(SCALE);
    }

    /** Hooks a rack has. */
    static int hookCount() {
        return HOOK_X.length;
    }

    void queue(World world, org.joml.Vector3dc cameraPos) {
        if (world == null || cameraPos == null) {
            return;
        }
        float max2 = MAX_DISTANCE * MAX_DISTANCE;
        for (MeatRackState rack : world.getMeatRackRegistry().all()) {
            BlockPos p = rack.getPos();
            float dx = (float) (p.x() + 0.5 - cameraPos.x());
            float dy = (float) (p.y() + 0.5 - cameraPos.y());
            float dz = (float) (p.z() + 0.5 - cameraPos.z());
            if (dx * dx + dy * dy + dz * dz > max2 || rack.isEmpty()
                    // A display copy outlives a rack broken elsewhere; draw only standing racks.
                    || world.getBlockAt(p.x(), p.y(), p.z()) != BlockType.MEAT_RACK) {
                continue;
            }
            ItemStack[] hooks = rack.getSlots();
            for (int i = 0; i < hooks.length && i < HOOK_X.length; i++) {
                ItemStack food = hooks[i];
                if (food == null || food.isEmpty() || !(food.getItem() instanceof ItemType type)) {
                    continue;
                }
                RenderOrigin.modelAt(hook, p.x(), p.y(), p.z()).mul(hookFrame(i, local));
                // Hanging food stays a voxelized sprite (like the campfire's cooking blends).
                queue.addSpriteOnly(type, food.getState(), hook);
            }
        }
    }
}
