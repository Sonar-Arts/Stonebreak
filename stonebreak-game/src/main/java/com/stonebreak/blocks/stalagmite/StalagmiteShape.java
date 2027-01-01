package com.stonebreak.blocks.stalagmite;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * Collision and targeting boxes for stalagmites, measured from the SBO models.
 *
 * <p>Each size's model is cut into thin horizontal slices; a slice's box is the
 * XZ extent of every triangle crossing it, and equal neighbouring slices merge. The stepped
 * models come out as one box per tier (plus the rubble at the foot), so a body collides with
 * the spire it sees rather than a full block, and a ray passes through the open air beside it.
 *
 * <p>Boxes are then placed the way the renderer places the stamp — mirrored top to bottom for a
 * hanging stalagmite, turned by the stair facing's quarter turns — so what collides always
 * matches what is drawn. Re-export a model and the shape follows.
 */
public final class StalagmiteShape {

    private StalagmiteShape() {}

    public static List<float[]> worldBoxes(Stalagmite.Cells cells, int x, int y, int z) {
        int ay = Stalagmite.anchorY(cells, x, y, z);
        if (ay == Integer.MIN_VALUE) {
            return List.of();
        }
        List<float[]> local = placedBoxes(StalagmiteState.parse(cells.state(x, ay, z)));
        List<float[]> world = new ArrayList<>(local.size());
        for (float[] b : local) {
            world.add(new float[]{x + 0.5f + b[0], ay + 0.5f + b[1], z + 0.5f + b[2],
                    x + 0.5f + b[3], ay + 0.5f + b[4], z + 0.5f + b[5]});
        }
        return world;
    }

    /** Boxes for a state, relative to the anchor cell's centre. */
    public static List<float[]> placedBoxes(StalagmiteState state) {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(8);
            int count = GameLibrary.check(BlocksAbi.sbg_stalagmite_boxes(GameContent.handle(), state.in(s), at));
            return Scratch.boxes(at.get(ValueLayout.ADDRESS, 0).reinterpret(24L * count), count);
        }
    }
}
