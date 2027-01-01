package com.stonebreak.blocks.stalagmite;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.BlocksAbi.sbg_stalagmite_world;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3i;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Rules for {@link BlockType#LIMESTONE_STALAGMITE}: a 1, 2 or 3 block formation that stands on
 * a floor or hangs from a ceiling.
 *
 * <p>A stalagmite is a vertical run of stalagmite cells. The <b>anchor</b> is the cell attached
 * to the floor (upright) or ceiling (hanging); its {@link StalagmiteState} holds size, hanging
 * and facing, and selects the flipped/rotated model the renderer draws, whose geometry reaches
 * through the rest of the run. Every other cell holds the same block with a part state —
 * {@link #UPPER} above an upright anchor, {@link #LOWER} below a hanging one. Part cells draw
 * nothing (the renderer registers empty stamps for them) but are real cells, so nothing can be
 * placed inside a stalagmite and targeting resolves any cell to its anchor.
 *
 * <p>Ownership is geometric: a part cell belongs to the nearest anchor in its direction, and only
 * if that anchor's size reaches it. That lets a break be resolved from the world as it is
 * afterwards, without knowing the broken cell's state.
 */
public final class Stalagmite {
    public static final int MAX_SIZE = 3;
    /** Part of an upright stalagmite whose anchor is below. */
    public static final String UPPER = "StalagmiteUpper";
    /** Part of a hanging stalagmite whose anchor is above. */
    public static final String LOWER = "StalagmiteLower";

    private static final int H = WorldConfiguration.MAX_Y;
    private static final int LO = WorldConfiguration.MIN_Y;

    private Stalagmite() {}

    /** Block + state reads and writes the rules need; {@link #of(World)} adapts a real world. */
    public interface Cells {
        BlockType block(int x, int y, int z);
        String state(int x, int y, int z);
        void set(int x, int y, int z, BlockType block, String state);
    }

    public static Cells of(World world) {
        return new Cells() {
            @Override public BlockType block(int x, int y, int z) { return world.getBlockAt(x, y, z); }
            @Override public String state(int x, int y, int z) { return world.getBlockStateAt(x, y, z); }
            @Override public void set(int x, int y, int z, BlockType block, String state) {
                if (world.getBlockAt(x, y, z) != block) {
                    world.setBlockAt(x, y, z, block, false);
                }
                if (block != BlockType.AIR) {
                    world.setBlockStateAt(x, y, z, state);
                }
            }
        };
    }

    /**
     * The anchor Y of the stalagmite occupying {@code (x, y, z)}, or {@code Integer.MIN_VALUE}
     * when the cell is not part of one (including an orphaned part cell).
     */
    public static int anchorY(Cells cells, int x, int y, int z) {
        return ask(cells, (s, world) -> BlocksAbi.sbg_stalagmite_anchor(GameContent.handle(), world, x, y, z));
    }

    /** Writes a stalagmite with its anchor at {@code (x, y, z)}. Its cells must be clear. */
    public static void place(Cells cells, int x, int y, int z, StalagmiteState state) {
        ask(cells, (s, world) -> GameLibrary.check(BlocksAbi.sbg_stalagmite_place(GameContent.handle(), world, x, y, z, state.in(s))));
    }

    /** Whether {@link #grow} would succeed: below full size, with air where the next cell goes. */
    public static boolean canGrow(Cells cells, int x, int y, int z) {
        return ask(cells, (s, world) -> GameLibrary.check(BlocksAbi.sbg_stalagmite_can_grow(GameContent.handle(), world, x, y, z))) != 0;
    }

    /**
     * Grows the stalagmite containing {@code (x, y, z)} by one size — upward when it stands,
     * downward when it hangs.
     *
     * @return the cells written (the new part cell first, then the anchor), or an empty list
     *         when it cannot grow
     */
    public static List<Vector3i> grow(Cells cells, int x, int y, int z) {
        return ask(cells, (s, world) -> {
            MemorySegment out = s.bytes(8);
            return GameLibrary.check(BlocksAbi.sbg_stalagmite_grow(GameContent.handle(), world, x, y, z, out)) == 0 ? List.of() : column(x, z, out, 2);
        });
    }

    /**
     * Clears everything that goes with a cell at {@code (x, y, z)} that was just broken (it
     * already reads as non-stalagmite): the rest of its own stalagmite, and every stalagmite that
     * stood on or hung from a cleared cell — repeatedly, so stacks collapse whole.
     *
     * @param brokeStalagmite true when the broken cell itself was a stalagmite
     * @return every cell cleared here, and the anchors of the stalagmites that fell off
     *         (each of those drops one item; the broken cell's own drop is the caller's)
     */
    public static BreakResult breakAt(Cells cells, int x, int y, int z, boolean brokeStalagmite) {
        int most = H - LO; // a column of the world
        return ask(cells, (s, world) -> {
            MemorySegment removed = s.bytes(4L * most), fallen = s.bytes(4L * most), fell = s.bytes(4);
            int count = GameLibrary.check(BlocksAbi.sbg_stalagmite_break(GameContent.handle(), world, x, y, z, brokeStalagmite ? 1 : 0,
                    removed, fallen, most, fell));
            return new BreakResult(column(x, z, removed, count), column(x, z, fallen, fell.get(ValueLayout.JAVA_INT, 0)));
        });
    }

    /** The cells of a column at the ys in {@code from}. */
    private static List<Vector3i> column(int x, int z, MemorySegment from, int count) {
        List<Vector3i> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(new Vector3i(x, from.getAtIndex(ValueLayout.JAVA_INT, i), z));
        return out;
    }

    /** Asks with a {@code sbg_stalagmite_world} over {@code cells}. */
    private static <T> T ask(Cells cells, BiFunction<Scratch, MemorySegment, T> question) {
        return new WorldCells() {
            @Override
            public BlockType block(long x, long y, long z) {
                return cells.block((int) x, (int) y, (int) z);
            }

            @Override
            public String state(long x, long y, long z) {
                return cells.state((int) x, (int) y, (int) z);
            }

            @Override
            public void set(long x, long y, long z, BlockType block, String payload) {
                cells.set((int) x, (int) y, (int) z, block, payload);
            }
        }.lend(lent -> {
            try (Scratch s = Scratch.open()) {
                MemorySegment world = s.bytes(sbg_stalagmite_world.BYTES);
                sbg_stalagmite_world.set_cells(world, lent);
                sbg_stalagmite_world.set_min_y(world, LO);
                sbg_stalagmite_world.set_max_y(world, H);
                return question.apply(s, world);
            }
        });
    }

    /** Cells cleared by {@link #breakAt}, and the anchors of whole stalagmites that fell. */
    public record BreakResult(List<Vector3i> removed, List<Vector3i> fallenAnchors) {}
}
