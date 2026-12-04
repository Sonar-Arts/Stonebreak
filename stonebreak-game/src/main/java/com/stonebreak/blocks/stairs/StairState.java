package com.stonebreak.blocks.stairs;

import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.Facing;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;

import java.util.ArrayList;
import java.util.List;

/**
 * The LEGACY stair state, and its migration onto the generic facing.
 *
 * <p>Stairs used to keep their own facing - {@code stairs:facing=<NORTH|SOUTH|EAST|WEST>}, the direction the
 * staircase ascends toward - over a model authored ascending toward +Z. They now use the generic SBO facing
 * ({@code gameProperties.facing}, {@link com.stonebreak.blocks.SboFacing}). The models are unchanged: authored in
 * Open Mason facing -Z like every model, their front is the low step (at -Z) and they climb toward +Z. The generic
 * facing turns that front toward the placer, so the stairs ascend AWAY from them, exactly as before, and a
 * staircase that ascends toward A is the generic facing {@code A.opposite()} ({@link #genericFacing}) - the same
 * quarter turns the old state gave it. {@link #migrate} rewrites saved cells on load.
 */
public final class StairState {

    /** The legacy state prefix. */
    public static final String STATE_PREFIX = "stairs:";

    private StairState() {
    }

    /** True when {@code raw} is a legacy stair state string. */
    public static boolean isStairState(String raw) {
        return raw != null && raw.startsWith(STATE_PREFIX);
    }

    /**
     * The direction a legacy stair state ascends toward; tolerant of unknown keys, and anything unreadable is
     * SOUTH (the old authored direction).
     */
    public static Facing legacyAscending(String raw) {
        Facing facing = Facing.SOUTH;
        if (isStairState(raw)) {
            for (String pair : raw.substring(STATE_PREFIX.length()).split(";")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && "facing".equals(pair.substring(0, eq).trim())) {
                    facing = Facing.fromString(pair.substring(eq + 1).trim());
                }
            }
        }
        return facing;
    }

    /** The generic facing of a staircase that ascends toward {@code ascending}: its front faces the other way. */
    public static Facing genericFacing(Facing ascending) {
        return ascending.opposite();
    }

    /** The whole raw state (block meta) of a stair that ascends toward {@code climb}; {@code "^"} when unturned. */
    public static String climbing(Facing climb) {
        return BlockMeta.whole(BlockMeta.withFacing(null, genericFacing(climb)));
    }

    /** The direction a stair with generic facing {@code facing} ascends toward (none: the authored, south). */
    public static Facing ascending(Facing facing) {
        return (facing == null ? BlockMeta.AUTHORED_FRONT : facing).opposite();
    }

    /**
     * Rewrites the cube's legacy stair cells onto the generic facing (block meta, payload dropped). Run on the
     * authoritative world as a cube installs, before it streams: clients only ever see the new form.
     *
     * @return the number of cells migrated
     */
    public static int migrate(Cube cube) {
        World world = cube.world();
        List<long[]> cells = new ArrayList<>();
        List<String> raws = new ArrayList<>();
        cube.forEachRawState((x, y, z, raw) -> {
            if (isStairState(BlockMeta.payload(raw))) {
                BlockType type = world.getBlockAt(x, y, z);
                if (type != null && type.isStairs()) {
                    cells.add(new long[]{x, y, z});
                    raws.add(raw);
                }
            }
        });
        for (int i = 0; i < cells.size(); i++) {
            long[] c = cells.get(i);
            String raw = raws.get(i);
            String meta = BlockMeta.compose(null, BlockMeta.meta(raw)); // keep any other meta, drop the payload
            world.setRawBlockStateAt(c[0], c[1], c[2],
                    BlockMeta.withFacing(meta, genericFacing(legacyAscending(BlockMeta.payload(raw)))));
        }
        return cells.size();
    }
}
