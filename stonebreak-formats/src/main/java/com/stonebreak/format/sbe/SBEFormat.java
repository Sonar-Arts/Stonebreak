package com.stonebreak.format.sbe;

import com.openmason.engine.format.container.AssetFormat;
import com.stonebreak.format.Descriptions;

/**
 * The Stonebreak Entity: a zip of a manifest and what it names - a model, variants of it, a clip for each state, a character
 * definition, sounds and FX. {@code sbe.json} beside this class describes it for the engine, as the plugin's
 * {@code assetContainers} do for Open Mason.
 */
public final class SBEFormat {

    public static final String FILE_EXTENSION = ".sbe";

    private SBEFormat() {
    }

    private static final class Holder {
        static final AssetFormat FORMAT = Descriptions.read(SBEFormat.class, "sbe.json");
    }

    public static AssetFormat format() {
        return Holder.FORMAT;
    }
}
