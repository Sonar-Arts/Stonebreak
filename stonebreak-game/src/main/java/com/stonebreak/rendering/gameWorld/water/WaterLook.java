package com.stonebreak.rendering.gameWorld.water;

import com.openmason.engine.rendering.CendaRender;
import com.openmason.engine.rendering.water.UnderwaterSettings;
import com.openmason.engine.rendering.water.WaterSettings;

/**
 * Stonebreak's water, as the values the engine's water pass shades with ({@link WaterSettings}): the game's
 * parameter values, where the engine owns the optics. Starts from the engine's clear sea water and moves it to
 * this world's bright, readable palette.
 */
public final class WaterLook {

    private WaterLook() {
    }

    /** The look of every water body in the game. */
    public static WaterSettings settings() {
        WaterSettings s = CendaRender.waterDefaults();
        // The engine's five waves are the ones the voxel surface has always ridden (the mesher's corner sewing
        // and the vertex stage's clamp are sized for them).
        // Clear near the shore and worked in gradually: half the bed is still seen through six blocks, a deep blue
        // by twenty. Red goes first, green lingers.
        s.absorption[0] = 0.30f;
        s.absorption[1] = 0.07f;
        s.absorption[2] = 0.04f;
        // The body colour deep water takes: the bright sky blue the world's water has always read as.
        s.scatterColor[0] = 0.13f;
        s.scatterColor[1] = 0.40f;
        s.scatterColor[2] = 0.66f;
        s.scatterDensity = 0.11f;
        s.scatterSun = 0.35f;
        s.roughness = 0.08f;
        s.farRoughness = 0.32f;
        s.sunSpecular = 12f;
        s.refractionStrength = 0.04f;
        s.ssrSteps = 28;
        s.ssrDistance = 128f;
        s.detailScale = 0.35f;
        s.detailStrength = 0.24f;
        s.detailSpeed = 0.06f;
        s.detailFade = 192f;
        s.foamDepth = 0.5f;
        s.foamStrength = 0.35f;
        s.causticsStrength = 0.5f;
        s.causticsScale = 0.55f;
        s.causticsDepth = 14f;
        return s;
    }

    /** The same water seen from inside it. */
    public static UnderwaterSettings underwater() {
        UnderwaterSettings s = CendaRender.underwaterDefaults();
        // Sight reaches a few dozen blocks near the surface and closes in gradually: red is gone within ten
        // blocks, the blue carries on.
        s.extinction[0] = 0.13f;
        s.extinction[1] = 0.042f;
        s.extinction[2] = 0.026f;
        // The surface's own body colour, so the sea is one colour from above and from inside.
        s.scatterColor[0] = 0.10f;
        s.scatterColor[1] = 0.36f;
        s.scatterColor[2] = 0.60f;
        // Daylight halves every twelve blocks down; a deep dive keeps a dim blue.
        s.depthFalloff = 0.058f;
        s.minLight = 0.07f;
        s.causticsStrength = 0.65f;
        s.causticsScale = 0.55f;
        s.causticsDepth = 18f;
        s.shaftStrength = 1.1f;
        s.shaftSteps = 12;
        s.shaftDistance = 40f;
        s.shaftScale = 0.22f;
        s.distortion = 0.002f;
        return s;
    }
}
