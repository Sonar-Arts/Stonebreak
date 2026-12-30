package com.stonebreak.openmason.assets.mcp;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.Map;

/**
 * One asset an agent has open for {@code sbo_editor_*} / {@code sbe_editor_*}: the file, its manifest as it would be
 * saved, and the bytes of what the file embeds. One document of a kind is open at a time and nothing of it is shown
 * (the windows a person edits these files in are the C++ editor's). Main thread only.
 */
interface AssetDraft {

    /** Opens {@code path} in place of what is open; false when the file cannot be read (what is open then stays). */
    boolean open(String path);

    /** Whether a file is open. */
    boolean has();

    /** Whether the draft differs from its file. */
    boolean dirty();

    /** The file that is open, or null. */
    Path path();

    /** The manifest as it would be saved. */
    Map<String, Object> describe();

    /** Changes the fields of the manifest that {@code patch} has. */
    void apply(JsonNode patch);

    /** Null when the draft can be saved, else the first reason why not. */
    String validate();

    /** Writes the draft to {@code path} without looking at {@link #validate}; true when it is there. */
    boolean write(String path);
}
