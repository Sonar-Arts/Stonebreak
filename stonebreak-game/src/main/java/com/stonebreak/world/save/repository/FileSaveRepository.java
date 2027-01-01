package com.stonebreak.world.save.repository;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.SavesAbi.sbg_opened_world;
import com.stonebreak.abi.SavesAbi.sbg_saved_file;
import com.stonebreak.abi.SavesAbi.sbg_saved_player;
import com.stonebreak.abi.SavesAbi.sbg_saved_world;
import com.stonebreak.abi.Scratch;
import com.stonebreak.world.save.SaveService.LoadResult;
import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.world.save.model.WorldData;
import com.stonebreak.world.save.serialization.JsonPlayerSerializer;
import com.stonebreak.world.save.serialization.JsonWorldSerializer;
import com.stonebreak.world.save.serialization.SavedMemory;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The records in a world's folder, for {@link com.stonebreak.world.save.SaveService}: metadata, the host and the remote players. Which file is
 * which, how it is written and what happens to one that cannot be read is libstonebreak's ({@code stonebreak/saves.h}). Blocks live in the world's
 * native cube store. All methods are synchronous; callers decide threading.
 */
public class FileSaveRepository {

    /** What {@code sbg_player_file_set_aside} needs. */
    private static final int NAME = 1024;

    private final Path folder;

    public FileSaveRepository(String worldPath) {
        this.folder = Path.of(worldPath);
    }

    public void ensureWorldDirectory() throws IOException {
        if (!Files.exists(folder)) {
            Files.createDirectories(folder);
        }
    }

    public void saveWorld(WorldData world) throws IOException {
        try (Scratch s = Scratch.open()) {
            check(SavesAbi.sbg_world_save(s.of(folder.toString()), JsonWorldSerializer.record(s, world)));
        }
    }

    public void savePlayer(PlayerData player) throws IOException {
        try (Scratch s = Scratch.open()) {
            check(SavesAbi.sbg_player_save(s.of(folder.toString()), JsonPlayerSerializer.record(s, player)));
        }
    }

    /**
     * Opens the world: its metadata and its host's record. Damaged files are set aside, and the metadata is made again from {@code world.json}
     * where that is possible; {@code sbg_world_open} says when.
     */
    public LoadResult load() {
        try (Scratch s = Scratch.open()) {
            MemorySegment path = s.of(folder.toString()), now = SavedMemory.now(s);
            LoadResult result = SavedMemory.read(() -> SavesAbi.sbg_world_open(path, now), sbg_opened_world.BYTES, FileSaveRepository::of,
                SavesAbi::sbg_opened_world_drop);
            if (result == null) throw new IllegalStateException(GameLibrary.error());
            return result;
        }
    }

    private static LoadResult of(MemorySegment opened) {
        MemorySegment world = sbg_opened_world.get_world(opened), player = sbg_opened_world.get_player(opened);
        return new LoadResult(sbg_opened_world.get_outcome(opened), SavedMemory.text(sbg_opened_world.slice_error(opened, 0)),
            world.equals(MemorySegment.NULL) ? null : JsonWorldSerializer.of(world.reinterpret(sbg_saved_world.BYTES)),
            player.equals(MemorySegment.NULL) ? null : JsonPlayerSerializer.of(player.reinterpret(sbg_saved_player.BYTES)),
            SavedMemory.text(sbg_opened_world.slice_player_notice(opened, 0)), SavedMemory.text(sbg_opened_world.slice_world_notice(opened, 0)));
    }

    // ── Per-username player blobs (remote multiplayer players), players/<PlayerSaveNames.stem>.json ──

    public void saveNamedPlayerBytes(String username, byte[] json) throws IOException {
        try (Scratch s = Scratch.open()) {
            check(SavesAbi.sbg_player_file_save(s.of(folder.toString()), PlayerSaveNames.units(s, username), PlayerSaveNames.length(username),
                SavedMemory.bytes(s, json), json.length));
        }
    }

    /** A file under the name it had before #335 gets its new one. */
    public Optional<byte[]> loadNamedPlayerBytes(String username) throws IOException {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(ValueLayout.ADDRESS.byteSize());
            int there = check(SavesAbi.sbg_player_file_load(s.of(folder.toString()), PlayerSaveNames.units(s, username), PlayerSaveNames.length(username), out));
            if (there == 0) return Optional.empty();
            return Optional.of(SavedMemory.read(() -> out.get(ValueLayout.ADDRESS, 0), sbg_saved_file.BYTES,
                file -> sbg_saved_file.get_bytes(file).reinterpret(sbg_saved_file.get_size(file)).toArray(ValueLayout.JAVA_BYTE), SavesAbi::sbg_saved_file_drop));
        }
    }

    /**
     * Moves an unreadable record aside ({@code .corrupt[.N]}), so the player's next save writes a fresh file instead of overwriting it
     * (issues #358, #334). Returns where it went.
     */
    public Path setNamedPlayerFileAside(String username) throws IOException {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(NAME);
            check(SavesAbi.sbg_player_file_set_aside(s.of(folder.toString()), PlayerSaveNames.units(s, username), PlayerSaveNames.length(username), out, NAME));
            return folder.resolve(out.getString(0));
        }
    }

    private static int check(int result) throws IOException {
        if (result < 0) throw new IOException(GameLibrary.error());
        return result;
    }
}
