package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.perception.SightLine;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Who is around for a vulture or a chick to eat, and which of them it goes for. */
final class PreyFinder {

    private final SightLine sight = new SightLine();

    /** Every player and prey mob within {@code radius} of {@code center}. */
    List<Prey> around(World world, PlayerLocator players, Vector3dc center, float radius) {
        List<Prey> found = players(players, center, radius);
        EntityManager entities = world != null ? world.getEntityManager() : null;
        if (entities != null) {
            for (Entity entity : entities.getEntitiesInRange(center, radius)) {
                if (entity instanceof LivingEntity mob && MobPrey.KINDS.contains(mob.getType())) {
                    found.add(new MobPrey(mob, sight));
                }
            }
        }
        return found;
    }

    /** Every player within {@code radius} of {@code center}. */
    static List<Prey> players(PlayerLocator players, Vector3dc center, float radius) {
        List<Prey> found = new ArrayList<>();
        players.forEachPlayer(center, radius, player -> found.add(new PlayerPrey(players, player.id())));
        return found;
    }

    /**
     * What a vulture at {@code from} hunts next: the nearer the likelier, with some chance in it, and
     * less likely the kind it hunted last. {@code fair} is asked of the likeliest first and only until
     * one passes, so the costly questions (sky, sight) are asked of few.
     *
     * @return null when none is fair prey
     */
    static Prey choose(List<Prey> candidates, Vector3dc from, EntityType lastKind, RandomGenerator random,
                       Predicate<Prey> fair) {
        record Scored(Prey prey, double score) {}
        List<Scored> scored = new ArrayList<>(candidates.size());
        Vector3d feet = new Vector3d();
        for (Prey prey : candidates) {
            if (prey.feet(feet) != null) {
                double chance = 0.7 + 0.6 * random.nextFloat();
                scored.add(new Scored(prey, feet.distance(from) * chance
                        * (prey.kind() == lastKind ? VultureTuning.SAME_KIND_PENALTY : 1f)));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score));
        for (Scored s : scored) {
            if (fair.test(s.prey())) {
                return s.prey();
            }
        }
        return null;
    }

    /** The nearest of {@code candidates} in {@code home} and within a chick's reach of {@code chick}, or null. */
    static Prey nearestInNest(List<Prey> candidates, VultureHome home, Vector3dc chick) {
        Prey nearest = null;
        double best = VultureTuning.PECK_REACH;
        Vector3d feet = new Vector3d();
        for (Prey prey : candidates) {
            if (prey.feet(feet) != null && home.contains(feet)) {
                double distance = Math.hypot(feet.x - chick.x(), feet.z - chick.z());
                if (distance <= best) {
                    best = distance;
                    nearest = prey;
                }
            }
        }
        return nearest;
    }
}
