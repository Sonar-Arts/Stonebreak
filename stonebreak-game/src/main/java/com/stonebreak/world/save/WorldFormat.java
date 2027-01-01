package com.stonebreak.world.save;

import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.world.save.model.WorldData;

import java.nio.file.Path;

/**
 * Which saved worlds this build can open (cubic voxel runtime, Stonebreak #447), as libstonebreak says ({@code sbg_world_refusal}; the layout of a
 * world's folder is in {@code stonebreak/saves.h}). The game is pre-alpha: there is NO migration. A world written in another save format, or with
 * other vertical bounds / cube edge, is reported as an incompatible version - in the world list and when it is opened - and never loaded,
 * rewritten or deleted.
 */
public final class WorldFormat {

    /** The cubic format (cv_store cube + column records, SBC1 game blobs, double positions). */
    public static final int CURRENT_VERSION = SavesAbi.SBG_SAVE_FORMAT;

    /** Bounds a record without them describes: the old 0..256 column world of 16-wide chunks. */
    public static final long LEGACY_MIN_Y = SavesAbi.SBG_OLD_MIN_Y;
    public static final long LEGACY_MAX_Y = SavesAbi.SBG_OLD_MAX_Y;
    public static final int LEGACY_EDGE = SavesAbi.SBG_OLD_CUBE_EDGE;

    public static final String CUBES_DIR = "cubes";

    /** What the world list and every reason start with. ASCII only (the menu font has no dashes). */
    public static final String INCOMPATIBLE = "Incompatible version";

    private WorldFormat() {
    }

    /** The verdict on one world: compatible, or why not (a sentence for the player). */
    public record Check(boolean compatible, String reason) {
    }

    /** Checks a world's record against this build (format version, bounds, cube edge). Null data = OK. */
    public static Check check(WorldData data) {
        return check(data, null);
    }

    /**
     * {@link #check(WorldData)} plus what is on disk: column chunk files without a cube store are an old
     * world even when its record claims the current format (a hand-edited or half-written record).
     */
    public static Check check(WorldData data, Path worldDir) {
        if (data == null) return new Check(true, null);
        try (Scratch s = Scratch.open()) {
            String reason = s.text((out, cap) -> SavesAbi.sbg_world_refusal(data.getFormatVersion(), data.getMinY(), data.getMaxY(), data.getCubeEdge(),
                s.of(worldDir == null ? null : worldDir.toString()), out, cap));
            return new Check(reason == null, reason);
        }
    }

    /** True when {@code data} can be opened by this build (the world list's quick test). */
    public static boolean isCompatible(WorldData data) {
        return check(data).compatible();
    }
}
