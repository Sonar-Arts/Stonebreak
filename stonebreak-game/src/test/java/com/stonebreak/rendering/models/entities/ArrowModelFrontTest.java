package com.stonebreak.rendering.models.entities;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The arrow is aimed like every model (its -Z front along the flight path) after one named sprite conversion
 * ({@link ArrowRenderer#ARROW_SPRITE_TO_MODEL}); parity with the old ad-hoc {@code rotateTowards(heading) ·
 * rotateY(90)} it replaced, on the old +Z-front sprite (the new sprite is that one turned half a turn about +Y,
 * {@link SpriteFrontParityTest#TURN}), so arrows draw exactly as before, pitch and roll included.
 */
class ArrowModelFrontTest {

    @Test
    void theStandardAimDrawsTheArrowExactlyAsTheOldOne() {
        Vector3f up = new Vector3f(0, 1, 0);
        float[][] headings = {{1, 0, 0}, {0, 0, -1}, {0.3f, -0.4f, 0.86f}, {-0.7f, 0.2f, 0.1f}, {0.01f, 0.5f, -0.9f}};
        for (float[] h : headings) {
            Vector3f heading = new Vector3f(h[0], h[1], h[2]).normalize();
            Matrix4f old = new Matrix4f().rotateTowards(heading, up).rotateY((float) Math.toRadians(90.0));
            Matrix4f now = new Matrix4f().rotateTowards(new Vector3f(heading).negate(), up)
                    .mul(ArrowRenderer.ARROW_SPRITE_TO_MODEL).mul(SpriteFrontParityTest.TURN);
            float[] a = old.get(new float[16]);
            float[] b = now.get(new float[16]);
            for (int i = 0; i < 16; i++) {
                assertEquals(a[i], b[i], 1e-5f, "heading " + heading + " element " + i);
            }
            // The sprite's head (+X in the held frame, which faces -Z) ends up along the heading.
            Vector3f head = new Matrix4f().rotateTowards(new Vector3f(heading).negate(), up)
                    .mul(ArrowRenderer.ARROW_SPRITE_TO_MODEL).transformDirection(new Vector3f(1, 0, 0));
            assertEquals(1f, head.dot(heading), 1e-5f);
        }
    }
}
