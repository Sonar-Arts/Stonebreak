package com.stonebreak.fx.sbfx;

import com.openmason.engine.rendering.particles.FxSystem;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * {@code .sbfx} (Stonebreak#435), the file an FX is shipped in: a zip of the engine's {@code .omfx} with a manifest of the game's.
 * The engine reads and writes it, as {@code sbfx/container.json} describes it - the same description the Open Mason plugin gives
 * its editor ({@code plugin.json}, {@code fxContainers}; held together by {@code StonebreakManifestTest}).
 */
public final class Sbfx {

    public static final String FILE_EXTENSION = ".sbfx";
    public static final String CONTAINER_RESOURCE = "/sbfx/container.json";

    private static final String CONTAINER = description();

    private Sbfx() {
    }

    /** What an {@code .sbfx} is, as {@link FxSystem#read(byte[], String)} takes it. */
    public static String container() {
        return CONTAINER;
    }

    /** The stream is read to its end but not closed. @throws IOException what is wrong with the file, and where */
    public static FxSystem read(InputStream in) throws IOException {
        return FxSystem.read(in.readAllBytes(), CONTAINER);
    }

    private static String description() {
        try (InputStream in = Sbfx.class.getResourceAsStream(CONTAINER_RESOURCE)) {
            if (in == null) throw new FileNotFoundException(CONTAINER_RESOURCE);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
