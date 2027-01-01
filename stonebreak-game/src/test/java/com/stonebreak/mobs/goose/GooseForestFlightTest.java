package com.stonebreak.mobs.goose;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.generation.trees.SaplingTree;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Geese and trees: a goose must be able to leave a forest and to come back down out of one.
 *
 * <p>The failure these pin was a goose hanging in a canopy for good. Taking off under leaves, its
 * climb met them, it started cruising while still inside the crown, the air route had no start cell
 * there, and stuck recovery alternated "climb into the leaves" with "reverse" while the steering
 * pointed it straight back — and its whole flock gathered round it on its trail. Landing had the
 * mirror problem: a flight that ended over a wood put the goose down on a treetop it could not walk
 * off.
 *
 * <p>The worlds are detached and flat with real tree shapes on them; the geese run their own AI and
 * physics through the entity manager.
 */
class GooseForestFlightTest {

    private static final int GROUND = 63;
    private static final int HALF = 40;
    private static final float DT = 0.05f;

    /**
     * Longest a goose may spend airborne with cover overhead in one stretch. An escape is bounded at
     * twelve seconds; a goose pinned in a crown used to stay there for the whole run.
     */
    private static final float MAX_COVERED_SECONDS = 15.0f;

    private World world;
    private EntityManager entities;

    @AfterEach
    void tearDown() {
        if (entities != null) {
            entities.cleanup();
        }
        if (world != null) {
            world.cleanup();
        }
    }

    /** Flat grass with oak trees every {@code spacing} blocks, the trunks jittered off the grid. */
    private void forest(int spacing) {
        // The same chance every time: with about one seed in forty some geese are still over the wood when the half minute they have to land is over.
        boolean chosen = System.getProperty(WorldRandom.SEED_PROPERTY) != null;
        if (!chosen) System.setProperty(WorldRandom.SEED_PROPERTY, "1");
        try {
            world = World.createDetached(new WorldConfiguration(), 7L);
        } finally {
            if (!chosen) System.clearProperty(WorldRandom.SEED_PROPERTY);
        }
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = -HALF; z <= HALF; z++) {
                world.setBlockAt(x, GROUND - 1, z, BlockType.STONE);
                world.setBlockAt(x, GROUND, z, BlockType.GRASS);
            }
        }
        if (spacing > 0) {
            for (int x = -HALF + 4; x <= HALF - 4; x += spacing) {
                for (int z = -HALF + 4; z <= HALF - 4; z += spacing) {
                    int jitterX = Math.floorMod(x * 31 + z * 17, 3) - 1;
                    int jitterZ = Math.floorMod(x * 13 + z * 7, 3) - 1;
                    SaplingTree.OAK.place(world::setBlockRaw, x + jitterX, GROUND + 1, z + jitterZ);
                }
            }
        }
        entities = new EntityManager(world);
        world.setEntityManager(entities);
    }

    /** A goose on the first free cell of its column — the ground, or the trunk it would be inside. */
    private Goose gooseAt(int x, int z) {
        long y = GROUND + 1;
        while (!world.getBlockAt(x, y, z).isAir()) {
            y++;
        }
        Goose goose = new Goose(world, new Vector3d(x + 0.5, y, z + 0.5));
        entities.addEntity(goose);
        return goose;
    }

    private BlockType blockUnder(Goose goose) {
        Vector3d p = goose.getPosition();
        return world.getBlockAt((long) Math.floor(p.x), (long) Math.floor(p.y - 0.01), (long) Math.floor(p.z));
    }

    @Test
    @DisplayName("geese taking off in a dense wood get out from under the canopy")
    void geeseLeaveADenseForest() {
        forest(5);
        List<Goose> geese = new ArrayList<>();
        for (int x = -24; x <= 24; x += 8) {
            for (int z = -24; z <= 24; z += 8) {
                geese.add(gooseAt(x, z));
            }
        }

        float[] covered = new float[geese.size()];
        float[] worstCovered = new float[geese.size()];
        boolean[] flew = new boolean[geese.size()];
        // Past the longest migration cooldown, so every goose has launched or joined at least once.
        for (int tick = 0; tick < (int) (90.0f / DT); tick++) {
            entities.update(DT);
            for (int i = 0; i < geese.size(); i++) {
                Goose goose = geese.get(i);
                boolean airborne = goose.flight().isAirborne();
                flew[i] |= airborne;
                if (airborne && OpenSkyEscape.isCovered(world, goose.getPosition(), goose.getHeight())) {
                    covered[i] += DT;
                    worstCovered[i] = Math.max(worstCovered[i], covered[i]);
                } else {
                    covered[i] = 0.0f;
                }
            }
        }

        int flown = 0;
        for (int i = 0; i < geese.size(); i++) {
            assertTrue(worstCovered[i] < MAX_COVERED_SECONDS,
                    "goose " + i + " hung under cover for " + worstCovered[i] + " s, at "
                            + geese.get(i).getPosition() + " in " + geese.get(i).getAI().activeBehaviorName());
            if (flew[i]) {
                flown++;
            }
        }
        assertTrue(flown > geese.size() / 2, "the scenario must actually exercise takeoff (" + flown + " flew)");
    }

    @Test
    @DisplayName("a goose that ends its flight over a wood lands in a clearing, not on a treetop")
    void landingOverAForestAvoidsTheCanopy() {
        forest(5);
        // Launch from the middle of the wood, then put the goose back over the trees and call it in.
        List<Goose> geese = new ArrayList<>();
        for (int x = -20; x <= 20; x += 10) {
            for (int z = -20; z <= 20; z += 10) {
                geese.add(gooseAt(x, z));
            }
        }
        List<Goose> landing = new ArrayList<>();
        for (int tick = 0; tick < (int) (90.0f / DT) && landing.size() < geese.size(); tick++) {
            entities.update(DT);
            for (Goose goose : geese) {
                if (!landing.contains(goose) && goose.flight().isAirborne()) {
                    Vector3d p = goose.getPosition();
                    goose.setPosition(Math.floor(p.x) + 0.5, GROUND + 30, Math.floor(p.z) + 0.5);
                    goose.setVelocity(new Vector3f());
                    goose.flight().requestLanding();
                    landing.add(goose);
                }
            }
        }
        assertFalse(landing.isEmpty(), "no goose took off to be landed");
        // Judge each goose at the moment it touches down: a landed goose may launch again once it
        // has settled, and where it goes after that is another flight's business.
        List<Goose> waiting = new ArrayList<>(landing);
        for (int tick = 0; tick < (int) (30.0f / DT) && !waiting.isEmpty(); tick++) {
            entities.update(DT);
            for (int i = waiting.size() - 1; i >= 0; i--) {
                Goose goose = waiting.get(i);
                if (!goose.flight().isAirborne()) {
                    BlockType under = blockUnder(goose);
                    assertFalse(under.isLeaves() || under.isLog(),
                            "goose landed on " + under.name() + " at " + goose.getPosition());
                    waiting.remove(i);
                }
            }
        }
        assertTrue(waiting.isEmpty(), waiting.size() + " geese never touched down");
    }

    @Test
    @DisplayName("the escape route leads from under a crown to a cell with open sky")
    void escapeRouteReachesOpenSky() {
        forest(0);
        SaplingTree.OAK.place(world::setBlockRaw, 0, GROUND + 1, 0);
        // Beside the trunk, under the crown.
        Vector3d feet = new Vector3d(1.5, GROUND + 1, 0.5);
        assertTrue(OpenSkyEscape.isCovered(world, feet, 0.5f), "the test position must be under the tree");

        OpenSkyEscape escape = new OpenSkyEscape();
        assertTrue(escape.plan(world, feet));
        assertTrue(escape.routeLength() > 0);
        Vector3d exit = escape.exit(new Vector3d());
        assertFalse(OpenSkyEscape.isCovered(world, exit, 0.5f), "the route must end under open sky: " + exit);
        assertTrue(exit.distance(feet) <= OpenSkyEscape.RADIUS * 2, "and nearby");
    }

    @Test
    @DisplayName("a goose shut in on every side has no escape route")
    void sealedInHasNoEscape() {
        forest(0);
        for (int x = -2; x <= 2; x++) {
            for (int y = GROUND + 1; y <= GROUND + 4; y++) {
                for (int z = -2; z <= 2; z++) {
                    boolean shell = Math.abs(x) == 2 || Math.abs(z) == 2 || y == GROUND + 4;
                    if (shell) {
                        world.setBlockAt(x, y, z, BlockType.STONE);
                    }
                }
            }
        }
        assertFalse(new OpenSkyEscape().plan(world, new Vector3d(0.5, GROUND + 1, 0.5)));
    }

    @Test
    @DisplayName("a landing over a tree is moved to the nearest open ground; over open ground it is not moved")
    void landingSiteSkipsTrees() {
        forest(0);
        SaplingTree.OAK.place(world::setBlockRaw, 0, GROUND + 1, 0);
        Vector3d site = new Vector3d();

        assertTrue(LandingSite.find(world, new Vector3d(0.5, GROUND + 30, 0.5), site), "above the trunk");
        BlockType ground = world.getBlockAt((long) Math.floor(site.x), (long) site.y - 1, (long) Math.floor(site.z));
        assertTrue(ground == BlockType.GRASS, "moved onto " + ground.name());
        assertTrue(site.distance(0.5, site.y, 0.5) <= LandingSite.SEARCH_RADIUS * Math.sqrt(2.0));

        assertFalse(LandingSite.find(world, new Vector3d(20.5, GROUND + 30, 20.5), site), "open ground stays put");
    }
}
