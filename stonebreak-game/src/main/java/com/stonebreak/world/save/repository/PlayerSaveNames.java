package com.stonebreak.world.save.repository;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.Scratch;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * File names for remote players' saves, {@code players/<stem>.json} (issue #335), as libstonebreak makes them ({@code sbg_player_file}): a
 * reversible spelling of the name that no two players share, on no file system.
 */
public final class PlayerSaveNames {

    private PlayerSaveNames() {
    }

    /** {@code players/<stem>.json} stem for {@code username}. */
    public static String stem(String username) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> SavesAbi.sbg_player_file(units(s, username), length(username), out, cap));
        }
    }

    /** The stem the save used before #335 — read only, as a fallback for players saved then. */
    public static String legacyStem(String username) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> SavesAbi.sbg_player_file_before(units(s, username), length(username), out, cap));
        }
    }

    /** The name of a {@link #stem}. @throws IllegalArgumentException for what is none */
    public static String nameOf(String stem) {
        if (!stem.startsWith("@")) throw new IllegalArgumentException("no name of a save: '" + stem + "'");
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(2L * stem.length() + 2);
            int units = SavesAbi.sbg_player_of_file(s.of(stem.substring(1)), out, stem.length());
            if (units < 0) throw new IllegalArgumentException(GameLibrary.error());
            return new String(out.asSlice(0, 2L * units).toArray(ValueLayout.JAVA_CHAR));
        }
    }

    /** UTF-16 as it is: the file's name spells each unit. */
    static MemorySegment units(Scratch s, String name) {
        if (name == null) return MemorySegment.NULL;
        MemorySegment to = s.bytes(Math.max(1, 2L * name.length()));
        MemorySegment.copy(name.toCharArray(), 0, to, ValueLayout.JAVA_CHAR, 0, name.length());
        return to;
    }

    static int length(String name) {
        return name == null ? 0 : name.length();
    }
}
