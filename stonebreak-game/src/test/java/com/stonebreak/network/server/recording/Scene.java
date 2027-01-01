package com.stonebreak.network.server.recording;

/** A scripted stretch of play for the {@link SceneRecorder}: what the player and the world are told, tick by tick. */
interface Scene {

    String name();

    int ticks();

    /** What happens just before {@code tick}, counted from 0. Whatever it decides must follow from the recorded state. */
    void play(int tick, Stage stage);
}
