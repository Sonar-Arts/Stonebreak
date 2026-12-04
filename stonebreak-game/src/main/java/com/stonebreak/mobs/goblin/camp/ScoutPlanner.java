package com.stonebreak.mobs.goblin.camp;

import com.stonebreak.blocks.BlockType;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;

import java.util.Collection;
import java.util.function.Predicate;

/**
 * Where a campless band goes when the ground round it holds nowhere to camp: on, to ground it has
 * not searched yet, rather than milling about and searching the same patch again. It walks
 * {@link #DISTANCE} out — far enough that the next search ({@link CampSiteFinder#RADIUS} round)
 * covers mostly new ground — along whichever of eight headings leads furthest from where it has
 * already looked, leaning uphill: hills and broken ground hold the caves and overhangs, flats and
 * hollows the fewest. Never out over water, into ground not loaded, or into another camp's land.
 * Pure planning over {@link CampTerrain}.
 */
public final class ScoutPlanner {

    /** How far a scouting band walks before it looks again. */
    public static final float DISTANCE = 40.0f;
    /** Headings tried. */
    static final int HEADINGS = 8;
    /** Novelty counts up to this far from the nearest place already searched; beyond, ground is just new. */
    static final float NOVELTY_CAP = 2.0f * CampSiteFinder.RADIUS;
    /** Score per block the heading climbs (or loses per block it drops), up to {@link #CLIMB_CAP}. */
    static final float UPHILL = 1.0f;
    static final int CLIMB_CAP = 12;

    private ScoutPlanner() {
    }

    /**
     * Where to scout to from {@code from}, or {@code null} when every heading leads over water, off
     * the loaded world or into another camp's land.
     *
     * @param searched where the band has already looked (search origins), most recent last
     * @param allowed  a final say on the goal — e.g. not inside another camp's territory
     * @param turn     a turn (radians) applied to all eight headings, so successive scouts do not
     *                 walk the same eight lines
     */
    public static Vector3d goal(CampTerrain terrain, Vector3dc from, Collection<? extends Vector3dc> searched,
                                Predicate<Vector3i> allowed, double turn) {
        Vector3d best = null;
        float bestScore = -Float.MAX_VALUE;
        for (int i = 0; i < HEADINGS; i++) {
            double angle = turn + i * (Math.PI * 2.0 / HEADINGS);
            int x = (int) Math.floor(from.x() + Math.cos(angle) * DISTANCE);
            int z = (int) Math.floor(from.z() + Math.sin(angle) * DISTANCE);
            int top = terrain.columnTop(x, z);
            if (top == CampTerrain.NO_COLUMN) {
                continue;
            }
            BlockType ground = terrain.block(x, top - 1, z);
            BlockType above = terrain.block(x, top, z);
            if (ground == null || above == null || ground == BlockType.WATER || above == BlockType.WATER) {
                continue; // a lake (or its bed under the water), or ground not loaded
            }
            Vector3i cell = new Vector3i(x, top, z);
            if (!allowed.test(cell)) {
                continue;
            }
            float novelty = NOVELTY_CAP;
            for (Vector3dc s : searched) {
                double dx = s.x() - (x + 0.5);
                double dz = s.z() - (z + 0.5);
                novelty = (float) Math.min(novelty, Math.sqrt(dx * dx + dz * dz));
            }
            int climb = Math.max(-CLIMB_CAP, Math.min(CLIMB_CAP, top - (int) Math.floor(from.y())));
            float score = novelty + UPHILL * climb;
            if (score > bestScore) {
                bestScore = score;
                best = new Vector3d(x + 0.5, top, z + 0.5);
            }
        }
        return best;
    }
}
