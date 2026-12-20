package com.stonebreak.battletest;

import com.openmason.engine.model.ModelFacing;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.goblin.TargetGoblin;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * {@code /firingrange}: a blank room with rings of {@link TargetGoblin}s around the player's start, one ring every
 * {@value #RING_SPACING} blocks out to 30. A scene of {@link BattleTestSession}, so the world and the player come back
 * untouched on leaving.
 */
public final class FiringRange {

    static final int RING_SPACING = 5;
    static final int RINGS = 6;
    static final int TARGETS_PER_RING = 8;

    private static final float[] FLOOR = {.62f, .62f, .62f, 0}, WALL = {.74f, .74f, .74f, 0}, LINE = {.30f, .30f, .32f, 0};
    /** A line's width as a share of its ring's radius: the far ones are seen at a glancing angle and would break up. */
    private static final float LINE_WIDTH = .02f;
    /** How far the distance lines lie above the floor, blocks. */
    private static final float LINE_LIFT = .02f;
    private static final int LINE_SEGMENTS = 96;

    private FiringRange() {
    }

    /** Takes the player to the range; returns what to tell them. */
    public static String enter() throws java.io.IOException {
        String refusal = BattleTestSession.begin("firingrange", FiringRange::stage);
        return refusal != null ? refusal : "Firing range: a ring of goblins every " + RING_SPACING + " m out to "
            + RINGS * RING_SPACING + " m, and a campfire behind you to change spells at. /firingrange leave returns.";
    }

    /** Whether the player is in the range now. */
    public static boolean isActive() {
        BattleTestSession session = BattleTestSession.current();
        return session != null && session.world() instanceof FiringRangeWorld;
    }

    static BattleTestSession.Stage stage() {
        // Camera yaw -90 looks north (-z), as in the ice arena.
        var spawn = new BattleTestArena.Spawn("player", 0, FiringRangeWorld.FLOOR_Y, 0, -90, 0, 0, 0);
        return new BattleTestSession.Stage("the firing range", new FiringRangeWorld(), mesh(), spawn, TimeOfDay.NOON,
            FiringRange::placeTargets);
    }

    private static void placeTargets(World world, EntityManager entities) {
        for (Vector3d post : posts()) {
            entities.addEntity(new TargetGoblin(world, post, ModelFacing.yawToward((float) -post.x, (float) -post.z)));
        }
    }

    /** Where the targets stand. Each ring is turned a little against the last, so no target hides behind another. */
    static List<Vector3d> posts() {
        List<Vector3d> posts = new ArrayList<>();
        for (int ring = 0; ring < RINGS; ring++) {
            double radius = (ring + 1) * RING_SPACING;
            for (int i = 0; i < TARGETS_PER_RING; i++) {
                double angle = 2 * Math.PI * (i + (double) ring / RINGS) / TARGETS_PER_RING;
                posts.add(new Vector3d(Math.cos(angle) * radius, FiringRangeWorld.FLOOR_Y, Math.sin(angle) * radius));
            }
        }
        return posts;
    }

    /** The room as it is drawn: plain floor, walls and ceiling, and a line on the floor under each ring. */
    static BattleTestMesh mesh() {
        var b = new BattleTestMesh.Builder();
        float h = FiringRangeWorld.HALF_SIZE, y0 = FiringRangeWorld.FLOOR_Y, y1 = FiringRangeWorld.CEILING_Y;
        flat(b, h, y0, FLOOR);
        flat(b, h, y1, WALL);
        for (int side = -1; side <= 1; side += 2) {
            float s = side * h;
            b.quad(new Vector3f(s, y0, -h), new Vector3f(s, y0, h), new Vector3f(s, y1, h), new Vector3f(s, y1, -h), WALL);
            b.quad(new Vector3f(-h, y0, s), new Vector3f(h, y0, s), new Vector3f(h, y1, s), new Vector3f(-h, y1, s), WALL);
        }
        for (int ring = 1; ring <= RINGS; ring++) {
            float radius = ring * RING_SPACING, inner = radius * (1 - LINE_WIDTH / 2), outer = radius * (1 + LINE_WIDTH / 2);
            for (int i = 0; i < LINE_SEGMENTS; i++) {
                b.quad(onFloor(i, outer), onFloor(i + 1, outer), onFloor(i + 1, inner), onFloor(i, inner), LINE);
            }
        }
        return new BattleTestMesh(b.finish(), 0);
    }

    private static void flat(BattleTestMesh.Builder b, float h, float y, float[] color) {
        b.quad(new Vector3f(-h, y, -h), new Vector3f(-h, y, h), new Vector3f(h, y, h), new Vector3f(h, y, -h), color);
    }

    private static Vector3f onFloor(int segment, float radius) {
        double angle = 2 * Math.PI * segment / LINE_SEGMENTS;
        return new Vector3f((float) Math.cos(angle) * radius, FiringRangeWorld.FLOOR_Y + LINE_LIFT,
            (float) Math.sin(angle) * radius);
    }
}
