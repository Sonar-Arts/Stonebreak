package com.stonebreak.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.frozen.FrozenCamera;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

/** The camera in C++ against the Java it replaced: its vectors and matrices, to the last bit, whatever was done to it. */
class PlayerCameraParityTest {

    @AfterEach
    void backToTheOrigin() {
        RenderOrigin.update(0, 0, 0);
    }

    private static int[] bits(Vector3f v) {
        return new int[] {Float.floatToRawIntBits(v.x), Float.floatToRawIntBits(v.y), Float.floatToRawIntBits(v.z)};
    }

    private static String bits(Matrix4f m) {
        int[] out = new int[17];
        float[] all = m.get(new float[16]);
        for (int i = 0; i < 16; i++) out[i] = Float.floatToRawIntBits(all[i]);
        out[16] = m.properties(); // JOML multiplies by it
        return Arrays.toString(out);
    }

    private static Vector3d somewhere(Random random) {
        return new Vector3d(random.nextGaussian() * 400, random.nextGaussian() * 90, random.nextGaussian() * 400);
    }

    private static float shake(Random random) {
        return switch (random.nextInt(4)) {
            case 0 -> 0f;
            case 1 -> random.nextInt(20) == 0 ? Float.NaN : 1.5f;
            default -> (float) random.nextGaussian() * 4;
        };
    }

    @Test
    void itLooksTheSame() {
        Random random = new Random(1);
        FrozenCamera a = new FrozenCamera();
        Camera b = new Camera();
        int shots = 0, shaken = 0;
        for (int i = 0; i < 40_000; i++) {
            float x = (float) random.nextGaussian() * 30, y = (float) random.nextGaussian() * 30;
            switch (random.nextInt(12)) {
                case 0 -> {
                    a.setYaw(x * 20);
                    b.setYaw(x * 20);
                }
                case 1 -> {
                    a.setPitch(y * 4);
                    b.setPitch(y * 4);
                }
                case 2 -> {
                    float p = shake(random), r = shake(random), w = shake(random);
                    a.setViewShake(w, p, r);
                    b.setViewShake(w, p, r);
                }
                case 3 -> {
                    Vector3d eye = somewhere(random), target = new Vector3d(eye);
                    switch (random.nextInt(5)) {
                        case 0 -> target.add(0, random.nextBoolean() ? 5 : -5, 0);
                        case 1 -> target.add(random.nextInt(-1, 2) * 3, 0, 0); // along an axis, or nowhere
                        case 2 -> target.add(0, 0, random.nextInt(-1, 2) * 3);
                        default -> target.add(somewhere(random));
                    }
                    float roll = random.nextBoolean() ? 0 : (float) random.nextGaussian() * 40;
                    a.setCinematicView(eye, target, roll);
                    b.setCinematicView(eye, target, roll);
                }
                case 4 -> {
                    a.clearCinematicView();
                    b.clearCinematicView();
                }
                case 5 -> {
                    Vector3d at = somewhere(random);
                    a.setPosition(at.x, at.y, at.z);
                    b.setPosition(at.x, at.y, at.z);
                    RenderOrigin.update(at.x, at.y, at.z);
                }
                case 6 -> {
                    if (random.nextInt(20) != 0) break;
                    a.reset();
                    b.reset();
                }
                default -> {
                    a.processMouseMovement(x, y);
                    b.processMouseMovement(x, y);
                }
            }
            assertEquals(a.isCinematicActive(), b.isCinematicActive());
            assertEquals(a.getPosition(), b.getPosition());
            assertEquals(Arrays.toString(bits(a.getFront())), Arrays.toString(bits(b.getFront())));
            assertEquals(Arrays.toString(bits(a.getLookFront())), Arrays.toString(bits(b.getLookFront())));
            assertEquals(Arrays.toString(bits(a.getUp())), Arrays.toString(bits(b.getUp())));
            assertEquals(Arrays.toString(bits(a.getRight())), Arrays.toString(bits(b.getRight())));
            assertEquals(Float.floatToRawIntBits(a.getYaw()), Float.floatToRawIntBits(b.getYaw()));
            assertEquals(Float.floatToRawIntBits(a.getPitch()), Float.floatToRawIntBits(b.getPitch()));
            Matrix4f view = a.getViewMatrix(), absolute = a.getAbsoluteViewMatrix();
            assertEquals(bits(view), bits(b.getViewMatrix()), "step " + i);
            assertEquals(bits(absolute), bits(b.getAbsoluteViewMatrix()), "step " + i);
            if (a.isCinematicActive()) shots++;
            else if (!view.equals(a.getViewMatrix()) || Math.abs(view.m10()) > 1e-3f) shaken++;
        }
        assertTrue(shots > 5_000 && shaken > 1_000, shots + " shots, " + shaken + " shaken");
    }
}
