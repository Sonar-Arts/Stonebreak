package com.stonebreak.rendering.gameWorld.shadow;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.voxel.terrain.ShadowPass;
import com.openmason.engine.voxel.terrain.TerrainCubes;
import com.stonebreak.config.Settings;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.gameWorld.regions.NearTerrain;
import com.stonebreak.rendering.lighting.DynamicLights;
import com.stonebreak.rendering.lighting.PointLightGlsl;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.rendering.textures.BlockTextureArray;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Omnidirectional torch shadows, independent of the sun, on the game's values. The engine plans the six views of every
 * near light, keeps each light's terrain depth until the light moves or the terrain within its reach changes
 * ({@link MasonLights.PointShadows}, OpenMason #131), and draws terrain and casters ({@link ShadowPass}, OpenMason #192). This
 * class hands over the frame's lights and says who throws no shadow in which: the one carrying it, the campfire around it.
 */
public final class TorchShadowRenderer implements AutoCloseable {
    private final BlockTextureArray textures;
    private final float[] lightPositions = new float[PointLightGlsl.MAX_LIGHTS * 3];
    private final Vector3f renderScratch = new Vector3f();
    private final Vector3d[] worldPositions = new Vector3d[PointLightGlsl.MAX_LIGHTS];
    private final ShadowPass.Exclusions exclusions = new ShadowPass.Exclusions();
    private final ShadowCasters casters;
    private MasonLights.PointShadows shadows;
    private World previousWorld;
    private int appliedResolution;

    public TorchShadowRenderer(BlockTextureArray textures, ShadowCasters casters) {
        this.textures = textures;
        this.casters = casters;
        for (int i = 0; i < worldPositions.length; i++) worldPositions[i] = new Vector3d();
    }

    public void suspend() {
        if (shadows != null) shadows.invalidate();
        previousWorld = null;
    }

    public void render(World world, Player player, AnimatedBlockRenderer animated, float totalTime) {
        if (world == null || !Settings.getInstance().getShadowsEnabled() || DynamicLights.count() == 0) {
            suspend();
            return;
        }
        MasonLights.PointShadows planned = plan(world, player, animated, totalTime);
        casters.poseWanted();
        casters.pass().drawPoints(terrain(), planned, textures.textureId(), DynamicLights.POINT_SHADOW_TEXTURE_UNIT);
        DynamicLights.enableShadows();
    }

    /** Plans every face of the frame's lights: the terrain it redraws and the casters it sees. No GL. */
    MasonLights.PointShadows plan(World world, Player player, AnimatedBlockRenderer animated, float totalTime) {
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

        int count = DynamicLights.count();
        exclusions.clear();
        for (int i = 0; i < count; i++) {
            DynamicLights.position(i, worldPositions[i]);
            DynamicLights.renderPosition(i, renderScratch);
            lightPositions[i * 3] = renderScratch.x;
            lightPositions[i * 3 + 1] = renderScratch.y;
            lightPositions[i * 3 + 2] = renderScratch.z;
            // The held torch rides the camera, so the player's own body sits on top of the light and would stamp a
            // head/torso shadow over whatever they look at. Another player's torch likewise skips its holder.
            int carrier = casters.indexOf(i == DynamicLights.heldTorchIndex() ? player : DynamicLights.holder(i));
            if (carrier >= 0) exclusions.add(i, carrier);
        }
        if (animated != null) animated.addShadowCasters(casters, exclusions, world, worldPositions, count, totalTime);

        casters.pass().planPoints(terrain(), shadows, lightPositions, count, exclusions);
        return shadows;
    }

    private static TerrainCubes terrain() {
        return NearTerrain.isEnabled() ? NearTerrain.getInstance().cubes() : null;
    }

    private static MasonLights.PointShadowSettings settings(int resolution) {
        MasonLights.PointShadowSettings d = MasonLights.PointShadowSettings.defaults();
        return new MasonLights.PointShadowSettings(PointLightGlsl.MAX_LIGHTS, resolution, PointLightGlsl.RADIUS,
                d.nearPlane(), WorldConfiguration.CUBE_EDGE, 1f, 1f);
    }

    @Override
    public void close() {
        if (shadows != null) { shadows.close(); shadows = null; }
        suspend();
    }
}
