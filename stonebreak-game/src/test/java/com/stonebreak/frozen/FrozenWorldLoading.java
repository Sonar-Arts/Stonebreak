package com.stonebreak.frozen;

import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.world.save.model.WorldData;

import java.io.IOException;

/**
 * How {@code SaveService.loadWorld} opened a world until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenWorldLoading {

    /** {@code SaveService.LoadResult}. */
    public record LoadResult(boolean success, String error, WorldData worldData, PlayerData playerData, String playerNotice, String worldNotice,
                             boolean isIncompatible) {
        LoadResult(boolean success, String error, WorldData worldData, PlayerData playerData, String playerNotice, String worldNotice) {
            this(success, error, worldData, playerData, playerNotice, worldNotice, false);
        }

        static LoadResult worldMissing() {
            return failed("World metadata not found");
        }

        static LoadResult failed(String error) {
            return new LoadResult(false, error, null, null, null, null);
        }

        static LoadResult incompatible(String reason) {
            return new LoadResult(false, reason, null, null, null, null, true);
        }
    }

    private final FrozenFileSaveRepository repository;

    public FrozenWorldLoading(String worldPath) {
        repository = new FrozenFileSaveRepository(worldPath);
    }

    public LoadResult loadWorld() {
        long start = System.currentTimeMillis();
        try {
            var worldOpt = repository.loadWorld();
            if (worldOpt.isPresent()) {
                System.out.printf("[LOAD] World metadata loaded in %dms%n", System.currentTimeMillis() - start);
                LoadResult refused = refuseIfIncompatible(worldOpt.get());
                return refused != null ? refused : loadPlayerInto(worldOpt.get(), null);
            }
            if (!repository.hasSavedWorldContent()) {
                return LoadResult.worldMissing();
            }
            return rebuildWorldData("metadata.json is missing but the world has saved data", null);
        } catch (FrozenUnreadableSaveFileException e) {
            System.err.println("[LOAD] " + e.getMessage());
            java.nio.file.Path aside;
            try {
                aside = repository.setWorldFileAside();
            } catch (IOException moveFailure) {
                // Opening the world anyway would overwrite the damaged file on the next save.
                return LoadResult.failed("World metadata is unreadable and could not be set aside ("
                    + moveFailure.getMessage() + "); the world was not opened.");
            }
            return rebuildWorldData(e.getMessage(), aside);
        } catch (IOException | RuntimeException e) {
            System.err.printf("[LOAD] Failed in %dms: %s%n", System.currentTimeMillis() - start, e.getMessage());
            return LoadResult.failed("World metadata could not be read (" + e.getMessage()
                + "); the world was not opened.");
        }
    }

    private LoadResult rebuildWorldData(String why, java.nio.file.Path aside) {
        String kept = aside == null ? "" : " (the damaged file was kept as " + aside.getFileName() + ")";
        java.util.Optional<WorldData> record;
        try {
            record = repository.loadWorldCreationRecord();
        } catch (IOException | RuntimeException e) {
            return LoadResult.failed("World metadata is lost" + kept + " and world.json cannot replace it ("
                + e.getMessage() + "); the world was not opened.");
        }
        if (record.isEmpty()) {
            return LoadResult.failed("World metadata is lost" + kept
                + " and there is no world.json to rebuild it from; the world was not opened.");
        }
        LoadResult refused = refuseIfIncompatible(record.get());
        if (refused != null) {
            return refused;
        }
        String notice = "This world's metadata could not be read" + kept + "; it was rebuilt from world.json."
            + " The terrain is unchanged, but play time, world time, weather and world settings were reset.";
        System.err.println("[LOAD] " + why + ": " + notice);
        return loadPlayerInto(record.get(), notice);
    }

    /**
     * Null when this build can open the world; else the refusal. An incompatible world (another save format,
     * other bounds) is never opened, rewritten or deleted - no migration (pre-alpha rule).
     */
    private LoadResult refuseIfIncompatible(WorldData data) {
        FrozenWorldFormat.Check check = FrozenWorldFormat.check(data, repository.worldRoot());
        if (check.compatible()) {
            return null;
        }
        System.err.println("[LOAD] " + check.reason());
        return LoadResult.incompatible(check.reason());
    }

    /**
     * Loads {@code player.json} apart from the world metadata, so a damaged player file can never
     * make the world look new (issue #358). An unreadable file is moved aside and the player
     * starts fresh in the loaded world; the result's {@link LoadResult#getPlayerNotice} says so.
     */
    private LoadResult loadPlayerInto(WorldData data, String worldNotice) {
        try {
            return new LoadResult(true, null, data, repository.loadPlayer().orElse(null), null, worldNotice);
        } catch (IOException | RuntimeException e) {
            System.err.println("[LOAD] player.json is unreadable: " + e.getMessage());
            String notice;
            try {
                java.nio.file.Path aside = repository.setPlayerFileAside();
                notice = "Your saved player data could not be read; it was kept as "
                    + aside.getFileName() + " and you start fresh.";
            } catch (IOException moveFailure) {
                notice = "Your saved player data could not be read or set aside ("
                    + moveFailure.getMessage() + "); the next save will replace it.";
            }
            System.err.println("[LOAD] " + notice);
            return new LoadResult(true, null, data, null, notice, worldNotice);
        }
    }
}
