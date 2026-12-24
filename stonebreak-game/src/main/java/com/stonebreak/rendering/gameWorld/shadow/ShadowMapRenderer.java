package com.stonebreak.rendering.gameWorld.shadow;


import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rendering.shadow.CascadeCalculator;
import com.openmason.engine.rendering.shadow.ShadowCascade;
import com.openmason.engine.rendering.shadow.ShadowSettings;
import com.openmason.engine.rendering.shadow.ShadowUniforms;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.voxel.terrain.ShadowPass;
import com.openmason.engine.voxel.terrain.TerrainCubes;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.gameWorld.regions.NearTerrain;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.world.World;

/**
 * The sun's cascaded shadows on the game's values: when a cascade is drawn again ({@link MasonLights.SunSchedule}), what it
 * covers ({@link CascadeCalculator}), the quality settings. The engine's {@link ShadowPass} owns the map and draws the
 * terrain and the {@link ShadowCasters} into it. Receivers sample it through the {@code csmShadowFactor} GLSL;
 * {@link #applyToShader} gives them this frame's uniforms. GL thread only.
 */
public final class ShadowMapRenderer {

    /** Texture unit the shadow map array lives on (0=2D atlas, 1=block array). */
    public static final int SHADOW_TEXTURE_UNIT = 5;

    /**
     * When each cascade re-renders (OpenMason #131, the engine's {@link MasonLights.SunSchedule}), on the game's
     * values: shadows fade in from a key-light elevation of 0.02 over 0.10; a direction dot below 0.99 is a jump
     * (sun to moon); near shadows track the camera every frame while the mid and far cascades, which cover much
     * larger, slower-changing volumes, refresh every 2 / 4 frames on offset phases (no frame re-renders more than
     * two); a stale cascade refreshes early when the camera moved 5% of its radius (at least a block) or turned
     * past a 0.999 dot (~2.5 degrees).
     */
    private static final MasonLights.SunSettings SCHEDULE = new MasonLights.SunSettings(
            ShadowSettings.CASCADE_COUNT, new int[] {1, 2, 4, 1}, new int[] {0, 1, 2, 0},
            0.05f, 1.0f, 0.999f, 0.02f, 0.10f, 0.99f);

    /** Casters are pushed this far away from the light: with the receivers' normal offset, no acne and no gap. */
    private static final float OFFSET_FACTOR = 2f, OFFSET_UNITS = 4f;

    private ShadowSettings settings;
    private final ShadowPass pass;
    private final ShadowCasters casters;
    private final CascadeCalculator calculator = new CascadeCalculator();
    private final ShadowCascade[] cascades = new ShadowCascade[ShadowSettings.CASCADE_COUNT];
    private final boolean[] updateMask = new boolean[ShadowSettings.CASCADE_COUNT];
    private final float[] radii = new float[ShadowSettings.CASCADE_COUNT];
    private final Vector3f cameraForward = new Vector3f();
    private MasonLights.SunSchedule schedule;
    private final Matrix4f projectionMatrix;
    private final BlockTextureArray blockTextureArray;
    private final Vector3f sunDir = new Vector3f();

    private boolean active;
    private float effectiveStrength;
    private String appliedQuality;
    private int appliedDistance;

    public ShadowMapRenderer(Matrix4f projectionMatrix, BlockTextureArray blockTextureArray, ShadowCasters casters) {
        this.casters = casters;
        this.pass = casters.pass();
        this.projectionMatrix = projectionMatrix;
        this.blockTextureArray = blockTextureArray;
        com.stonebreak.config.Settings userSettings = com.stonebreak.config.Settings.getInstance();
        this.appliedQuality = userSettings.getShadowQuality();
        this.appliedDistance = userSettings.getShadowDistance();
        this.settings = settingsForQuality(appliedQuality, appliedDistance);
        pass.setSun(settings.resolution(), ShadowSettings.CASCADE_COUNT, OFFSET_FACTOR, OFFSET_UNITS);
        for (int i = 0; i < cascades.length; i++) {
            cascades[i] = new ShadowCascade();
        }
    }

    private static ShadowSettings settingsForQuality(String quality, int maxDistance) {
        return switch (quality) {
            case "LOW" -> ShadowSettings.low(maxDistance);
            case "HIGH" -> ShadowSettings.high(maxDistance);
            default -> ShadowSettings.medium(maxDistance);
        };
    }

    /**
     * Picks up live changes to the shadow quality/distance settings. The map is made
     * again only when the resolution actually changed; distance or PCF changes are
     * matrix/uniform-only.
     */
    private void refreshQualitySettings(com.stonebreak.config.Settings userSettings) {
        String quality = userSettings.getShadowQuality();
        int distance = userSettings.getShadowDistance();
        if (quality.equals(appliedQuality) && distance == appliedDistance) {
            return;
        }
        ShadowSettings next = settingsForQuality(quality, distance);
        pass.setSun(next.resolution(), ShadowSettings.CASCADE_COUNT, OFFSET_FACTOR, OFFSET_UNITS);
        settings = next;
        appliedQuality = quality;
        appliedDistance = distance;
        System.out.println("Shadow quality applied: " + quality + " (" + next.resolution()
                + "px, " + distance + " blocks)");
    }

    /**
     * Draws the cascades that are due. Before the main scene pass; the GL state is
     * put back. When shadows are disabled or the light is down, nothing is drawn
     * and {@link #applyToShader} will disable sampling.
     *
     * @param sunDirection the key light: the sun by day, the moon at night (its
     *                     faintness is in the receivers' {@code u_keyLight})
     */
    public void renderShadowPass(World world, Player player, Vector3f sunDirection) {
        active = false;
        if (world == null || player == null) {
            return;
        }
        com.stonebreak.config.Settings userSettings = com.stonebreak.config.Settings.getInstance();
        if (schedule == null) schedule = MasonLights.SunSchedule.create(SCHEDULE);
        boolean settingsChanged = !userSettings.getShadowQuality().equals(appliedQuality)
                || userSettings.getShadowDistance() != appliedDistance;
        // Off, or the sun (or moon) below the horizon: no shadows, and the map's contents go stale.
        player.getViewMatrix().positiveZ(cameraForward).negate();
        org.joml.Vector3d anchor = player.getPosition();
        for (int i = 0; i < cascades.length; i++) radii[i] = cascades[i].radius;
        MasonLights.SunPlan plan = schedule.schedule(userSettings.getShadowsEnabled(), settingsChanged,
                sunDirection.x, sunDirection.y, sunDirection.z, cameraForward.x, cameraForward.y, cameraForward.z,
                anchor.x, anchor.y, anchor.z, radii);
        if (!plan.active()) return;
        refreshQualitySettings(userSettings);
        effectiveStrength = settings.strength() * plan.fade();
        sunDir.set(sunDirection).normalize();
        for (int i = 0; i < cascades.length; i++) updateMask[i] = plan.update(i);
        // Cascades are fitted in RENDER space from the camera-relative view (small
        // floats at any world coordinate) while the texel snap stays anchored to the
        // absolute world (the engine computes the origin's light-space residue
        // exactly at any int64 origin), so the shadow volume moves in whole texels
        // both as the camera pans and when RenderOrigin steps.
        calculator.updateRelative(cascades, player.getViewMatrix(), projectionMatrix, sunDir, settings, updateMask);
        // Every cascade, not just the ones refitted this frame — a staggered
        // cascade keeps last frame's fit but still has to draw against this
        // frame's origin.
        for (ShadowCascade cascade : cascades) {
            cascade.rebaseToRenderSpace();
        }

        TerrainCubes terrain = NearTerrain.isEnabled() ? NearTerrain.getInstance().cubes() : null;
        pass.planSun(cascades, updateMask);
        casters.poseWanted();
        pass.drawSun(terrain, blockTextureArray.textureId());

        active = true;
    }

    /**
     * Pushes this frame's shadow uniforms to a (bound) receiver shader and makes
     * sure the map is bound on {@link #SHADOW_TEXTURE_UNIT}. Safe to call whether
     * or not the pass ran — a skipped pass disables sampling.
     */
    public void applyToShader(ShaderProgram shader) {
        if (active) {
            pass.bindSun(SHADOW_TEXTURE_UNIT);
            ShadowUniforms.apply(shader, cascades, sunDir, effectiveStrength,
                    settings.pcfRadius(), SHADOW_TEXTURE_UNIT);
        } else {
            ShadowUniforms.applyDisabled(shader, SHADOW_TEXTURE_UNIT);
        }
    }

    /** Suspend receivers while a separate scene is drawn; refresh all cascades when the world resumes. */
    public void suspend() {
        active = false;
        if (schedule != null) schedule.invalidate();
    }

    public void cleanup() {
        if (schedule != null) { schedule.close(); schedule = null; }
    }
}
