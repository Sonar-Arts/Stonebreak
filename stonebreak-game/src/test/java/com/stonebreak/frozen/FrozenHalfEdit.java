package com.stonebreak.frozen;


import com.stonebreak.blocks.BlockType;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenHalfEdit(FrozenHalfCell before, FrozenHalfCell after) {

    private static final Pattern FORMAT = Pattern.compile("half:([XYZ]):(\\d{1,5}),(\\d{1,5})>(\\d{1,5}),(\\d{1,5})");

    /** The edit {@code text} describes; null when it describes none, or one no player can make. */
    public static FrozenHalfEdit parse(String text) {
        Matcher m = text == null ? null : FORMAT.matcher(text);
        if (m == null || !m.matches()) {
            return null;
        }
        FrozenHalfCell.Axis axis = FrozenHalfCell.Axis.valueOf(m.group(1));
        BlockType[] blocks = new BlockType[4];
        for (int i = 0; i < 4; i++) {
            int id = Integer.parseInt(m.group(2 + i));
            blocks[i] = id == 0 ? null : BlockType.getById(id);
            if (id != 0 && (blocks[i] == null || !blocks[i].fillsHalf()
                    || blocks[i].isSlab() != (axis == FrozenHalfCell.Axis.Y))) {
                return null;
            }
        }
        FrozenHalfEdit edit = new FrozenHalfEdit(new FrozenHalfCell(axis, blocks[0], blocks[1]), new FrozenHalfCell(axis, blocks[2], blocks[3]));
        return edit.isPossible() ? edit : null;
    }

    /** The rules of {@link FrozenHalfCell#filledBy} and {@link FrozenHalfCell#broken}, the only edits a player makes. */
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
        FrozenHalfCell more = isPlacement() ? after : before;
        FrozenHalfCell less = isPlacement() ? before : after;
        return less.low() == null ? more.low() : more.high();
    }

    @Override
    public String toString() {
        return "half:" + before.axis() + ":" + ids(before) + ">" + ids(after);
    }

    private static String ids(FrozenHalfCell cell) {
        return id(cell.low()) + "," + id(cell.high());
    }

    private static int id(BlockType block) {
        return block == null ? 0 : block.getId();
    }
}
