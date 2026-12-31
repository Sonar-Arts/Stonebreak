package com.stonebreak.format.sbo;

import com.openmason.engine.format.container.AssetFormat;
import com.stonebreak.format.Descriptions;

import java.util.Locale;

/**
 * The Stonebreak Object: a zip of a manifest and what it names - a model for blocks, a texture for sprite items - with states,
 * clips, sounds, FX and the game's own data. {@code sbo.json} beside this class describes it for the engine, which reads it; Open
 * Mason writes it by the same description (the plugin's {@code assetContainers}).
 */
public final class SBOFormat {

    public static final String FILE_EXTENSION = ".sbo";
    /** What {@code objectType} says of an item. */
    public static final String ITEM = "item";
    /** Where the game's data is in the manifest; fields older files have at the top are read as if they were there. */
    public static final String GAME_DATA = "/extensions/stonebreak:gameplay";

    private SBOFormat() {
    }

    /** Loaded with the first file: whoever only wants the names above needs no native library. */
    private static final class Holder {
        static final AssetFormat FORMAT = Descriptions.read(SBOFormat.class, "sbo.json");
    }

    public static AssetFormat format() {
        return Holder.FORMAT;
    }

    /** The {@code rendering} object: how a block is drawn. */
    public record Rendering(String renderLayer, boolean transparent) {
        public static final Rendering DEFAULT = new Rendering("OPAQUE", false);

        public Rendering {
            renderLayer = renderLayer == null || renderLayer.isBlank() ? "OPAQUE" : renderLayer.trim().toUpperCase(Locale.ROOT);
        }
    }
}
