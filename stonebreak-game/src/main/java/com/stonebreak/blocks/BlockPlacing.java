package com.stonebreak.blocks;

import com.openmason.engine.model.Facing;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.PlayerAbi.sbg_settled;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.world.World;

import java.lang.foreign.MemorySegment;

/** What the server makes of a block that a client has put down ({@code sbg_place_settle}), by the rules the client placed it by. */
public final class BlockPlacing {

    private BlockPlacing() {
    }

    /**
     * What a placed block is like where the server has it.
     *
     * @param refused it cannot be there after all
     * @param state   its own state, or null for none to write
     * @param facing  the facing to set, or null for none
     * @param told    clients have to hear of it
     */
    public record Settled(boolean refused, String state, Facing facing, boolean told) {
    }

    /**
     * For {@code block}, which is in its cell already in the place of {@code before}.
     *
     * @param proposed what the placer's client says of its state: it knows how its player stood; empty for nothing, then it goes by where the
     *                 server has the placer
     */
    public static Settled settle(World world, int x, int y, int z, BlockType block, BlockType before, String proposed,
                                 double placerX, double placerZ, float placerYaw) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_settled.BYTES), cell = s.ints(x, y, z), says = s.of(proposed);
            String state = s.text((text, cap) -> WorldCells.of(world).lend(cells -> PlayerAbi.sbg_place_settle(GameContent.handle(), cells, cell,
                    block.getId(), before.getId(), says, placerX, placerZ, placerYaw, out, text, cap)));
            int facing = sbg_settled.get_facing(out);
            return new Settled(sbg_settled.get_refused(out) != 0, state, facing == GameAbi.SBG_NONE ? null : Facing.ofQuarterTurns(facing),
                    sbg_settled.get_told(out) != 0);
        }
    }
}
