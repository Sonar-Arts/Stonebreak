package com.stonebreak.ui.runtime.providers;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.rendering.models.entities.SbePoseSolver;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The character-creation/character-sheet/glossary preview bug (#world-session): after a world
 * session the {@link RenderOrigin} sits far from zero, the SBE draw path rebases the model into
 * render space, and a preview camera built in model coordinates framed empty air — the character
 * did not load on the second visit. The orbit camera must consume render-space geometry at any
 * origin.
 */
class EntityPreviewProviderTest {

    private static final float[] BOUNDS = {-0.5f, 0f, -0.5f, 0.5f, 2f, 0.5f};

    @AfterEach
    void resetOrigin() {
        RenderOrigin.reset();
    }

    @Test
    void orbitFramesTheModelAtWorldZeroBeforeAnyWorldSession() {
        RenderOrigin.reset();
        Matrix4f view = EntityPreviewProvider.orbit(params(0.3f, 0.2f), false, BOUNDS, 0f, 1f).view();
        Vector3f seen = view.transformPosition(new Vector3f(0f, 1f, 0f));
        Matrix4f reference = EntityPreviewProvider.frame(BOUNDS, 0.3f, 0.2f, 1.25f, 1f).view();
        Vector3f expected = reference.transformPosition(new Vector3f(0f, 1f, 0f));
        assertEquals(expected.x, seen.x, 1e-4f);
        assertEquals(expected.y, seen.y, 1e-4f);
        assertEquals(expected.z, seen.z, 1e-4f);
    }

    @Test
    void orbitFramesTheRenderSpaceModelAfterAWorldSessionSteppedTheOrigin() {
        // Reference: the same pose with the origin at zero (first boot, pre-world).
        RenderOrigin.reset();
        Matrix4f referenceView = EntityPreviewProvider.frame(BOUNDS, 0.3f, 0.2f, 1.25f, 1f).view();
        Vector3f expected = referenceView.transformPosition(new Vector3f(0f, 1f, 0f));

        // A world session snapped the origin to a far grid cell (camera at ±100k).
        RenderOrigin.update(100_000.7, 0.0, -100_000.7);
        try {
            Matrix4f view = EntityPreviewProvider.orbit(params(0.3f, 0.2f), false, BOUNDS, 0f, 1f).view();
            // The model matrix exactly as SbePoseSolver.baseMatrix builds it at the preview's anchor.
            Matrix4f model = SbePoseSolver.baseMatrix(EntityPreviewProvider.anchor(), 0f, new Vector3f(1f, 1f, 1f));
            Vector3f seen = view.transformPosition(model.transformPosition(new Vector3f(0f, 1f, 0f)));
            assertEquals(expected.x, seen.x, 1e-5f, "model centre lands where the origin-free preview framed it");
            assertEquals(expected.y, seen.y, 1e-5f);
            assertEquals(expected.z, seen.z, 1e-5f);
        } finally {
            RenderOrigin.reset();
        }
    }

    /**
     * The speckled preview: far from world zero the model stood at {@code -origin} in render space, where a float
     * step is ~0.008 blocks, and its body, garments and hat z-fought. At the anchor it stands at render-space zero,
     * so a vertex a millimetre off the body stays a millimetre off at any origin.
     */
    @Test
    void thePreviewModelStandsAtRenderSpaceZeroAtAnyOrigin() {
        for (double far : new double[]{0.0, 150_000.3, -3_000_000.9, 400_000_000.0}) {
            RenderOrigin.update(far, 70.0, -far);
            try {
                Matrix4f model = SbePoseSolver.baseMatrix(EntityPreviewProvider.anchor(), 0f, new Vector3f(1f, 1f, 1f));
                Vector3f t = model.getTranslation(new Vector3f());
                assertEquals(0f, t.x, 0f, "render-space x at origin " + far);
                assertEquals(0f, t.y, 0f, "render-space y at origin " + far);
                assertEquals(0f, t.z, 0f, "render-space z at origin " + far);
                Vector3f skin = model.transformPosition(new Vector3f(0.3f, 1.2f, 0.1f));
                Vector3f garment = model.transformPosition(new Vector3f(0.3f, 1.2f, 0.101f));
                assertEquals(0.001f, garment.z - skin.z, 1e-6f, "a 1 mm layer survives at origin " + far);
            } finally {
                RenderOrigin.reset();
            }
        }
    }

    /** Params pinning the azimuth/elevation the raw {@code frame} reference uses (degrees on the wire). */
    private static UiValue.Obj params(float azRadians, float elRadians) {
        return new UiValue.Obj(Map.of(
            "yaw", UiValue.of(Math.toDegrees(azRadians)),
            "elevation", UiValue.of(Math.toDegrees(elRadians)),
            "margin", UiValue.of(1.25)));
    }
}
