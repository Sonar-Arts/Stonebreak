package com.stonebreak.format;

import com.openmason.engine.entity.model.EntityModelSource;
import com.openmason.engine.format.container.AssetFile;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.format.sbo.SBOFormat;

import java.io.IOException;
import java.util.Locale;

/** The files the game takes entity models from: {@code .sbe}, {@code .sbo} and a bare {@code .omo}. */
public final class ModelFiles {

    private static final String OMO = ".omo";

    private ModelFiles() {
    }

    /**
     * What the engine makes an entity of. An {@code .sbo} gives its model alone (something to wear or to hold), a sprite item's the
     * one made of its picture.
     *
     * @param name decides by its extension, and stands in messages
     * @throws IOException when it is no such file, is damaged or has no model
     */
    public static EntityModelSource read(String name, byte[] bytes) throws IOException {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(OMO)) return EntityModelSource.modelOnly(name, bytes);
        if (lower.endsWith(SBEFormat.FILE_EXTENSION)) return EntityModelSource.of(SBEFormat.format().read(bytes, name, true));
        if (!lower.endsWith(SBOFormat.FILE_EXTENSION)) throw new IOException(name + " is no .omo, .sbe or .sbo");
        return ofSbo(name, SBOFormat.format().read(bytes, name, false));
    }

    /** The same of an {@code .sbo} that is open already. */
    public static EntityModelSource ofSbo(String name, AssetFile sbo) throws IOException {
        AssetFile.Entry model = sbo.isModel() ? sbo.content() : sbo.mesh();
        if (model == null) throw new IOException(name + " is about a texture and has no model made of it");
        return EntityModelSource.modelOnly(name, model.bytes());
    }
}
