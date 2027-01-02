package com.stonebreak.network.server.recording;

/** A scripted stretch of play for the {@link SceneRecorder}: what the player and the world are told, tick by tick. */
interface Scene {

    String name();

    int ticks();

    /** How many take part: 1 or 2 ({@link Stage#other}). */
    default int players() { return 1; }

    /** Whether this player (0 or 1) comes over TCP, as a guest: held to what the host is not, saved when he leaves. */
    default boolean remote(int player) { return false; }

    /** A spot on a Standard world of its own, for a scene that needs other land than the usual spawn has. */
    record Place(long seed, int x, int z) {}

    default Place place() { return null; }

    /**
     * No creature comes by itself, and the scene makes none and uses no class, spell or recipe: a server without the rules for those does the same.
     * Everything it does is written down in full, so the recording alone is enough to play it again.
     */
    default boolean quiet() { return false; }

    /** What happens just before {@code tick}, counted from 0. Whatever it decides must follow from the recorded state. */
    void play(int tick, Stage stage);
}
