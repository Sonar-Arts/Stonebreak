package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
final class FrozenBassSpawner {

    private static final float SPAWN_INTERVAL_SECONDS = 5f;
    private static final float DESPAWN_INTERVAL_SECONDS = 1f;
    /** Columns tried for each player and interval: most are dry land. */
    private static final int ATTEMPTS = 32;

    /** How far from a player a school appears, in blocks. */
    static final int MIN_DISTANCE = 20;
    static final int MAX_DISTANCE = 56;
    /** Farther than this from every player and a fish is gone. */
    static final int DESPAWN_DISTANCE = 80;
    /** Most fish about one player. */
    static final int CAP = 16;
    /** A school is put down at least this far from every other fish. */
    static final int SCHOOL_SPACING = 14;

    static final int SCHOOL_MIN = 2;
    static final int SCHOOL_MAX = 4;

    private final FrozenEntitySpawner sites;
    private final EntityManager entityManager;
    private final Random random;
    private float spawnTimer;
    private float despawnTimer;

    FrozenBassSpawner(FrozenEntitySpawner sites, EntityManager entityManager, Random random) {
        this.sites = sites;
        this.entityManager = entityManager;
        this.random = random;
    }

    void update(float deltaTime) {
        spawnTimer += deltaTime;
        if (spawnTimer >= SPAWN_INTERVAL_SECONDS) {
            spawnTimer = 0f;
            for (FrozenEntitySpawner.SpawnAnchor anchor : FrozenEntitySpawner.spawningAnchors(sites.collectAnchors())) {
                stock(anchor.position());
            }
        }
        despawnTimer += deltaTime;
        if (despawnTimer >= DESPAWN_INTERVAL_SECONDS) {
            despawnTimer = 0f;
            despawnStragglers();
        }
    }

    /** Puts one school in the water around {@code player}, if there is room for it and water. */
    private void stock(Vector3dc player) {
        List<Vector3d> fish = fish().stream().map(Entity::getPosition).toList();
        long about = fish.stream().filter(at -> at.distance(player) <= DESPAWN_DISTANCE).count();
        if (CAP - about < SCHOOL_MAX) {
            return;
        }
        for (int i = 0; i < ATTEMPTS; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = MIN_DISTANCE + random.nextDouble() * (MAX_DISTANCE - MIN_DISTANCE);
            Vector3d spot = FrozenFreshWater.spotIn(sites.world(), (long) Math.floor(player.x() + Math.cos(angle) * distance),
                    (long) Math.floor(player.z() + Math.sin(angle) * distance));
            if (spot != null && fish.stream().noneMatch(at -> at.distance(spot) < SCHOOL_SPACING)) {
                spawnSchool(spot);
                return;
            }
        }
    }

    private void spawnSchool(Vector3dc spot) {
        int size = SCHOOL_MIN + random.nextInt(SCHOOL_MAX - SCHOOL_MIN + 1);
        List<Entity> school = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Vector3d at = new Vector3d(spot);
            if (i > 0) {
                at.add(random.nextDouble() * 2 - 1, 0.0, random.nextDouble() * 2 - 1);
            }
            boolean wet = sites.world().isWaterSourceAt((long) Math.floor(at.x), (long) Math.floor(at.y),
                    (long) Math.floor(at.z));
            Entity fish = entityManager.spawnEntity(EntityType.BASS, wet ? at : spot);
            if (fish != null) {
                fish.setRotation(new Vector3f(0f, random.nextFloat() * 360f, 0f));
                school.add(fish);
            }
        }
        if (!school.isEmpty()) {
            school.get(0).onSpawnedWithGroup(school);
        }
    }

    private void despawnStragglers() {
        List<FrozenEntitySpawner.SpawnAnchor> anchors = sites.collectAnchors();
        if (anchors.isEmpty()) {
            return;
        }
        for (Entity fish : fish()) {
            Vector3d at = fish.getPosition();
            if (anchors.stream().noneMatch(anchor -> at.distance(anchor.position()) <= DESPAWN_DISTANCE)) {
                entityManager.removeEntity(fish);
            }
        }
    }

    /** Every living bass, those just spawned included. */
    private List<Entity> fish() {
        return entityManager.getAllEntitiesIncludingPending().stream()
                .filter(e -> e.isAlive() && e.getType() == EntityType.BASS).toList();
    }
}
