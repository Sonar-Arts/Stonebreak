package com.stonebreak.rendering.gameWorld.fog;

import com.openmason.engine.atmosphere.FogFrame;
import com.openmason.engine.atmosphere.FogMap;
import com.openmason.engine.atmosphere.FogSettings;
import com.openmason.engine.atmosphere.MasonAtmosphere;
import com.openmason.engine.atmosphere.SkyState;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.rendering.gameWorld.UnderwaterFog;
import com.stonebreak.rendering.lighting.SkyLight;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * This frame's fog for every pass, through the engine's fog model (OpenMason #125): the height haze, the rain and
 * snow fog, the far LOD ring's dissolve into the sky and what that sky looks like behind it (the evening's gold,
 * the Earth's shadow, the sun's aureole). {@link #update} resolves the frame once and the engine writes it into
 * ONE uniform block; every shader that includes {@code /shaders/atmosphere/fog.glsl} (terrain, water, mobs,
 * clouds, rain, the sky's veil) reads it from there, so no pass sets fog uniforms of its own.
 *
 * <p>The values are Stonebreak's ({@link AtmosphereLook}, the sky's palette, the weather); the Shade's night fog is
 * the model's ground fog ({@link ShadeFog}).
 */
public final class AtmosphereFog {

    /** The uniform-buffer binding point of the fog block: 0, where every program's blocks start. */
    public static final int BINDING = 0;

    private final MasonAtmosphere.Fog fog;
    private FogMap map;
    private final FogSettings look = AtmosphereLook.fog();
    private final FogFrame frame = new FogFrame();
    private final Vector3d eyeWorld = new Vector3d();
    private final Vector3f throughColor = new Vector3f();
    private final Vector3f horizon = new Vector3f();

    /**
     * The final pass's tone curve ({@code FogFrame.TONE_MAPPER_*}): fog colours authored as the screen shows them go
     * through it and back. Set when the setting changes; kept across frames.
     */
    public void setToneMapper(int toneMapper) {
        frame.toneMapper = toneMapper;
    }

    /** Needs the GL context current. */
    public AtmosphereFog() {
        fog = MasonAtmosphere.createFog(BINDING);
        fog.settings(look);
    }

    /**
     * Points a linked program's fog block at the buffer and its ground-fog sampler at the map's unit: once, and
     * required for a program that fogs surfaces. A program without them is left alone.
     */
    public void attach(ShaderProgram program) {
        fog.attach(program.getProgramId());
    }

    /**
     * Resolves and uploads this frame's fog. Call before the first pass that draws (the sky's veil).
     *
     * @param eyeRender      the eye, render space
     * @param underwater     the eye is under water: the murk is the underwater pass's, so the air's fogs are
     *                       off, the far measure is a sphere and colours mix unconverted
     * @param farStart       where the far dissolve into the sky begins, blocks; {@code farEnd <= farStart} = none
     * @param sky            the sky this frame draws, weather over it ({@link SkyState#veiled})
     * @param mediumDensity  the rain and snow fog's extinction per block round the eye (0 = none)
     * @param mediumDepth    the deepest it reaches: the sky's veil
     * @param hazeScale      {@link AtmosphereLook#hazeScale}
     * @param shade          the Shade's night fog, prepared for this frame
     */
    public void update(Vector3f eyeRender, boolean underwater, float farStart, float farEnd,
                       SkyState sky, float mediumDensity, float mediumDepth, Vector3f mediumColor, float hazeScale,
                       ShadeFog shade) {
        set(frame.eye, eyeRender);
        RenderOrigin.toWorld(eyeRender, eyeWorld);
        frame.eyeX = eyeWorld.x;
        frame.eyeHeight = (float) eyeWorld.y;
        frame.eyeZ = eyeWorld.z;
        frame.groundStrength = shade.strength();
        set(frame.groundColor, shade.color());
        frame.distanceStart = farStart;
        frame.distanceEnd = farEnd;
        frame.sky(sky);
        set(frame.color, SkyLight.drawnHorizon(sky, sky.clearSkyColor(), horizon));
        set(frame.mediumColor, mediumColor);
        frame.mediumDepth = mediumDepth;
        if (underwater) {
            // The evening's gold, the twilight band and the aureole are the air's; so are haze and rain.
            frame.flags = FogFrame.SPHERICAL | FogFrame.SCENE_MIX;
            set(frame.color, UnderwaterFog.COLOR);
            zero(frame.sunsetGold);
            zero(frame.aureole);
            frame.twilightBand = 0f;
            frame.hazeScale = 0f;
            frame.mediumDensity = 0f;
        } else {
            frame.flags = 0;
            frame.hazeScale = hazeScale;
            frame.mediumDensity = mediumDensity;
        }
        map = shade.map();
        fog.update(frame, map);
    }

    /**
     * What a surface of {@code color} looks like behind this frame's ground fog, {@code dist} blocks from the eye
     * along the unit direction {@code dir}: for draws whose shader has no fog. Valid until the next call.
     */
    public Vector3f behindGroundFog(Vector3f color, Vector3f dir, float dist) {
        throughColor.set(color);
        if (frame.groundStrength <= 0f) return throughColor;
        float[] f = MasonAtmosphere.fogGroundEval(look, frame, map, dir.x, dir.y, dir.z, dist);
        return throughColor.mul(f[0]).add(f[1], f[2], f[3]);
    }

    /** Clear air: no fog of any kind this frame (a scene world, which has no weather of its own). */
    public void clear(Vector3f eyeRender) {
        set(frame.eye, eyeRender);
        frame.distanceStart = 0f;
        frame.distanceEnd = 0f;
        frame.flags = 0;
        zero(frame.sunsetGold);
        zero(frame.aureole);
        frame.twilightBand = 0f;
        frame.hazeScale = 0f;
        frame.mediumDensity = 0f;
        frame.groundStrength = 0f;
        fog.update(frame);
    }

    public void cleanup() {
        fog.close();
    }

    private static void set(float[] dest, Vector3f v) {
        dest[0] = v.x;
        dest[1] = v.y;
        dest[2] = v.z;
    }

    private static void zero(float[] dest) {
        dest[0] = dest[1] = dest[2] = 0f;
    }
}
