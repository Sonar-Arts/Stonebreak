package com.stonebreak.frozen;

import com.stonebreak.util.BlockPos;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * What a campfire anchors: a goblin camp lives, freezes and thaws with its fire's cube. The fire
 * registry tells the anchor when a cube holding fires comes and goes, and when one is saved; the
 * anchor keeps its camps in the cube itself (a blob section of its own), never in the fire's state
 * string — that string is echoed to every client, and a camp is server business.
 */
public interface FrozenCampAnchor {

    /** The cube entered the world (its fires already known): wake the camps it keeps. */
    void cubeInstalled(FrozenKeeperWorld.Piece cube);

    /**
     * An old save kept a camp in the fire's state string ({@code ;camp=}): take it over. The fire
     * forgets it, and the anchor saves it its own way from now on.
     */
    void legacyCamp(BlockPos fire, String campData);

    /** The cube is about to unload, ahead of its save: freeze its camps into it. */
    void cubeUnloading(FrozenKeeperWorld.Piece cube);

    /** A save point while the cube stays loaded: write its camps into it as they stand now. */
    void cubeSaving(FrozenKeeperWorld.Piece cube);

    /** The fire is gone — broken, or replaced by something else. */
    void extinguished(BlockPos fire);

    FrozenCampAnchor NONE = new FrozenCampAnchor() {
        @Override public void cubeInstalled(FrozenKeeperWorld.Piece cube) { }
        @Override public void legacyCamp(BlockPos fire, String campData) { }
        @Override public void cubeUnloading(FrozenKeeperWorld.Piece cube) { }
        @Override public void cubeSaving(FrozenKeeperWorld.Piece cube) { }
        @Override public void extinguished(BlockPos fire) { }
    };
}
