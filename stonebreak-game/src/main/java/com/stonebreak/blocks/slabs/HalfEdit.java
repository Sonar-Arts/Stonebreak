package com.stonebreak.blocks.slabs;

import com.stonebreak.blocks.BlockType;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A player's edit of one half of a {@link HalfCell}: a slab or wall put in the open half beside another, or one of
 * two different ones broken. Neither can be told from the cell's block alone, so the block-change intent carries
 * what the cell held and what it is to hold, as {@code half:<axis>:<low>,<high>><low>,<high>} in block ids (0 = empty
 * half). The server applies it only to a cell that still holds {@code before}. Emptying the cell is an ordinary break.
 */
public record HalfEdit(HalfCell before, HalfCell after) {

    private static final Pattern FORMAT = Pattern.compile("half:([XYZ]):(\\d{1,5}),(\\d{1,5})>(\\d{1,5}),(\\d{1,5})");

    /** The edit {@code text} describes; null when it describes none, or one no player can make. */
    public static HalfEdit parse(String text) {
        Matcher m = text == null ? null : FORMAT.matcher(text);
        if (m == null || !m.matches()) {
            return null;
        }
        HalfCell.Axis axis = HalfCell.Axis.valueOf(m.group(1));
        BlockType[] blocks = new BlockType[4];
        for (int i = 0; i < 4; i++) {
            int id = Integer.parseInt(m.group(2 + i));
            blocks[i] = id == 0 ? null : BlockType.getById(id);
            if (id != 0 && (blocks[i] == null || !blocks[i].fillsHalf()
                    || blocks[i].isSlab() != (axis == HalfCell.Axis.Y))) {
                return null;
            }
        }
        HalfEdit edit = new HalfEdit(new HalfCell(axis, blocks[0], blocks[1]), new HalfCell(axis, blocks[2], blocks[3]));
        return edit.isPossible() ? edit : null;
    }

    /** The rules of {@link HalfCell#filledBy} and {@link HalfCell#broken}, the only edits a player makes. */
    private boolean isPossible() {
        if (after.isEmpty()) {
            return false;
        }
        return isPlacement()
                ? after.isFull() && after.equals(before.filledBy(block()))
                : after.equals(before.broken(false)) || after.equals(before.broken(true));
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
        return "half:" + before.axis() + ":" + ids(before) + ">" + ids(after);
    }

    private static String ids(HalfCell cell) {
        return id(cell.low()) + "," + id(cell.high());
    }

    private static int id(BlockType block) {
        return block == null ? 0 : block.getId();
    }
}
