package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;

import com.stonebreak.core.Game;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BooleanSupplier;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
final class FrozenHostileSpawner {

    private static final float SPAWN_INTERVAL_SECONDS = 20.0f;
    private static final float DESPAWN_INTERVAL_SECONDS = 1.0f;
    /** How often the players' Shade clocks are run on. */
    private static final float CLOCK_INTERVAL_SECONDS = 1.0f;
    /** Tries at a spot far enough out before a rule gives up for this interval. */
    private static final int SPOT_ATTEMPTS = 4;

    static final int MAX_DISTANCE = 48;
    /** Farther than this from every player and a hostile is gone. */
    static final int DESPAWN_DISTANCE = 64;

    static final List<FrozenHostileSpawnRule> RULES = List.of(FrozenHostileSpawnRule.GOBLIN, FrozenHostileSpawnRule.VESTIGE);

    private final FrozenEntitySpawner sites;
    private final EntityManager entityManager;
    private final Random random;
    /** A Shade clock for each rule that spawns on one, in place of the interval. */
    private final Map<FrozenHostileSpawnRule, FrozenShadeClock> clocks = new LinkedHashMap<>();

    private BooleanSupplier isNight = FrozenHostileSpawner::clientNight;
    private float spawnTimer;
    private float despawnTimer;
    private float clockTimer;

    FrozenHostileSpawner(FrozenEntitySpawner sites, EntityManager entityManager, Random random) {
        this.sites = sites;
        this.entityManager = entityManager;
        this.random = random;
        for (FrozenHostileSpawnRule rule : RULES) {
            if (rule.shadeClockSeconds() > 0f) {
                clocks.put(rule, new FrozenShadeClock(rule.shadeClockSeconds()));
            }
        }
    }

    void setNightSource(BooleanSupplier isNight) {
        this.isNight = isNight != null ? isNight : FrozenHostileSpawner::clientNight;
    }

    private static boolean clientNight() {
        TimeOfDay time = Game.getTimeOfDay();
        return time != null && time.isNight();
    }

    void update(float deltaTime) {
        clockTimer += deltaTime;
        if (clockTimer >= CLOCK_INTERVAL_SECONDS) {
            runClocks(clockTimer);
            clockTimer = 0f;
        }
        spawnTimer += deltaTime;
        if (spawnTimer >= SPAWN_INTERVAL_SECONDS) {
            spawnTimer = 0f;
            boolean night = isNight.getAsBoolean();
            for (FrozenHostileSpawnRule rule : RULES) {
                if (!clocks.containsKey(rule) && rule.when().allows(sites.world(), night)) {
                    spawnGroup(rule);
                }
            }
        }
        despawnTimer += deltaTime;
        if (despawnTimer >= DESPAWN_INTERVAL_SECONDS) {
            despawnTimer = 0f;
            despawnStragglers();
        }
    }

    /** Runs the Shade clocks on; each that comes round while its rule's time is right spawns near its player. */
    private void runClocks(float elapsed) {
        World world = sites.world();
        List<FrozenEntitySpawner.SpawnAnchor> anchors = sites.collectAnchors();
        boolean night = isNight.getAsBoolean();
        clocks.forEach((rule, clock) -> {
            for (FrozenEntitySpawner.SpawnAnchor anchor : clock.update(anchors, elapsed,
                    point -> FrozenHostileSpawnRule.isShade(world, point))) {
                if (rule.when().allows(world, night)) {
                    spawnGroupNear(rule, anchor);
                }
            }
        });
    }

    private void spawnGroup(FrozenHostileSpawnRule rule) {
        List<FrozenEntitySpawner.SpawnAnchor> anchors = sites.collectAnchors();
        if (!anchors.isEmpty()) {
            spawnGroupNear(rule, anchors.get(random.nextInt(anchors.size())));
        }
    }

    private void spawnGroupNear(FrozenHostileSpawnRule rule, FrozenEntitySpawner.SpawnAnchor anchor) {
        int room = rule.cap() - count(rule.type());
        if (room < rule.groupMin()) {
            return;
        }
        Vector3d spot = findSpot(rule, anchor.position());
        if (spot == null || !roll(rule.chance().at(sites.world(), spot))) {
            return; // try again next interval
        }
        int size = Math.min(room, rule.groupMin() + random.nextInt(rule.groupMax() - rule.groupMin() + 1));
        List<Entity> group = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Vector3d pos = i == 0 ? spot : sites.jitterStandable(spot);
            if (pos != null && sites.isValidSpawnLocation(pos, rule.type())
                    && rule.where().allows(sites.world(), pos, anchor.position())) {
                Entity spawned = entityManager.spawnEntity(rule.type(), pos);
                if (spawned != null) {
                    group.add(spawned);
                }
            }
        }
        if (!group.isEmpty()) {
            group.get(0).onSpawnedWithGroup(group); // a goblin band becomes one pack
        }
    }

    private boolean roll(float chance) {
        return chance >= 1f || random.nextFloat() < chance;
    }

    private Vector3d findSpot(FrozenHostileSpawnRule rule, Vector3dc anchor) {
        World world = sites.world();
        for (int attempt = 0; attempt < SPOT_ATTEMPTS; attempt++) {
            Vector3d spot = sites.findSpawnNear(anchor, MAX_DISTANCE);
            if (spot != null && spot.distance(anchor) >= rule.minDistance()
                    && rule.where().allows(world, spot, anchor) && !crowded(rule, spot)) {
                return spot;
            }
        }
        return null;
    }

    /** Whether a living mob of the rule's type is within its {@link FrozenHostileSpawnRule#spacing() spacing} of {@code spot}. */
    private boolean crowded(FrozenHostileSpawnRule rule, Vector3dc spot) {
        if (rule.spacing() <= 0f) {
            return false;
        }
        for (Entity entity : entityManager.getAllEntitiesIncludingPending()) {
            if (entity.isAlive() && entity.getType() == rule.type()
                    && entity.getPosition().distance(spot) < rule.spacing()) {
                return true;
            }
        }
        return false;
    }

    private void despawnStragglers() {
        List<FrozenEntitySpawner.SpawnAnchor> anchors = sites.collectAnchors();
        if (anchors.isEmpty()) {
            return;
        }
        for (Entity entity : entityManager.getAllEntitiesIncludingPending()) {
            if (entity.isAlive() && isRuled(entity.getType()) && !entity.isCommandSpawned()
                    && entity.despawnsWhenFar()
                    && !withinDistance(entity.getPosition(), anchors, DESPAWN_DISTANCE)) {
                entityManager.removeEntity(entity);
            }
        }
    }

    private static boolean isRuled(EntityType type) {
        for (FrozenHostileSpawnRule rule : RULES) {
            if (rule.type() == type) {
                return true;
            }
        }
        return false;
    }

    private int count(EntityType type) {
        int count = 0;
        for (Entity entity : entityManager.getAllEntitiesIncludingPending()) {
            if (entity.isAlive() && entity.getType() == type) {
                count++;
            }
        }
        return count;
    }

    private static boolean withinDistance(Vector3dc point, List<FrozenEntitySpawner.SpawnAnchor> anchors, float distance) {
        for (FrozenEntitySpawner.SpawnAnchor anchor : anchors) {
            if (point.distance(anchor.position()) <= distance) {
                return true;
            }
        }
        return false;
    }
}
