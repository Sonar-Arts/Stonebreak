package com.stonebreak.blocks.slabs;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.BlocksAbi.sbg_half;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;

import java.lang.foreign.MemorySegment;


/**
 * A player's edit of one half of a {@link HalfCell}: a slab or wall put in the open half beside another, or one of
 * two different ones broken. Neither can be told from the cell's block alone, so the block-change intent carries
 * what the cell held and what it is to hold, as {@code half:<axis>:<low>,<high>><low>,<high>} in block ids (0 = empty
 * half). The server applies it only to a cell that still holds {@code before}. Emptying the cell is an ordinary break.
 */
public record HalfEdit(HalfCell before, HalfCell after) {

    /** The edit {@code text} describes; null when it describes none, or one no player can make. */
    public static HalfEdit parse(String text) {
        if (text == null) {
            return null;
        }
        try (Scratch s = Scratch.open()) {
            MemorySegment before = s.bytes(sbg_half.BYTES), after = s.bytes(sbg_half.BYTES);
            return BlocksAbi.sbg_half_edit_parse(GameContent.handle(), s.of(text), before, after) <= 0 ? null
                    : new HalfEdit(HalfCell.of(before), HalfCell.of(after));
        }
    }

    /** True when the edit adds a slab or wall, false when it breaks one. */
    public boolean isPlacement() {
        return !before.isFull();
    }

    /** The slab or wall placed or broken. */
    public BlockType block() {
        HalfCell more = isPlacement() ? after : before;
        HalfCell less = isPlacement() ? before : after;
        return less.low() == null ? more.low() : more.high();
    }

    @Override
    public String toString() {
        try (Scratch s = Scratch.open()) {
            MemorySegment from = before.in(s), to = after.in(s);
            return s.text((out, cap) -> BlocksAbi.sbg_half_edit_text(from, to, out, cap));
        }
    }
}
