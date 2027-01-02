package com.stonebreak.network.server.recording;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Two recordings of a scene are the same text (#478). It boots two servers and makes their land, hence the tag. */
@Tag("data")
class SceneRecorderTest {

    @TempDir
    Path home;

    @Test
    void aSceneRecordedTwiceIsTheSame() throws Exception {
        String first = same("combat");
        for (String kind : new String[] {"in ", "world ", "player ", "entity ", "body ", "living ", "block ", "out ReplicationPacket ", "out BlockChangeS2C "}) {
            assertTrue(first.contains("\n" + kind), "nothing recorded of: " + kind);
        }
    }

    /** Guests come over TCP, with threads and secrets of their own. */
    @Test
    void soIsOneWithGuests() throws Exception {
        String first = same("callers");
        for (String kind : new String[] {"in do connect 2 remote", "in do close ", "closed ", "out3 KickS2C ", "out14 WelcomeS2C "}) {
            assertTrue(first.contains("\n" + kind), "nothing recorded of: " + kind);
        }
    }

    private String same(String scene) throws Exception {
        String first = record(scene, "one"), second = record(scene, "two");
        String[] a = first.split("\n"), b = second.split("\n");
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            assertEquals(a[i], b[i], "line " + (i + 1));
        }
        assertEquals(a.length, b.length);
        return first;
    }

    private String record(String scene, String folder) throws Exception {
        StringBuilder out = new StringBuilder();
        SceneRecorder.record(Scenes.named(scene), Files.createDirectory(home.resolve(folder)), out);
        return out.toString();
    }
}
