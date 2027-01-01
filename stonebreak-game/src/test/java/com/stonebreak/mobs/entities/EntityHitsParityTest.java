package com.stonebreak.mobs.entities;

import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The engine's ray query (OpenMason #139) hits what the Java loops it replaced hit: the same entity,
 * at the same distance to the bit, in the same order. {@link Frozen} is a copy of those loops and of
 * the hitbox arithmetic from before the move; never edit it to make a test pass.
 */
class EntityHitsParityTest {

    private final World world = mock(World.class);
    private EntityManager em;

    @BeforeAll
    static void loadModels() {
        SbeEntityRegistry.scanAndLoad();
    }

    @AfterEach
    void tearDown() {
        if (em != null) em.cleanup();
    }

    /** Every glossary creature several times over plus players, crowded round ({@code cx}, 64, {@code cz}). */
    private List<LivingEntity> crowd(Random random, double cx, double cz) {
        when(world.isKnown(anyLong(), anyLong(), anyLong())).thenReturn(true);
        em = new EntityManager(world);
        when(world.getEntityManager()).thenReturn(em);
        List<LivingEntity> all = new ArrayList<>();
        for (int copy = 0; copy < 6; copy++) {
            for (EntityType type : EntityType.GLOSSARY_TYPES) {
                all.add(new StubMob(type, new Vector3d(cx, 64, cz), world));
            }
            all.add(new RemotePlayer(world, new Vector3d(cx, 64, cz), copy + 1, "archer"));
        }
        all.forEach(em::addEntity);
        em.update(0f);
        scatter(all, random, cx, cz);
        return all;
    }

    private static void scatter(List<LivingEntity> all, Random random, double cx, double cz) {
        for (LivingEntity e : all) {
            e.setPosition(cx + (random.nextDouble() - 0.5) * 16, 64 + random.nextDouble() * 3,
                    cz + (random.nextDouble() - 0.5) * 16);
            e.setYaw(random.nextFloat() * 720f - 360f);
            float scale = 0.5f + random.nextFloat();
            e.setScale(scale, scale * 1.1f, scale * 0.9f);
        }
    }

    private void compareAround(double cx, double cz) {
        Random random = new Random(139);
        List<LivingEntity> all = crowd(random, cx, cz);
        int hits = 0;
        int several = 0;
        for (int trial = 0; trial < 3000; trial++) {
            if (trial % 100 == 0) scatter(all, random, cx, cz);
            LivingEntity moved = all.get(random.nextInt(all.size())); // moves between queries are seen at once
            moved.setPosition(moved.getPosition().add(random.nextDouble() - 0.5, 0, random.nextDouble() - 0.5));
            Vector3d from = new Vector3d(cx + (random.nextDouble() - 0.5) * 18, 63.5 + random.nextDouble() * 4,
                    cz + (random.nextDouble() - 0.5) * 18);
            Vector3f dir = new Vector3f(random.nextFloat() - 0.5f, (random.nextFloat() - 0.5f) * 0.3f,
                    random.nextFloat() - 0.5f).normalize();
            Vector3d to = new Vector3d(from).add(new Vector3d(dir).mul(random.nextDouble() * 8));
            float margin = trial % 2 == 0 ? 0f : 0.3f;
            LivingEntity shooter = all.get(random.nextInt(all.size()));
            Predicate<LivingEntity> hittable = trial % 3 == 0 ? e -> true
                    : e -> e != shooter && e.getType() != EntityType.COW;

            List<ProjectileSweep.Crossing> want = Frozen.along(em, from, to, margin, hittable);
            assertEquals(want, ProjectileSweep.along(em, from, to, margin, hittable), "along, trial " + trial);
            assertSame(Frozen.firstHit(em, from, to, margin, hittable),
                    ProjectileSweep.firstHit(em, from, to, margin, hittable), "firstHit, trial " + trial);
            float range = trial % 5 == 0 ? 40f : 4f;
            ProjectileSweep.Crossing ray = ProjectileSweep.firstWithin(em, from, dir, range, hittable);
            assertSame(Frozen.raycast(em, from, dir, range, hittable), ray == null ? null : ray.entity(),
                    "ray, trial " + trial);
            hits += want.size();
            several += want.size() > 1 ? 1 : 0;
        }
        assertTrue(hits > 1000 && several > 200, "the rays hit something: " + hits + ", several at once: " + several);
    }

    @Test
    void hitsWhatTheJavaLoopsHit() {
        compareAround(0, 0);
    }

    @Test
    void hitsWhatTheJavaLoopsHitFarOut() {
        compareAround(3.0e9 + 0.25, -7.0e9);
    }

    @Test
    void theHitboxIsPlacedAsBefore() {
        Random random = new Random(7);
        for (LivingEntity e : crowd(random, 100, -50)) {
            for (int i = 0; i < 200; i++) {
                e.setYaw(random.nextFloat() * 1080f - 540f);
                Entity.BoundingBox want = Frozen.hitBox(e);
                Entity.BoundingBox got = e.getHitBox();
                assertEquals(List.of(want.minX, want.minY, want.minZ, want.maxX, want.maxY, want.maxZ),
                        List.of(got.minX, got.minY, got.minZ, got.maxX, got.maxY, got.maxZ),
                        e.getType() + " facing " + e.getYaw());
            }
        }
    }

    @Test
    void theRangeItselfIsOutOfReach() {
        em = new EntityManager(world);
        StubMob cow = new StubMob(EntityType.COW, new Vector3d(0, 64, 0), world);
        em.addEntity(cow);
        em.update(0f);
        Entity.BoundingBox box = cow.getHitBox();
        Vector3d eye = new Vector3d(box.minX - 4.0, (box.minY + box.maxY) / 2, 0);
        Vector3f dir = new Vector3f(1, 0, 0);
        assertEquals(4.0f, box.rayIntersect(eye, dir));
        assertNull(ProjectileSweep.firstWithin(em, eye, dir, 4.0f, e -> true));
        eye.x += 0.01;
        assertSame(cow, ProjectileSweep.firstWithin(em, eye, dir, 4.0f, e -> true).entity());
    }

    /** {@code ProjectileSweep}, {@code RaycastEngine} and {@code ModelBounds.placed} as they were in Java (2026-12-24). */
    private static final class Frozen {

        static LivingEntity firstHit(EntityManager em, Vector3dc from, Vector3dc to, float margin,
                                     Predicate<LivingEntity> hittable) {
            Vector3d dir = new Vector3d(to).sub(from);
            LivingEntity closest = null;
            float closestT = Float.MAX_VALUE;
            for (LivingEntity le : em.getLivingEntities()) {
                if (!hittable.test(le)) {
                    continue;
                }
                float t = hitBox(le).expand(margin).rayIntersect(from, dir);
                if (t <= 1.0f && t < closestT) {
                    closestT = t;
                    closest = le;
                }
            }
            return closest;
        }

        static List<ProjectileSweep.Crossing> along(EntityManager em, Vector3dc from, Vector3dc to, float margin,
                                                    Predicate<LivingEntity> hittable) {
            Vector3d dir = new Vector3d(to).sub(from);
            List<ProjectileSweep.Crossing> crossings = new ArrayList<>();
            for (LivingEntity le : em.getLivingEntities()) {
                if (!hittable.test(le)) {
                    continue;
                }
                float t = hitBox(le).expand(margin).rayIntersect(from, dir);
                if (t <= 1.0f) {
                    crossings.add(new ProjectileSweep.Crossing(le, t));
                }
            }
            crossings.sort(Comparator.comparingDouble(ProjectileSweep.Crossing::t));
            return crossings;
        }

        static LivingEntity raycast(EntityManager em, Vector3dc origin, Vector3fc direction, float maxRange,
                                    Predicate<LivingEntity> targets) {
            LivingEntity closest = null;
            float closestT = maxRange;
            for (LivingEntity entity : em.getLivingEntities().stream().filter(targets).toList()) {
                float t = hitBox(entity).rayIntersect(origin, direction);
                if (t < closestT) {
                    closestT = t;
                    closest = entity;
                }
            }
            return closest;
        }

        static Entity.BoundingBox hitBox(LivingEntity e) {
            ModelBounds model = ModelBounds.of(e.modelObjectId(), e.getTextureVariant());
            if (model == null) {
                return e.getBoundingBox();
            }
            Vector3d p = e.getPosition();
            return placed(model, p.x, p.y - e.getLegHeight() + e.renderLift(), p.z, e.modelYaw(),
                    e.getScale().x, e.getScale().y, e.getScale().z);
        }

        private static Entity.BoundingBox placed(ModelBounds m, double x, double feetY, double z, float yawDegrees,
                                                 float scaleX, float scaleY, float scaleZ) {
            double yaw = Math.toRadians(yawDegrees);
            float cos = (float) Math.cos(yaw);
            float sin = (float) Math.sin(yaw);
            float lowX = Float.POSITIVE_INFINITY, lowZ = Float.POSITIVE_INFINITY;
            float highX = Float.NEGATIVE_INFINITY, highZ = Float.NEGATIVE_INFINITY;
            for (float mx : new float[]{m.minX() * scaleX, m.maxX() * scaleX}) {
                for (float mz : new float[]{m.minZ() * scaleZ, m.maxZ() * scaleZ}) {
                    float wx = cos * mx + sin * mz; // JOML rotateY
                    float wz = -sin * mx + cos * mz;
                    lowX = Math.min(lowX, wx); highX = Math.max(highX, wx);
                    lowZ = Math.min(lowZ, wz); highZ = Math.max(highZ, wz);
                }
            }
            return new Entity.BoundingBox(x + lowX, feetY, z + lowZ,
                    x + highX, feetY + (m.maxY() - m.minY()) * scaleY, z + highZ);
        }
    }
}
