package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.config.Settings;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.gameWorld.shadow.ShadowCasters;
import com.stonebreak.rendering.gameWorld.shadow.TorchPlans;
import com.stonebreak.rendering.gameWorld.shadow.TorchShadowRenderer;
import com.stonebreak.rendering.lighting.DynamicLights;
import com.stonebreak.rendering.lighting.PointLightGlsl;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Who casts into each face of each torch, by the engine's plan against the game's own culling before it
 * ({@link FrozenTorchCasterCulling}, Stonebreak #474), on random crowds around random torches. The plan's distance test is
 * the stricter one. A caster it drops may still be inside the face's frustum, whose corners reach past the light's radius;
 * what makes it invisible is that its sphere is wholly beyond the radius, where the light has faded to nothing, and so is
 * whatever it could shade. That the spheres hold the models is {@link ShadowCasterSphereTest}'s.
 */
class TorchCasterParityTest {
    private static final float RADIUS = PointLightGlsl.RADIUS;
    private static final int SCENES = 60;
    /** What float render coordinates may be off by. */
    private static final double ROUNDING = 1e-3;

    private record Sphere(double x, double y, double z, float radius) {
        double gapTo(Vector3d light) {
            return light.distance(x, y, z) - radius;
        }
    }

    /** A crowd and its lights; light 0 is the local player's torch in every other scene, light 1 the remote player's. */
    private static final class Scene {
        final Vector3d centre = new Vector3d();
        final List<Entity> entities = new ArrayList<>();
        final Map<BlockPos, BlockType> blocks = new LinkedHashMap<>();
        final List<Vector3d> lights = new ArrayList<>();
        Player player;
        RemotePlayer carrier;
        boolean held;
    }

    private final Map<Integer, Object> keyOf = new HashMap<>();
    private final Map<Object, Sphere> sphereOf = new HashMap<>();
    private int dropped, droppedInsideTheFrustum, added, kept, excluded;

    @AfterEach
    void originBack() {
        RenderOrigin.reset();
    }

    @Test
    void everyFaceSeesWhatItSawButForWhatTheLightCannotReach() {
        SbeEntityRegistry.scanAndLoad();
        BlockCasterScene blocks = new BlockCasterScene();
        List<BlockType> types = BlockCasterScene.animatedTypes();
        World open = mock(World.class);
        when(open.isColumnReadyAt(anyLong(), anyLong())).thenReturn(true);
        when(open.isAreaReadyAt(anyLong(), anyLong(), anyLong())).thenReturn(true);
        EntityManager spawner = new EntityManager(open);
        EntityManager all = mock(EntityManager.class);
        SbeEntityRenderer models = mock(SbeEntityRenderer.class);
        EntityShadowCasters entityCasters = new EntityShadowCasters(models, new SbeMobRenderer(models, null));
        Random random = new Random(474);
        ShadowCasters casters = recording();
        try (TorchShadowRenderer renderer = new TorchShadowRenderer(null, casters);
             MockedStatic<Game> game = mockStatic(Game.class);
             MockedStatic<DynamicLights> lights = mockStatic(DynamicLights.class)) {
            game.when(Game::getEntityManager).thenReturn(all);
            for (int s = 0; s < SCENES; s++) {
                Scene scene = scene(random, s, open, spawner, types);
                RenderOrigin.update(scene.centre.x, scene.centre.y, scene.centre.z);
                when(all.getAllEntities()).thenReturn(scene.entities);
                World world = blocks.world(scene.blocks);
                // All lights at once: the faces of the plan.
                Runnable plan = () -> {
                    keyOf.clear();
                    sphereOf.clear();
                    casters.begin();
                    entityCasters.addTo(casters, world, scene.player);
                };
                publish(lights, scene, 0, scene.lights.size());
                plan.run();
                compareFaces(scene, world, TorchPlans.plan(renderer, world, scene.player, blocks.renderer));
                // One light at a time: what is drawn of it, after the exclusions.
                for (int light = 0; light < scene.lights.size(); light++) {
                    publish(lights, scene, light, 1);
                    plan.run();
                    MasonLights.PointShadows planned = TorchPlans.plan(renderer, world, scene.player, blocks.renderer);
                    compareDrawn(scene, world, light, planned, casters);
                }
            }
        } finally {
            casters.close();
            spawner.cleanup();
        }
        assertTrue(kept > 5000, "crowds near the torches: " + kept);
        assertTrue(dropped > 100, "the stricter distance test drops some: " + dropped);
        assertTrue(droppedInsideTheFrustum > 0, "some of them in a face's corner");
        assertTrue(excluded > 20, "carriers and campfires: " + excluded);
    }

    private void compareFaces(Scene scene, World world, MasonLights.PointShadows planned) {
        for (int light = 0; light < scene.lights.size(); light++) {
            for (int face = 0; face < MasonLights.SHADOW_FACES; face++) {
                MasonLights.View view = planned.view(light, face);
                Set<Object> now = identities();
                for (int i = 0; i < view.casterCount(); i++) now.add(keyOf.get(view.caster(i)));
                Set<Object> before = before(scene, world, light, view, true);
                Set<Object> inFrustum = before(scene, world, light, view, false);
                Vector3d at = scene.lights.get(light);
                String where = "scene at " + scene.centre + ", light " + light + ", face " + face + ": ";
                for (Object caster : before) {
                    if (now.contains(caster)) {
                        kept++;
                        continue;
                    }
                    // One no light sees is not even handed over: its own sphere says why.
                    double gap = sphere(caster).gapTo(at);
                    if (gap < RADIUS - ROUNDING) fail(where + caster + " no longer casts, " + gap + " from the light");
                    dropped++;
                    if (gap < RADIUS * Math.sqrt(3)) droppedInsideTheFrustum++;
                }
                for (Object caster : now) {
                    if (before.contains(caster) || isExcluded(scene, light, caster)) continue;
                    // The vulture's sphere grew to hold its wings: it may enter faces it was missing from.
                    assertTrue(inFrustum.contains(caster) || caster instanceof DireVulture, where + caster + " casts anew");
                    added++;
                }
            }
        }
    }

    private void compareDrawn(Scene scene, World world, int light, MasonLights.PointShadows planned, ShadowCasters casters) {
        Set<Object> before = identities();
        Set<Object> seen = identities();
        for (int face = 0; face < MasonLights.SHADOW_FACES; face++) {
            MasonLights.View view = planned.view(0, face);
            before.addAll(before(scene, world, light, view, true));
            for (int i = 0; i < view.casterCount(); i++) seen.add(keyOf.get(view.caster(i)));
        }
        Set<Object> drawn = identities();
        for (int caster : TorchPlans.wanted(casters)) drawn.add(keyOf.get(caster));
        for (Object caster : seen) {
            boolean out = isExcluded(scene, light, caster);
            if (out) {
                excluded++;
                assertFalse(before.contains(caster), caster + " did not cast before either");
            }
            assertEquals(!out, drawn.contains(caster), caster + " in light " + light);
        }
        assertTrue(seen.containsAll(drawn));
    }

    /** The per-light rules: the local player and a torch's carrier in their own light, the campfire around its own. */
    private static boolean isExcluded(Scene scene, int light, Object caster) {
        if (caster == scene.player) return scene.held && light == 0;
        if (caster == scene.carrier) return light == 1;
        return caster instanceof BlockPos pos && scene.blocks.get(pos) == BlockType.CAMPFIRE
                && scene.lights.get(light).distance(pos.x() + .5, pos.y() + .5, pos.z() + .5) < .5;
    }

    private static Set<Object> before(Scene scene, World world, int light, MasonLights.View view, boolean withinReach) {
        Player body = scene.held && light == 0 ? null : scene.player;
        return FrozenTorchCasterCulling.face(scene.entities, world, body, light == 1 ? scene.carrier : null, scene.blocks,
                new Matrix4f().set(view.view()), new Matrix4f().set(view.projection()), scene.lights.get(light), RADIUS,
                withinReach);
    }

    private Sphere sphere(Object caster) {
        Sphere given = sphereOf.get(caster);
        if (given != null) return given;
        BlockPos pos = (BlockPos) caster; // only blocks are left out beforehand
        return new Sphere(pos.x() + .5, pos.y() + 1., pos.z() + .5, 2f);
    }

    private static Set<Object> identities() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    /** The real casters, noting whose index is whose. */
    private ShadowCasters recording() {
        ShadowCasters casters = spy(new ShadowCasters());
        doAnswer(add -> {
            int index = (int) add.callRealMethod();
            double x = add.getArgument(1), y = add.getArgument(2), z = add.getArgument(3);
            Object key = add.getArgument(0);
            if (key == null) key = blockAt(x, y - 1, z);
            keyOf.put(index, key);
            sphereOf.put(key, new Sphere(x, y, z, add.getArgument(4)));
            return index;
        }).when(casters).add(any(), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), anyInt(), any());
        return casters;
    }

    private Map<BlockPos, BlockType> sceneBlocks = Map.of();

    /** The scene's own instance of a position: the sets go by identity. */
    private BlockPos blockAt(double x, double y, double z) {
        BlockPos at = new BlockPos((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        return sceneBlocks.keySet().stream().filter(at::equals).findFirst().orElseThrow();
    }

    /** Publishes {@code count} of the scene's lights from {@code first} on, with who holds them. */
    private static void publish(MockedStatic<DynamicLights> lights, Scene scene, int first, int count) {
        lights.when(DynamicLights::count).thenReturn(count);
        lights.when(DynamicLights::heldTorchIndex).thenReturn(scene.held && first == 0 ? 0 : -1);
        lights.when(() -> DynamicLights.position(anyInt(), any(Vector3d.class)))
                .thenAnswer(at -> at.<Vector3d>getArgument(1).set(scene.lights.get(first + at.<Integer>getArgument(0))));
        lights.when(() -> DynamicLights.renderPosition(anyInt(), any(Vector3f.class)))
                .thenAnswer(at -> RenderOrigin.toRender(scene.lights.get(first + at.<Integer>getArgument(0)),
                        at.<Vector3f>getArgument(1)));
        lights.when(() -> DynamicLights.holder(anyInt()))
                .thenAnswer(at -> first + at.<Integer>getArgument(0) == 1 ? scene.carrier : null);
    }

    private Scene scene(Random random, int number, World open, EntityManager spawner, List<BlockType> types) {
        Scene scene = new Scene();
        // At the centre of the world, and far out where floats are coarse.
        if (number % 3 != 0) scene.centre.set(random.nextInt(-200_000, 200_000), 70, random.nextInt(-200_000, 200_000));
        for (EntityType type : EntityType.GLOSSARY_TYPES) {
            for (int i = 0; i < 3; i++) scene.entities.add(spawner.spawnEntity(type, near(random, scene, 18)));
        }
        scene.entities.add(new Dinghy(open, near(random, scene, 14), 0f));
        scene.carrier = new RemotePlayer(open, near(random, scene, 8), 7, "carrier");
        scene.entities.add(scene.carrier);
        scene.entities.add(new RemotePlayer(open, near(random, scene, 14), 8, "guest"));
        scene.player = mock(Player.class);
        when(scene.player.getPosition()).thenReturn(near(random, scene, 8));
        for (int i = 0; i < 40; i++) {
            Vector3d at = near(random, scene, 16);
            scene.blocks.putIfAbsent(new BlockPos((int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z)),
                    types.get(random.nextInt(types.size())));
        }
        BlockPos fire = new BlockPos((int) scene.centre.x + 3, (int) scene.centre.y, (int) scene.centre.z - 2);
        scene.blocks.remove(fire);
        scene.blocks.put(fire, BlockType.CAMPFIRE);
        sceneBlocks = scene.blocks;

        scene.held = number % 2 == 0;
        scene.lights.add(scene.player.getPosition().add(.3, 1.4, -.2, new Vector3d()));
        scene.lights.add(scene.carrier.getPosition().add(-.3, 1.2, .2, new Vector3d()));
        scene.lights.add(new Vector3d(fire.x() + .5, fire.y() + .5, fire.z() + .5));
        for (int i = 0; i < 5; i++) scene.lights.add(near(random, scene, 12));
        return scene;
    }

    private static Vector3d near(Random random, Scene scene, double reach) {
        return new Vector3d(scene.centre.x + random.nextDouble(-reach, reach), scene.centre.y + random.nextDouble(-reach, reach) * .6,
                scene.centre.z + random.nextDouble(-reach, reach));
    }
}
