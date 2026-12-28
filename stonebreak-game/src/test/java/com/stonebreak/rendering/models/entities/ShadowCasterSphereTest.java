package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.format.oma.ParsedAnimClip;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.Skin;
import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.terrain.ShadowPass;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.sbe.AnimState;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerCharacter;
import com.stonebreak.rendering.gameWorld.shadow.ShadowCasters;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * A caster is culled by its sphere, so the sphere must hold the model in every pose: what pokes out loses its shadow at
 * the edge of a light's face. Every shipped model is posed through all of its clips and measured against the sphere the
 * game hands the engine. The spheres sit on the axis a model turns about, so one heading stands for all.
 */
class ShadowCasterSphereTest {
    private static final int POSES_PER_CLIP = 24;

    private record Sphere(double x, double y, double z, float radius) {}

    /** The spheres handed over, by their key (null for blocks). */
    private final Map<Object, Sphere> spheres = new IdentityHashMap<>();
    private final Set<String> outside = new TreeSet<>();

    @BeforeEach
    void atTheOrigin() {
        RenderOrigin.reset();
    }

    @Test
    @Tag("data")
    void theSpheresHoldEveryMobPlayerAndBoatInAnyPose() {
        SbeEntityRegistry.scanAndLoad();
        World world = mock(World.class);
        when(world.isColumnReadyAt(anyLong(), anyLong())).thenReturn(true);
        when(world.isAreaReadyAt(anyLong(), anyLong(), anyLong())).thenReturn(true);
        Vector3d at = new Vector3d(4.5, 64, -3.25);
        EntityManager spawner = new EntityManager(world);
        List<Entity> entities = new ArrayList<>();
        for (EntityType type : EntityType.GLOSSARY_TYPES) entities.add(spawner.spawnEntity(type, at));
        entities.add(new RemotePlayer(world, at, 1, "archer"));
        entities.add(new Dinghy(world, at, 0f));
        Player player = mock(Player.class);
        when(player.getPosition()).thenReturn(new Vector3d(at));

        EntityManager all = mock(EntityManager.class);
        when(all.getAllEntities()).thenReturn(entities);
        SbeEntityRenderer models = mock(SbeEntityRenderer.class);
        try (var game = mockStatic(Game.class)) {
            game.when(Game::getEntityManager).thenReturn(all);
            new EntityShadowCasters(models, new SbeMobRenderer(models, null)).addTo(recorder(null), world, player);
        }
        for (Entity entity : entities) {
            EntityAsset asset = SbeEntityRegistry.get(entity.getType().getSbeObjectId());
            boolean mob = entity instanceof LivingEntity && !(entity instanceof RemotePlayer);
            Vector3d placed = mob ? SbeRenderSupport.groundAnchoredPosition((LivingEntity) entity, asset) : entity.getPosition();
            measure(entity.getType().name(), asset, spheres.get(entity), SbePoseSolver.baseMatrix(placed, 0f, entity.getScale()));
        }
        measure("the local player", SbeEntityRegistry.get(PlayerCharacter.ASSET_ID), spheres.get(player),
                SbePoseSolver.baseMatrix(at, 0f, new Vector3f(1f)));
        spawner.cleanup();
        assertEquals(Set.of(), outside);
    }

    @Test
    void theSphereHoldsEveryAnimatedBlockInAnyPose() throws ReflectiveOperationException {
        BlockCasterScene scene = new BlockCasterScene();
        List<BlockType> types = BlockCasterScene.animatedTypes();
        assertFalse(types.isEmpty());
        BlockPos pos = new BlockPos(3, 70, -5);
        Vector3d[] light = {new Vector3d(5.5, 70.5, -4.5)};
        AtomicReference<EntityAsset> asset = new AtomicReference<>();
        AtomicReference<SbeEntityRenderer.Instance> instance = new AtomicReference<>();
        doAnswer(cast -> {
            asset.set(cast.getArgument(2));
            instance.set(cast.getArgument(3));
            return null;
        }).when(scene.models).cast(any(), anyInt(), any(), any(SbeEntityRenderer.Instance.class));
        Field base = SbeEntityRenderer.Instance.class.getDeclaredField("base");
        base.setAccessible(true);
        for (BlockType type : types) {
            if (com.stonebreak.blocks.torch.TorchBlock.isTorch(type)) continue; // casts nothing
            asset.set(null);
            AtomicReference<ShadowCasters.Poser> poser = new AtomicReference<>();
            scene.renderer.addShadowCasters(recorder(poser), new ShadowPass.Exclusions(), scene.world(Map.of(pos, type)), light, 1, 0f);
            assertNotNull(poser.get(), type.name() + " casts");
            poser.get().pose(null, 0);
            measure(type.name(), asset.get(), spheres.get(null), (Matrix4f) base.get(instance.get()));
        }
        assertEquals(Set.of(), outside);
    }

    /** Casters that only note the spheres (and the last poser). */
    private ShadowCasters recorder(AtomicReference<ShadowCasters.Poser> poser) {
        ShadowCasters casters = mock(ShadowCasters.class);
        when(casters.add(any(), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), anyInt(), any())).thenAnswer(add -> {
            spheres.put(add.getArgument(0), new Sphere(add.getArgument(1), add.getArgument(2), add.getArgument(3), add.getArgument(4)));
            if (poser != null) poser.set(add.getArgument(7));
            return 0;
        });
        return casters;
    }

    private void measure(String name, EntityAsset asset, Sphere sphere, Matrix4f base) {
        assertNotNull(asset, name + " has a model");
        assertNotNull(sphere, name + " casts");
        asset.variants().forEach((variant, geometry) -> {
            float reach = reach(asset, geometry, AnimState.single(null, 0f), sphere, base);
            if (reach > sphere.radius) note(name, variant, "rest", reach, sphere);
            for (Map.Entry<String, ParsedAnimClip> clip : asset.clips().entrySet()) {
                float farthest = 0f;
                for (int i = 0; i < POSES_PER_CLIP; i++) {
                    float time = clip.getValue().duration() * i / (POSES_PER_CLIP - 1) * 0.9999f; // the end would wrap
                    farthest = Math.max(farthest, reach(asset, geometry, AnimState.single(clip.getKey(), time), sphere, base));
                }
                if (farthest > sphere.radius) note(name, variant, clip.getKey(), farthest, sphere);
            }
        });
    }

    private void note(String name, String variant, String clip, float reach, Sphere sphere) {
        outside.add(name + " / " + variant + " / " + clip + " reaches " + reach + " of " + sphere.radius);
    }

    /** How far the farthest drawn vertex of the posed model is from the sphere's centre. */
    private static float reach(EntityAsset asset, EntityGeometry geometry, AnimState anim, Sphere sphere, Matrix4f base) {
        JointPalette pose = SbePoseSolver.pose(geometry, asset, anim, base, 0f, 0f, null, new JointPalette());
        Matrix4f[] joints = new Matrix4f[pose.count()];
        for (int i = 0; i < joints.length; i++) joints[i] = pose.skinMatrix(i, new Matrix4f());
        float[] v = geometry.vertices();
        Skin.Influence[] skinned = new Skin.Influence[v.length / 3];
        for (Skin.Influence one : geometry.rig().influences()) skinned[one.vertex()] = one;
        int[] partOf = geometry.rig().partJointOfVertex();
        Vector3f centre = RenderOrigin.toRender(new Vector3d(sphere.x, sphere.y, sphere.z), new Vector3f());
        Vector3f rest = new Vector3f(), moved = new Vector3f(), at = new Vector3f();
        float farthest = 0f;
        for (int i : geometry.indices()) {
            rest.set(v[i * 3], v[i * 3 + 1], v[i * 3 + 2]);
            Skin.Influence skin = skinned[i];
            if (skin == null || skin.joints().length == 0) {
                joints[partOf[i]].transformPosition(rest, at);
            } else {
                at.zero();
                int[] by = skin.joints();
                float[] weights = skin.weights();
                for (int k = 0; k < by.length; k++) at.fma(weights[k], joints[by[k]].transformPosition(rest, moved));
            }
            farthest = Math.max(farthest, at.distance(centre));
        }
        return farthest;
    }
}
