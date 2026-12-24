package com.stonebreak.rendering.gameWorld.shadow;

import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.config.Settings;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.gameWorld.regions.NearTerrain;
import com.stonebreak.rendering.lighting.DynamicLights;
import com.stonebreak.rendering.lighting.PointLightGlsl;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.rendering.models.entities.EntityRenderer;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

import static org.lwjgl.opengl.GL33.*;

/**
 * Omnidirectional torch shadows, independent of the sun. The pass is the engine's (OpenMason #131,
 * {@link MasonLights.PointShadows}): it plans the six views of every near light, keeps each light's terrain depth
 * cached until the light moves or the terrain meshes within its reach change, and composites the moving casters
 * onto a fresh copy every frame. The engine's terrain pass plans and draws the
 * terrain; this class hands over the frame's lights and draws the casters, with the game's own depth shader.
 */
public final class TorchShadowRenderer implements AutoCloseable {
    private final BlockTextureArray textures;
    private final float[] lightPositions = new float[PointLightGlsl.MAX_LIGHTS * 3];
    private final Vector3f renderScratch = new Vector3f();
    private final Vector3d worldPosition = new Vector3d();
    private final Matrix4f view = new Matrix4f();
    private final Matrix4f projection = new Matrix4f();
    private final Matrix4f viewProjection = new Matrix4f();
    private MasonLights.PointShadows shadows;
    private ShaderProgram shader;
    private World previousWorld;
    private int appliedResolution;
    /** The face being drawn has had a caster. */
    private boolean casting;

    public TorchShadowRenderer(BlockTextureArray textures) {
        this.textures = textures;
    }

    public void suspend() {
        if (shadows != null) shadows.invalidate();
        previousWorld = null;
    }

    public void render(World world, Player player,
                       EntityRenderer entities, AnimatedBlockRenderer animated, float totalTime) {
        if (world == null || !Settings.getInstance().getShadowsEnabled() || DynamicLights.count() == 0) {
            suspend();
            return;
        }
        if (world != previousWorld) {
            if (shadows != null) shadows.invalidate();
            previousWorld = world;
        }
        int resolution = switch (Settings.getInstance().getShadowQuality()) {
            case "LOW" -> 128;
            case "HIGH" -> 512;
            default -> 256;
        };
        if (shadows == null) {
            shadows = MasonLights.PointShadows.create(settings(resolution));
            appliedResolution = resolution;
        } else if (resolution != appliedResolution) {
            shadows.setSettings(settings(resolution)); // reallocates the arrays and forgets the cache
            appliedResolution = resolution;
        }

        // The plan: lights in render space over the terrain that draws.
        int count = DynamicLights.count();
        for (int i = 0; i < count; i++) {
            DynamicLights.renderPosition(i, renderScratch);
            lightPositions[i * 3] = renderScratch.x;
            lightPositions[i * 3 + 1] = renderScratch.y;
            lightPositions[i * 3 + 2] = renderScratch.z;
        }
        boolean terrain = NearTerrain.isEnabled();
        if (terrain) {
            NearTerrain.getInstance().cubes().planShadows(shadows, lightPositions, count);
        } else {
            shadows.plan(RenderOrigin.blockX(), RenderOrigin.blockY(), RenderOrigin.blockZ(), lightPositions, count);
        }

        // The host's own bindings the pass does not save: the block texture array on unit 1.
        int activeTexture = glGetInteger(GL_ACTIVE_TEXTURE);
        glActiveTexture(GL_TEXTURE1);
        int blockBinding = glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY);
        shadows.begin();
        try {
            if (shader == null) shader = ChunkShadowShader.create();
            glActiveTexture(GL_TEXTURE1);
            textures.bind();
            glActiveTexture(GL_TEXTURE0);
            for (int i = 0; i < count; i++) {
                DynamicLights.position(i, worldPosition);
                // The held torch rides the camera, so the player's own body sits on top of
                // the light and would stamp a head/torso shadow over whatever they look at.
                // Another player's torch likewise skips its holder (DynamicLights.holder).
                Player bodyCaster = i == DynamicLights.heldTorchIndex() ? null : player;
                for (int face = 0; face < MasonLights.SHADOW_FACES; face++) {
                    MasonLights.View plan = shadows.view(i, face);
                    view.set(plan.view());
                    projection.set(plan.projection());
                    viewProjection.set(plan.viewProjection());
                    if (plan.refresh()) {
                        shadows.terrain(i, face);
                        if (terrain) renderTerrain(i, face);
                    }
                    // The live layer is prepared for casters only once there is one: most faces of most torches have
                    // none, and theirs already is the cached terrain.
                    final int light = i, side = face;
                    casting = false;
                    Runnable prepare = () -> {
                        if (!casting) shadows.casters(light, side);
                        casting = true;
                    };
                    if (entities != null) {
                        entities.renderShadowCasters(bodyCaster, DynamicLights.holder(i),
                                view, projection, worldPosition, PointLightGlsl.RADIUS, prepare);
                    }
                    if (animated != null) {
                        animated.renderShadowCasters(world, view, projection, worldPosition, PointLightGlsl.RADIUS,
                                totalTime, prepare);
                    }
                    if (!casting) shadows.noCasters(i, face);
                }
            }
        } finally {
            shadows.end(DynamicLights.POINT_SHADOW_TEXTURE_UNIT);
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D_ARRAY, blockBinding);
            glActiveTexture(activeTexture);
        }
        DynamicLights.enableShadows();
    }

    private static MasonLights.PointShadowSettings settings(int resolution) {
        MasonLights.PointShadowSettings d = MasonLights.PointShadowSettings.defaults();
        return new MasonLights.PointShadowSettings(PointLightGlsl.MAX_LIGHTS, resolution, PointLightGlsl.RADIUS,
                d.nearPlane(), WorldConfiguration.CUBE_EDGE, 1f, 1f);
    }

    private void renderTerrain(int light, int face) {
        shader.bind();
        shader.setUniform("u_lightViewProj", viewProjection);
        NearTerrain.getInstance().cubes().drawShadow(shadows, light, face);
        shader.unbind();
    }

    @Override
    public void close() {
        if (shadows != null) { shadows.close(); shadows = null; }
        if (shader != null) { shader.cleanup(); shader = null; }
        suspend();
    }
}
