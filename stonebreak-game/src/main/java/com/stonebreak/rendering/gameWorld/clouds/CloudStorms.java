package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.world.weather.ClientWeather;
import com.stonebreak.world.weather.NativeWeather;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL20;

import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * This frame's storms as {@code cloud_storm.glsl} takes them, for the shaders that draw cloud; the others have none.
 *
 * <p>A storm grows and dies slowly by itself. But a command or a jump of the day's hour can make one be there, or not,
 * from one frame to the next: those fade in and out here, over {@value #FADE_SECONDS} seconds.</p>
 */
final class CloudStorms {

    /** {@code STORMS_MAX}: supercells, then the nearest ones. */
    static final int MAX = 24;
    /** The most blocks a storm reaches from its middle ({@code Storms::REACH}). */
    private static final double WIDEST = 2300;
    private static final double FADE_SECONDS = 15;
    /** A gap in the clock this long is a jump: nothing fades across it. */
    private static final double JUMP_SECONDS = 5;

    private static final int FLOATS = NativeWeather.STORM_FLOATS;
    /** Where in a body ({@code StormBody}) its parts are. */
    private static final int X = 0, Z = 1, STRENGTH = 3, NOISE_X = 12, NOISE_Z = 13, TOP = 19, SUPER = 40, ANVIL_STRENGTH = 55, EXTENT = 15;

    private static final class Shown {
        final float[] body = new float[FLOATS];
        /** World place. */
        double x, z;
        float share;
        boolean alive;
    }

    private final FloatBuffer found = BufferUtils.createFloatBuffer(MAX * FLOATS);
    private final FloatBuffer bodies = BufferUtils.createFloatBuffer(MAX * FLOATS);
    /** By the storm's own part of the noise, which no other has. */
    private final Map<Long, Shown> shown = new HashMap<>();
    private ClientWeather source;
    private double lastSeconds;
    private int count;
    private boolean tall, supercell;

    /** Takes the storms with some part within {@code reach} blocks of the camera; {@code originX/Z} = the render origin. */
    void prepare(ClientWeather weather, double cameraX, double cameraZ, float reach, double originX, double originZ) {
        double seconds = weather.seconds(), passed = seconds - lastSeconds;
        boolean jump = weather != source || passed < 0 || passed > JUMP_SECONDS || weather.isHeld();
        if (jump) shown.clear();
        source = weather;
        lastSeconds = seconds;

        found.clear();
        int n = weather.storms(cameraX, cameraZ, reach + WIDEST, found);
        for (Shown s : shown.values()) s.alive = false;
        for (int i = 0; i < n; i++) {
            int at = i * FLOATS;
            long key = (long) Float.floatToRawIntBits(found.get(at + NOISE_X)) << 32
                    | Float.floatToRawIntBits(found.get(at + NOISE_Z)) & 0xFFFFFFFFL;
            Shown s = shown.computeIfAbsent(key, k -> new Shown());
            found.get(at, s.body);
            s.x = cameraX + s.body[X];
            s.z = cameraZ + s.body[Z];
            s.alive = true;
        }

        float step = jump ? 1f : (float) (passed / FADE_SECONDS);
        count = 0;
        tall = supercell = false;
        bodies.clear();
        for (int pass = 0; pass < 2; pass++) {
            for (Iterator<Shown> it = shown.values().iterator(); it.hasNext(); ) {
                Shown s = it.next();
                boolean isSupercell = s.body[SUPER] > 0.5f;
                if (isSupercell != (pass == 0)) continue;
                s.share = Math.clamp(s.share + (s.alive ? step : -step), 0f, 1f);
                if (!s.alive) {
                    if (s.share <= 0f) {
                        it.remove();
                        continue;
                    }
                    s.x += NativeWeather.LAYOUT.windX() * passed;
                    s.z += NativeWeather.LAYOUT.windZ() * passed;
                }
                if (count == MAX || Math.hypot(s.x - cameraX, s.z - cameraZ) > reach + s.body[EXTENT]) continue;
                int at = count++ * FLOATS;
                bodies.put(at, s.body);
                bodies.put(at + X, (float) (s.x - originX));
                bodies.put(at + Z, (float) (s.z - originZ));
                bodies.put(at + STRENGTH, s.body[STRENGTH] * s.share);
                bodies.put(at + ANVIL_STRENGTH, s.body[ANVIL_STRENGTH] * s.share);
                tall |= s.body[TOP] > TALL;
                supercell |= isSupercell;
            }
        }
    }

    /** A head this high may bulge out of the slab of the other clouds. */
    private static final float TALL = NativeWeather.LAYOUT.calmTop() - 45f;

    /** The highest there may be cloud now: far higher while a supercell is about. */
    float slabTop() {
        return tall ? NativeWeather.LAYOUT.slabTop() : NativeWeather.LAYOUT.calmTop();
    }

    /** Whether any part of a supercell is near enough to be drawn. */
    boolean supercell() {
        return supercell;
    }

    /** Sets them on a BOUND shader. */
    void applyTo(ShaderProgram shader) {
        shader.setInt("u_stormCount", count);
        if (count == 0) return;
        bodies.limit(count * FLOATS);
        GL20.glUniform4fv(GL20.glGetUniformLocation(shader.getProgramId(), "u_storms"), bodies);
        bodies.clear();
    }
}
