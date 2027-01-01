package com.stonebreak.format.sbt;

import com.openmason.engine.format.container.AssetFormat;
import com.stonebreak.format.Descriptions;

/** The Stonebreak Texture: a zip of a manifest and an {@code .omt}, described by {@code sbt.json} beside this class. */
public final class SBTFormat {

    public static final String FILE_EXTENSION = ".sbt";
    public static final String MANIFEST_FILENAME = "manifest.json";
    public static final String EMBEDDED_OMT_FILENAME = "texture.omt";

    private SBTFormat() {
    }

    private static final class Holder {
        static final AssetFormat FORMAT = Descriptions.read(SBTFormat.class, "sbt.json");
    }

    public static AssetFormat format() {
        return Holder.FORMAT;
    }
}
