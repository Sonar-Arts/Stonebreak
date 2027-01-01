package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.format.ModelFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The game's SBE assets, by resource path. Ask again rather than keeping one for long: hot reload replaces them.
 */
public final class GameSbeAssets {

    private static final Map<String, EntityAsset> FILES = new ConcurrentHashMap<>();

    private GameSbeAssets() {
    }

    /** The (cached) entity asset at game resource {@code resourcePath} ({@code /sbe/Mobs/SB_Cow.sbe}). */
    public static EntityAsset load(String resourcePath) {
        return GameAssets.model(resourcePath);
    }

    /** The (cached) attachable asset ({@code .omo}/{@code .sbe}/{@code .sbo}) at game resource {@code resourcePath}. */
    public static EntityAsset loadAttachableResource(String resourcePath) {
        return GameAssets.model(resourcePath);
    }

    /**
     * The same of a file on disk, read once.
     *
     * @throws IllegalStateException when it is missing or cannot be read
     */
    public static EntityAsset loadAttachable(Path file) {
        return FILES.computeIfAbsent(file.toAbsolutePath().toString(), path -> {
            try {
                return EntityModelLoader.build(ModelFiles.read(path, Files.readAllBytes(file)));
            } catch (IOException e) {
                throw new IllegalStateException("Failed to load attachable asset: " + path, e);
            }
        });
    }
}
