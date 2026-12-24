package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.assets.GameAssets;

/**
 * The game's SBE assets, by resource path. Ask again rather than keeping one for long: hot reload replaces them.
 */
public final class GameSbeAssets {

    private GameSbeAssets() {
    }

    /** The (cached) entity asset at game resource {@code resourcePath} ({@code /sbe/Mobs/SB_Cow.sbe}). */
    public static EntityAsset load(String resourcePath) {
        return GameAssets.model(resourcePath);
    }

    /** The (cached) attachable asset ({@code .omo}/{@code .sbe}/{@code .sbo}) at game resource {@code resourcePath}. */
    public static EntityAsset loadAttachableResource(String resourcePath) {
        return GameAssets.model(resourcePath);
    }
}
