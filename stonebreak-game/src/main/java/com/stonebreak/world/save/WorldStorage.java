package com.stonebreak.world.save;

import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.Scratch;

import java.nio.file.Path;

/**
 * Single source of truth for where worlds are stored on disk: each user's application-data directory, as libstonebreak finds it
 * ({@code sbg_save_folder}), so saves survive working-directory changes / reinstalls and never pollute the repository checkout. The
 * {@value #DATA_DIR_PROPERTY} system property overrides the platform choice.
 *
 * <p>All world paths produced here may be handed directly to {@code SaveService} and resolved against (e.g. {@code worldDir/lod}).
 */
public final class WorldStorage {

    /**
     * System property naming the application-data directory outright, in place of the
     * platform default (portable installs, and tests that must not touch the real worlds).
     */
    public static final String DATA_DIR_PROPERTY = "stonebreak.dataDir";

    private WorldStorage() {
    }

    /** Base directory that contains one subdirectory per world. */
    public static Path worldsRoot() {
        return folder(SavesAbi.SBG_FOLDER_WORLDS);
    }

    /**
     * Directory that holds manual world backups, a sibling of {@link #worldsRoot()}: every subdirectory of {@code worlds/} is a candidate world,
     * and a world's measured size is the walk of its own directory, so an archive belongs in neither.
     */
    public static Path backupsRoot() {
        return folder(SavesAbi.SBG_FOLDER_BACKUPS);
    }

    /**
     * The main menu showcase's folder (its far terrain only — the showcase world itself is never
     * saved). A sibling of {@link #worldsRoot()}, so world discovery never lists it.
     */
    public static Path menuShowcaseDir() {
        return folder(SavesAbi.SBG_FOLDER_SHOWCASE);
    }

    /** Directory for a single named world. */
    public static Path worldDir(String worldName) {
        return worldsRoot().resolve(worldName);
    }

    /** String form of {@link #worldDir(String)}, for APIs that take a path string (e.g. SaveService). */
    public static String worldPath(String worldName) {
        return worldDir(worldName).toString();
    }

    private static Path folder(int which) {
        try (Scratch s = Scratch.open()) {
            return Path.of(s.text((out, cap) -> SavesAbi.sbg_save_folder(which, s.of(System.getProperty(DATA_DIR_PROPERTY)),
                s.of(System.getProperty("user.home", ".")), out, cap)));
        }
    }
}
