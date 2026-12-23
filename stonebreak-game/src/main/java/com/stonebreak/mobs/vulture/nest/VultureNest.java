package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.mobs.vulture.VultureChick;
import com.stonebreak.mobs.vulture.VultureHome;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;

/**
 * One loaded vulture nest and its birds. The nest owns them: they are not saved, only counted, and it
 * brings out the ones that live and are not in the world. {@link VultureNestRegistry} keeps it.
 */
public final class VultureNest implements VultureHome {

    private final World world;
    private final BlockPos centre;
    private final int brood;

    private boolean adultLives;
    private int chicksAlive;
    /** World tick its last bird died, or -1: none, or no clock was running. */
    private long lastLoss;
    private boolean destroyed;

    /** The birds in the world: never more than live. */
    private DireVulture adult;
    private final List<VultureChick> chicks = new ArrayList<>(NestTuning.MAX_BROOD);

    VultureNest(World world, NestRecord record) {
        this.world = world;
        this.centre = record.centre();
        this.brood = record.brood();
        this.adultLives = record.adult();
        this.chicksAlive = record.chicks();
        this.lastLoss = record.lastLoss();
        this.destroyed = record.destroyed();
    }

    NestRecord record() {
        return new NestRecord(centre, adultLives, chicksAlive, brood, lastLoss, destroyed);
    }

    /* ── As its birds see it ─────────────────────────────────── */

    @Override
    public Vector3d perch() {
        return new Vector3d(centre.x() + 0.5, centre.y() + NestTuning.FLOOR, centre.z() + 0.5);
    }

    @Override
    public boolean stands() {
        return !destroyed;
    }

    @Override
    public boolean contains(Vector3dc feet) {
        int x = (int) Math.floor(feet.x());
        int z = (int) Math.floor(feet.z());
        return !destroyed && feet.y() >= centre.y() && feet.y() < centre.y() + 3.0
                && Math.abs(x - centre.x()) <= 1 && Math.abs(z - centre.z()) <= 1
                && world.getBlockAt(x, centre.y(), z) == BlockType.VULTURE_NEST;
    }

    @Override
    public void birdDied(LivingEntity bird) {
        if (bird == adult) {
            adult = null;
            adultLives = false;
        } else if (chicks.remove(bird)) {
            chicksAlive--;
        } else {
            return; // no longer this nest's
        }
        lastLoss = world.worldTicks();
    }

    @Override
    public void chickHurt(int playerId) {
        if (adult != null && adult.isAlive()) {
            adult.avenge(playerId);
        }
    }

    /* ── As its registry runs it ─────────────────────────────── */

    /** Whether its middle block, which must be loaded, is still there. */
    boolean centreStands() {
        return world.getBlockAt(centre.x(), centre.y(), centre.z()) == BlockType.VULTURE_NEST;
    }

    /** The middle block is gone: the nest is no more, and what birds are out are on their own. */
    void destroy() {
        destroyed = true;
        adult = null;
        chicks.clear();
    }

    /**
     * Brings the dead back when they are due, and everyone alive but missing out into the world.
     * Only while the ground about is loaded.
     */
    void keepBirds(EntityManager entities) {
        // Gone without dying: it was over a cube that unloaded, or fell out of the world. It comes home.
        if (adult != null && !isOut(entities, adult)) {
            adult = null;
        }
        chicks.removeIf(chick -> !isOut(entities, chick));
        if (isShort()) {
            replaceLosses(world.worldTicks());
        }
        if (adultLives && adult == null) {
            adult = new DireVulture(world, perch());
            adult.setHome(this);
            entities.addEntity(adult);
        }
        for (int corner = 0; corner < 4 && chicks.size() < chicksAlive; corner++) {
            hatchAt(corner, entities);
        }
    }

    private static boolean isOut(EntityManager entities, Entity bird) {
        return bird.isAlive() && bird.getEntityHandle() != 0L && !entities.isLeaving(bird);
    }

    private boolean isShort() {
        return !adultLives || chicksAlive < brood;
    }

    private void replaceLosses(long now) {
        if (now < 0L) {
            return; // no clock yet
        }
        if (lastLoss < 0L || now < lastLoss) {
            lastLoss = now; // it died while no clock ran, or the clock was set back: counted from here
        } else if (now - lastLoss >= NestTuning.RESPAWN_TICKS && !isWatched()) {
            adultLives = true;
            chicksAlive = brood;
            lastLoss = -1L;
        }
    }

    private boolean isWatched() {
        PlayerLocator players = world.getPlayerLocator();
        Vector3d nearest = players != null ? players.nearestPlayer(perch(), new Vector3d()) : null;
        return nearest != null && nearest.distance(perch()) <= NestTuning.WATCHED_RADIUS;
    }

    /** Sets a chick in one of the four corners, facing out, unless one sits there or the block is gone. */
    private void hatchAt(int corner, EntityManager entities) {
        int sx = corner == 0 || corner == 3 ? 1 : -1;
        int sz = corner == 0 || corner == 2 ? 1 : -1;
        Vector3d seat = perch().add(sx * NestTuning.CHICK_SEAT, 0.0, sz * NestTuning.CHICK_SEAT);
        if (!contains(seat) || chicks.stream().anyMatch(c -> c.getPosition().distance(seat) < NestTuning.CHICK_SEAT)) {
            return;
        }
        VultureChick chick = new VultureChick(world, seat);
        chick.setHome(this);
        chick.setYaw((float) Math.toDegrees(Math.atan2(-sx, -sz))); // a body faces -Z at yaw 0
        entities.addEntity(chick);
        chicks.add(chick);
    }

    /** The nest leaves the world: its birds go with it, wherever they are, the adult letting go first. */
    void takeBirdsAway(EntityManager entities) {
        if (adult != null) {
            adult.openTalons();
            entities.removeEntity(adult);
            adult = null;
        }
        chicks.forEach(entities::removeEntity);
        chicks.clear();
    }

    /* ── As /nest tells it ───────────────────────────────────── */

    /** The middle one of its nine blocks. */
    public BlockPos centre() {
        return centre;
    }

    public boolean adultLives() {
        return adultLives;
    }

    /** The adult out in the world, or null. */
    public DireVulture adult() {
        return adult;
    }

    public int chicksAlive() {
        return chicksAlive;
    }

    /** How many chicks it has when whole. */
    public int brood() {
        return brood;
    }

    /** World ticks until its dead birds are due back, or -1 when none is dead. */
    public long ticksToRespawn() {
        long now = world.worldTicks();
        return !isShort() ? -1L
                : lastLoss < 0L ? NestTuning.RESPAWN_TICKS
                : Math.max(0L, lastLoss + NestTuning.RESPAWN_TICKS - now);
    }
}
