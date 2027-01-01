package com.stonebreak.gameplay;

import com.stonebreak.gameplay.MultipartData.Box;
import com.stonebreak.gameplay.MultipartData.Condition;
import com.stonebreak.gameplay.MultipartData.Part;
import com.stonebreak.gameplay.MultipartData.Side;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@code connectTags} and {@code multipart} are read, and bad rows degrade, not fail. */
public class SboGameplayMultipartTest {

    /** As it is read, null when it is refused. */
    public static Condition condition(String text) {
        MultipartData read = SboGameplayCodec.decode("{\"multipart\": [{\"state\": \"x\", \"when\": {\"up\": \"" + text + "\"}}]}").multipart();
        return read == null ? null : read.parts().getFirst().when().get(Side.UP);
    }

    @Test
    void connectTagsAndMultipart() {
        SboGameplay data = SboGameplayCodec.decode("""
                {"connectTags": [" stonebreak:fence ", "stonebreak:fence"], "multipart": [
                  {"state": "Post", "boxes": [[0.375, 0, 0.375, 0.625, 1.5, 0.625]]},
                  {"state": "ArmNorth", "when": {"north": "tag:stonebreak:fence", "up": "!full_cube", "east": "!same"}}]}""");
        assertEquals(List.of("stonebreak:fence"), data.connectTags(), "stripped and de-duplicated");
        assertEquals(new MultipartData(List.of(
                new Part("Post", Map.of(), List.of(new Box(0.375f, 0f, 0.375f, 0.625f, 1.5f, 0.625f))),
                new Part("ArmNorth", Map.of(Side.NORTH, condition("tag:stonebreak:fence"),
                        Side.UP, condition("!full_cube"), Side.EAST, condition("!same")), List.of()))), data.multipart());
    }

    @Test
    void anInvalidPartIsSkippedAndAnEmptyTableIsAbsent() {
        String root = """
                {"multipart": [
                  {"state": "Good", "when": {"up": "full_cube"}},
                  {"state": "BadSide", "when": {"sideways": "full_cube"}},
                  {"state": "BadBox", "boxes": [[0, 0, 0, 2, 1, 1]]}
                ]}""";
        MultipartData read = SboGameplayCodec.decode(root).multipart();
        assertEquals(1, read.parts().size());
        assertEquals("Good", read.parts().getFirst().state());

        assertNull(SboGameplayCodec.decode("{\"multipart\": [{\"when\": {}}]}").multipart());
    }

    @Test
    void conditions() {
        assertEquals(new Condition(MultipartData.Test.FULL_CUBE, null, true), condition(" !full_cube "));
        assertEquals(new Condition(MultipartData.Test.TAG, "a:b", false), condition("TAG:a:b"));
        assertNull(condition("solid"));
        assertNull(condition("tag:"));
    }
}
