package com.stonebreak.rendering.gameWorld.shadow;

import java.util.ArrayList;
import java.util.List;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static org.lwjgl.opengl.GL11.*;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rendering.shadow.CascadeCalculator;
import com.openmason.engine.rendering.shadow.CascadedShadowMap;
import com.openmason.engine.rendering.shadow.ShadowCascade;
import com.openmason.engine.rendering.shadow.ShadowSettings;
import com.openmason.engine.rendering.shadow.ShadowUniforms;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.models.entities.EntityRenderer;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.world.World;

/**
 * Orchestrates the cascaded sun-shadow depth pre-pass.
 *
 * <p>Each frame (before the main scene renders) this computes the cascade
 * matrices from the camera + sun, then re-renders shadow-casting geometry into
 * the engine {@link CascadedShadowMap}: chunk meshes through a minimal depth
 * shader (alpha-testing leaves/flowers, skipping water and translucents — they
 * don't cast), and SBE entities/players through the entity renderer's depth
 * path. Receivers then sample the map via the {@code csmShadowFactor} GLSL
 * spliced into their fragment shaders; {@link #applyToShader} pushes this
 * frame's uniforms to each of them.
 *
 * <p>The pass saves and restores the caller's framebuffer and viewport, so it
 * can run inside any pipeline stage. GL thread only.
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

    private ShadowSettings settings;
    private CascadedShadowMap shadowMap;
    private final CascadeCalculator calculator = new CascadeCalculator();
    private final ShadowCascade[] cascades = new ShadowCascade[ShadowSettings.CASCADE_COUNT];
    private final boolean[] updateMask = new boolean[ShadowSettings.CASCADE_COUNT];
    private final float[] radii = new float[ShadowSettings.CASCADE_COUNT];
    private final Vector3f cameraForward = new Vector3f();
    private MasonLights.SunSchedule schedule;
    private final ShaderProgram depthShader;
    private final Matrix4f projectionMatrix;
    private final BlockTextureArray blockTextureArray;
    private final Vector3f sunDir = new Vector3f();
    private final int[] savedViewport = new int[4];

    private boolean active;
    private float effectiveStrength;
    private String appliedQuality;
    private int appliedDistance;

    public ShadowMapRenderer(Matrix4f projectionMatrix, BlockTextureArray blockTextureArray) {
        this.projectionMatrix = projectionMatrix;
        this.blockTextureArray = blockTextureArray;
        com.stonebreak.config.Settings userSettings = com.stonebreak.config.Settings.getInstance();
        this.appliedQuality = userSettings.getShadowQuality();
        this.appliedDistance = userSettings.getShadowDistance();
        this.settings = settingsForQuality(appliedQuality, appliedDistance);
        this.shadowMap = new CascadedShadowMap(settings.resolution(), ShadowSettings.CASCADE_COUNT);
        for (int i = 0; i < cascades.length; i++) {
            cascades[i] = new ShadowCascade();
        }
        this.depthShader = ChunkShadowShader.create();
    }

    private static ShadowSettings settingsForQuality(String quality, int maxDistance) {
        return switch (quality) {
            case "LOW" -> ShadowSettings.low(maxDistance);
            case "HIGH" -> ShadowSettings.high(maxDistance);
            default -> ShadowSettings.medium(maxDistance);
        };
    }

    /**
     * Picks up live changes to the shadow quality/distance settings. Recreates
     * the depth-map array only when the resolution actually changed; distance or
     * PCF changes are matrix/uniform-only. GL thread (called from the pass).
     */
    private void refreshQualitySettings(com.stonebreak.config.Settings userSettings) {
        String quality = userSettings.getShadowQuality();
        int distance = userSettings.getShadowDistance();
        if (quality.equals(appliedQuality) && distance == appliedDistance) {
            return;
        }
        ShadowSettings next = settingsForQuality(quality, distance);
        if (next.resolution() != settings.resolution()) {
            shadowMap.close();
            shadowMap = new CascadedShadowMap(next.resolution(), ShadowSettings.CASCADE_COUNT);
        }
        settings = next;
        appliedQuality = quality;
        appliedDistance = distance;
        System.out.println("Shadow quality applied: " + quality + " (" + next.resolution()
                + "px, " + distance + " blocks)");
    }

    /**
     * Runs the depth pre-pass for this frame. Call before the main scene pass,
     * with no special framebuffer requirements — binding and viewport are
     * restored on exit. When shadows are disabled or the light is down, the pass
     * is skipped and {@link #applyToShader} will disable sampling.
     *
     * @param sunDirection the key light: the sun by day, the moon at night (its
     *                     faintness is in the receivers' {@code u_keyLight})
     */
    public void renderShadowPass(World world, Player player, Vector3f sunDirection,
                                 EntityRenderer entityRenderer) {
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
        if (com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
            // Light passes ignore camera visibility: casters outside the view still shade it.
            com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance().prepareShadowPass();
        }

        // Save state we clobber (the scene FBO may already be bound by post-fx).
        int prevFbo = glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        glGetIntegerv(GL_VIEWPORT, savedViewport);

        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glDepthMask(true);
        glDisable(GL_BLEND);
        // Push caster depth slightly away from the light — with the receiver-side
        // normal-offset bias this kills acne without visible peter-panning.
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(2.0f, 4.0f);

        // Block texture array on unit 1 for the leaf/flower alpha test.
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        blockTextureArray.bind();
        GL13.glActiveTexture(GL13.GL_TEXTURE0);

        for (int i = 0; i < cascades.length; i++) {
            if (!updateMask[i]) {
                continue; // Staggered: this cascade keeps last frame's depth + matrices.
            }
            shadowMap.beginCascade(i);

            depthShader.bind();
            depthShader.setUniform("u_lightViewProj", cascades[i].lightViewProjRender);
            if (com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.isEnabled()) {
                // Cube regions: GPU cull (GL 4.3) or CPU multidraw against this cascade's RENDER-SPACE
                // light frustum - the region AABBs are region-local plus a camera-relative origin.
                com.stonebreak.rendering.gameWorld.regions.ChunkRegionRenderer.getInstance()
                    .drawSolid(cascades[i].lightViewProjRender);
            }
            depthShader.unbind();

            if (entityRenderer != null) {
                // Render-space light view (entities draw from render-space model
                // matrices); the cull sphere is the cascade's exact (double) world
                // centre, where entity positions are - no float world rounding.
                entityRenderer.renderShadowCasters(player, null,
                        cascades[i].lightViewRender, cascades[i].lightProj,
                        cascades[i].centerWorldExact, cascades[i].radius);
            }

        }
        shadowMap.endShadowPass();

        glDisable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(0.0f, 0.0f);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
        glViewport(savedViewport[0], savedViewport[1], savedViewport[2], savedViewport[3]);

        active = true;
    }

    /**
     * Pushes this frame's shadow uniforms to a (bound) receiver shader and makes
     * sure the map is bound on {@link #SHADOW_TEXTURE_UNIT}. Safe to call whether
     * or not the pass ran — a skipped pass disables sampling.
     */
    public void applyToShader(ShaderProgram shader) {
        if (active) {
            shadowMap.bindForSampling(SHADOW_TEXTURE_UNIT);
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

    public boolean isActive() {
        return active;
    }

    public void cleanup() {
        if (schedule != null) { schedule.close(); schedule = null; }
        shadowMap.close();
        depthShader.cleanup();
    }
}
