package com.stonebreak.format;

import com.openmason.engine.format.container.AssetFormat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** The descriptions of the game's containers, which lie beside the classes that ask for them. */
public final class Descriptions {

    private Descriptions() {
    }

    public static AssetFormat read(Class<?> beside, String file) {
        return AssetFormat.of(text(beside, file));
    }

    /** As JSON. */
    public static String text(Class<?> beside, String file) {
        try (InputStream in = beside.getResourceAsStream(file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
