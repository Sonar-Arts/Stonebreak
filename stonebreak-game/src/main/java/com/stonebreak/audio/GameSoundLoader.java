package com.stonebreak.audio;

import com.openmason.engine.audio.MusicDirector;
import com.openmason.engine.audio.SoundEvents;
import com.openmason.engine.audio.SoundSystem;

import com.stonebreak.assets.GameAssets;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Game-owned audio resources for the engine {@link SoundSystem}.
 *
 * <p>JPMS confines resource lookup to the module that asks, so engine code cannot open the
 * {@code .wav}/{@code .ogg} files under this module's {@code /sounds/} and {@code /songs/}. This
 * class opens them here and hands the engine the stream (or an opener) to decode.
 */
public final class GameSoundLoader {

    /** Opens game resources for {@link SoundEvents#resolve} (SBO/SBE resource-referenced sounds). */
    public static final SoundEvents.ResourceOpener RESOURCES =
            path -> openEffect("res:" + path, path); // the key SoundEvents loads it under

    /** Loads playlist tracks for {@link MusicDirector}. */
    public static final MusicDirector.TrackLoader MUSIC = (sounds, track) -> loadMusic(sounds, track.name(), track.resourcePath());

    private GameSoundLoader() {
    }

    private static InputStream open(String resourcePath) throws IOException {
        return GameAssets.open(resourcePath);
    }

    /** The names each sound effect file is loaded under, for {@link #reload}. */
    private static final Map<String, Set<String>> NAMES = new ConcurrentHashMap<>();

    /** Opens a sound effect that is loaded as {@code name}; null when there is no such resource. */
    private static InputStream openEffect(String name, String resourcePath) throws IOException {
        NAMES.computeIfAbsent(resourcePath, p -> ConcurrentHashMap.newKeySet()).add(name);
        return GameAssets.openWatched(resourcePath);
    }

    /** Hot reload: loads {@code resourcePath} again under every name it is playing as. */
    public static void reload(SoundSystem soundSystem, String resourcePath) {
        if (soundSystem == null) return;
        for (String name : NAMES.getOrDefault(resourcePath, Set.of())) {
            if (soundSystem.isSoundLoaded(name)) load(soundSystem, name, resourcePath);
        }
    }

    private static InputStream orNull(SoundEvents.ResourceOpener opener, String resourcePath) {
        try {
            return opener.open(resourcePath);
        } catch (IOException e) {
            System.err.println("[GameSoundLoader] " + resourcePath + " could not be read: " + e.getMessage());
            return null;
        }
    }

    /**
     * Resolves {@code resourcePath} from the game module's resources and loads it under {@code name}.
     *
     * @param resourcePath absolute resource path (e.g. {@code "/sounds/GrassWalk.wav"})
     */
    public static void load(SoundSystem soundSystem, String name, String resourcePath) {
        InputStream stream = orNull(path -> openEffect(name, path), resourcePath);
        if (stream == null) {
            System.err.println("[GameSoundLoader] Sound resource not found in game module: " + resourcePath);
        }
        // The engine handles a null stream (logs + skips) and closes the stream after decoding.
        soundSystem.loadSound(name, stream);
    }

    /** Same resolution as {@link #load}, registered as a streamed music track. */
    public static void loadMusic(SoundSystem soundSystem, String name, String resourcePath) {
        InputStream stream = orNull(GameSoundLoader::open, resourcePath);
        if (stream == null) {
            System.err.println("[GameSoundLoader] Music resource not found in game module: " + resourcePath);
        }
        soundSystem.loadMusic(name, stream);
    }
}
