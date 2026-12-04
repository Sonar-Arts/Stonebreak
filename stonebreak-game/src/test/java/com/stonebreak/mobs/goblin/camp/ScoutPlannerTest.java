package com.stonebreak.mobs.goblin.camp;

import com.stonebreak.blocks.BlockType;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where a campless band that found nowhere walks on to: fresh ground, uphill, never over water. */
class ScoutPlannerTest {

    private static final int TOP = FakeTerrain.GROUND_TOP;
    private static final Vector3d HERE = new Vector3d(0.5, TOP + 1, 0.5);

    @Test
    void itWalksAwayFromGroundAlreadySearched() {
        FakeTerrain t = new FakeTerrain();
        List<Vector3d> searched = List.of(new Vector3d(0, TOP + 1, 0), new Vector3d(30, TOP + 1, 0),
                new Vector3d(0, TOP + 1, 30), new Vector3d(0, TOP + 1, -30));
        Vector3d goal = ScoutPlanner.goal(t, HERE, searched, c -> true, 0.0);
        assertNotNull(goal);
        assertTrue(goal.x < -30, "west is the only way to fresh ground: " + goal);
        assertEquals(ScoutPlanner.DISTANCE, goal.distance(HERE.x, goal.y, HERE.z), 1.5);
    }

    @Test
    void itLeansUphill() {
        FakeTerrain t = new FakeTerrain();
        t.fill(-8, TOP + 1, 30, 8, TOP + 8, 50, BlockType.STONE); // a hill to the south (+z)
        Vector3d goal = ScoutPlanner.goal(t, HERE, List.of(HERE), c -> true, 0.0);
        assertNotNull(goal);
        assertTrue(goal.z > 30 && goal.y > TOP + 1, "up the hill: " + goal);
    }

    @Test
    void itNeverHeadsOutOverWater() {
        FakeTerrain t = new FakeTerrain();
        t.fill(-FakeTerrain.SIZE, TOP, -FakeTerrain.SIZE, FakeTerrain.SIZE, TOP, FakeTerrain.SIZE, BlockType.WATER);
        t.fill(-50, TOP, -4, -30, TOP, 4, BlockType.STONE); // one spit of land, to the west
        t.fill(-4, TOP, -4, 4, TOP, 4, BlockType.STONE);
        Vector3d goal = ScoutPlanner.goal(t, HERE, List.of(HERE), c -> true, 0.0);
        assertNotNull(goal);
        assertTrue(goal.x < -30, "the only dry heading: " + goal);
    }

    @Test
    void itKeepsOutOfOtherCampsLand() {
        FakeTerrain t = new FakeTerrain();
        Vector3d goal = ScoutPlanner.goal(t, HERE, List.of(HERE), c -> c.x < 0, 0.0);
        assertNotNull(goal);
        assertTrue(goal.x < 0, "east is another camp's: " + goal);
        assertNull(ScoutPlanner.goal(t, HERE, List.of(HERE), c -> false, 0.0), "nowhere it may go");
    }
}
