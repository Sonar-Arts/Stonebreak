package com.stonebreak.mobs.bass;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Two to four bass that keep together. The first is the leader: it picks where to go and when to rest,
 * the others hold a place beside and behind it. What one of them feels, all of them flee.
 *
 * <p>A bass alone is a school of one, and joins the first school with room that it comes near.
 */
final class BassSchool {

    static final int MAX_SIZE = 4;

    /** Past this from the leader a fish is on its own. */
    private static final float LOST_DISTANCE = 24f;
    private static final float JOIN_DISTANCE = 10f;
    private static final float JOIN_INTERVAL = 2f;
    /** How often the water is felt for a disturbance. */
    private static final float SENSE_INTERVAL = 0.25f;
    /** How long they flee on after the last they felt of it. */
    private static final float ALARM_SECONDS = 2.5f;

    private static final int GOAL_ATTEMPTS = 8;
    private static final float GOAL_MIN = 3f;
    private static final float GOAL_MAX = 10f;
    private static final float GOAL_REACHED = 1f;
    private static final float GOAL_TIMEOUT = 15f;
    private static final float REST_CHANCE = 0.4f;
    private static final float REST_MIN = 3f;
    private static final float REST_MAX = 8f;

    /** Places behind the leader as {aside, back}, in lengths of the school's largest fish. */
    private static final float[][] PLACES = {{-0.7f, 0.7f}, {0.8f, 0.9f}, {0.05f, 1.6f}};

    private final List<Bass> members = new ArrayList<>(MAX_SIZE);

    private final Vector3d threat = new Vector3d();
    private float alarm;
    private float senseTimer;
    private float joinTimer;

    private Vector3d goal;
    private float goalTimer;

    BassSchool(Bass first) {
        members.add(first);
    }

    /** Makes schools of {@code fish}, in order, no more than {@link #MAX_SIZE} in any. */
    static void gather(List<Bass> fish) {
        for (int i = 0; i < fish.size(); i++) {
            if (i % MAX_SIZE != 0) {
                fish.get(i).join(fish.get(i - i % MAX_SIZE).school());
            }
        }
    }

    /** For {@link Bass#join} alone. */
    void add(Bass fish) {
        members.add(fish);
    }

    /** For {@link Bass#join} and a fish that is gone. */
    void remove(Bass fish) {
        members.remove(fish);
    }

    int size() {
        return members.size();
    }

    Bass leader() {
        return members.get(0);
    }

    /** One tick, run by the leader for all of them. */
    void tick(PlayerLocator players, RandomGenerator random, float deltaTime) {
        dropTheLost();
        alarm = Math.max(0f, alarm - deltaTime);
        senseTimer -= deltaTime;
        if (senseTimer <= 0f) {
            senseTimer = SENSE_INTERVAL;
            sense(players);
        }
        if (size() == 1) {
            joinTimer -= deltaTime;
            if (joinTimer <= 0f) {
                joinTimer = JOIN_INTERVAL;
                if (foundCompany()) {
                    return; // this school is no more
                }
            }
        }
        if (!alarmed()) {
            roam(random, deltaTime);
        }
    }

    private void dropTheLost() {
        Vector3d lead = leader().getPosition();
        for (Bass fish : List.copyOf(members)) {
            if (fish != leader() && fish.getPosition().distance(lead) > LOST_DISTANCE) {
                fish.leaveSchool();
            }
        }
    }

    /** Whether the loner joined another school. */
    private boolean foundCompany() {
        Bass alone = leader();
        EntityManager entities = alone.getWorld() != null ? alone.getWorld().getEntityManager() : null;
        if (entities == null) {
            return false;
        }
        for (Entity entity : entities.getEntitiesInRange(alone.getPosition(), JOIN_DISTANCE)) {
            if (entity instanceof Bass other && other != alone && other.school().size() < MAX_SIZE) {
                alone.join(other.school());
                return true;
            }
        }
        return false;
    }

    // ─── Alarm ───────────────────────────────────────────────────────────────

    private void sense(PlayerLocator players) {
        for (Bass fish : members) {
            Vector3d felt = WaterDisturbance.near(fish.getWorld(), players, fish.middle());
            if (felt != null) {
                alarm(felt);
                return;
            }
        }
    }

    /** All of them flee from {@code from}. */
    void alarm(Vector3dc from) {
        threat.set(from);
        alarm = ALARM_SECONDS;
        goal = null; // wherever they were going, they start over once it is quiet
    }

    boolean alarmed() {
        return alarm > 0f;
    }

    Vector3dc threat() {
        return threat;
    }

    /** They bolt at the pace of the slowest, so none is left behind. */
    float boltSpeed() {
        float slowest = Float.MAX_VALUE;
        for (Bass fish : members) {
            slowest = Math.min(slowest, fish.size().boltSpeed());
        }
        return slowest;
    }

    // ─── Roaming ─────────────────────────────────────────────────────────────

    /** Where the leader is headed, or null while they rest. */
    Vector3dc goal() {
        return goal;
    }

    private void roam(RandomGenerator random, float deltaTime) {
        goalTimer -= deltaTime;
        if (goal != null && leader().getPosition().distance(goal) < GOAL_REACHED && random.nextFloat() < REST_CHANCE) {
            rest(random);
        } else if (goalTimer <= 0f || (goal != null && leader().getPosition().distance(goal) < GOAL_REACHED)) {
            pickGoal(random);
        }
    }

    private void rest(RandomGenerator random) {
        goal = null;
        goalTimer = random.nextFloat(REST_MIN, REST_MAX);
    }

    /** Somewhere in open water in a straight line from the leader, at any depth. */
    private void pickGoal(RandomGenerator random) {
        Vector3d at = leader().middle();
        SwimSpace water = SwimSpace.around(leader().getWorld(), at.x, at.y, at.z);
        for (int i = 0; i < GOAL_ATTEMPTS; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            float x = (float) Math.cos(angle);
            float z = (float) Math.sin(angle);
            float distance = Math.min(water.reach(at.x, at.y, at.z, x, z, leader().flank(), GOAL_MAX) - leader().nose(),
                    random.nextFloat(GOAL_MIN, GOAL_MAX));
            if (distance < GOAL_MIN) {
                continue;
            }
            double gx = at.x + x * distance;
            double gz = at.z + z * distance;
            double bed = water.bed(gx, at.y, gz);
            double room = water.surface(gx, at.y, gz) - bed - leader().getHeight();
            goal = new Vector3d(gx, bed + Math.max(0.0, room) * random.nextFloat(0.15f, 0.85f), gz);
            goalTimer = GOAL_TIMEOUT;
            return;
        }
        rest(random); // hemmed in: try again later
    }

    /** {@code fish}'s place behind the leader. */
    Vector3d placeOf(Bass fish) {
        float[] place = PLACES[Math.max(0, members.indexOf(fish) - 1) % PLACES.length];
        float length = 0f;
        for (Bass member : members) {
            length = Math.max(length, member.size().length());
        }
        Vector3f ahead = leader().getForwardDirection();
        float aside = place[0] * length;
        float back = place[1] * length;
        Vector3d behind = leader().getPosition()
                .add(-ahead.x * back - ahead.z * aside, 0.0, -ahead.z * back + ahead.x * aside);
        // Against a bank there is no room for the place: close in on the leader instead.
        return leader().canSwimTo(behind) ? behind : behind.lerp(leader().getPosition(), 0.6);
    }
}
