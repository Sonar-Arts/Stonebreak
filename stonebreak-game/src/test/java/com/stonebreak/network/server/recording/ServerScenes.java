package com.stonebreak.network.server.recording;

import java.util.List;
import java.util.stream.Stream;

/** Scenes for the server itself, without creatures, abilities, runes and crafting: every answer it has to what players send, by subject. */
final class ServerScenes {

    static final List<Scene> ALL = Stream.of(ContainerScenes.ALL, BuildScenes.ALL, PlayerScenes.ALL, TalkScenes.ALL, GuestScenes.ALL).flatMap(List::stream).toList();

    private ServerScenes() {
    }
}
