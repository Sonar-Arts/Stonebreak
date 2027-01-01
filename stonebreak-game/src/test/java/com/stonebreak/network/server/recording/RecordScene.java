package com.stonebreak.network.server.recording;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** {@code Testing/record.sh}: records scenes into {@code <folder>/<scene>.txt}. */
public final class RecordScene {

    private RecordScene() {
    }

    public static void main(String[] args) throws Exception {
        Path folder = Files.createDirectories(Path.of(args[0]));
        List<Scene> scenes = args.length == 1 ? Scenes.ALL
            : Stream.of(args).skip(1).map(Scenes::named).toList();
        for (Scene scene : scenes) {
            Path home = Files.createTempDirectory("scene-recorder");
            Path file = folder.resolve(scene.name() + ".txt");
            try (BufferedWriter out = Files.newBufferedWriter(file)) {
                SceneRecorder.record(scene, home, out);
            } finally {
                delete(home);
            }
            System.out.println("recorded " + file);
        }
        System.exit(0); // the server's pools are not daemons
    }

    private static void delete(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}
