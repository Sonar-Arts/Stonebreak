package com.stonebreak.mobs.entities;

import com.stonebreak.util.SimClock;
import static com.stonebreak.player.PlayerConstants.RUNE_MULTI_BOLT_SPREAD;

import com.stonebreak.mobs.entities.runes.RuneHold;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Plays a runic spell out in the world that simulates it (the server's, or the local one without a session): puts its
 * first step where it was cast, and each further step where the one before it ended, aimed where the caster then looks.
 * Of a volley only the lead bolt, the one on the caster's aim, carries the rest of the spell.
 */
public final class RuneSpellRunner {

    /**
     * Who cast it.
     *
     * @param playerId credited with its hits; -1 = nobody
     * @param view     where the caster looks from, and which way
     * @param hold     the caster's cast key
     */
    public record Caster(int playerId, LightOrb.Anchor view, RuneHold hold) {
    }

    /** How far from where a step starts its bolts appear, blocks (clear of the caster, or of a wall just hit). */
    private static final float MUZZLE = 0.5f;
    /** How far above the end of a bolt, and above the middle of an area, the next step's bolts start. */
    private static final double ABOVE_BOLT = 0.6, ABOVE_AREA = 1.2;

    private final World world;
    private final EntityManager entities;
    private final RuneCast cast;
    private final Caster caster;

    private RuneSpellRunner(World world, EntityManager entities, RuneCast cast, Caster caster) {
        this.world = world;
        this.entities = entities;
        this.cast = cast;
        this.caster = caster;
    }

    /**
     * Plays the spell from its first step, going off at {@code at} along {@code direction}. A held volley or stream
     * is cast again for each volley or sweep.
     */
    public static void cast(World world, EntityManager entities, RuneCast cast, Caster caster, Vector3dc at,
                            Vector3fc direction) {
        new RuneSpellRunner(world, entities, cast, caster).run(0, at, direction);
    }

    /** The key of a held stream was let go: the spell goes on with its second step, from the caster's eye. */
    public static void afterStream(World world, EntityManager entities, RuneCast cast, Caster caster) {
        Vector3d eye = new Vector3d();
        Vector3f look = new Vector3f();
        if (!caster.view().read(eye, look)) return;
        new RuneSpellRunner(world, entities, cast, caster).run(1, eye, look);
    }

    private void run(int index, Vector3dc at, Vector3fc direction) {
        if (index >= cast.plan().steps().size()) return;
        RuneEffect e = cast.plan().steps().get(index);
        SpellEnd next = (end, way) -> follow(index + 1, end, way);
        switch (e.form()) {
            case BOLT -> volley(e, at, direction, next);
            case RING -> ring(e, at, direction, next);
            case BURST, BLAST -> area(e, at, next);
            case STREAM -> RuneConeSweep.sweep(world, entities, caster.playerId(), RuneCone.of(e.element()),
                    e.elements(), at, direction, e.damage(), e.intModifier());
        }
    }

    /** The step after one that ended at {@code end} going {@code way} (null: an area). */
    private void follow(int index, Vector3d end, Vector3fc way) {
        if (index >= cast.plan().steps().size()) return;
        Vector3f look = new Vector3f();
        if (!caster.view().read(new Vector3d(), look)) {
            if (way == null) return; // the caster is gone: nothing aims the rest
            look.set(way);
        }
        if (cast.plan().steps().get(index).form().flies()) end.y += way == null ? ABOVE_AREA : ABOVE_BOLT;
        run(index, end, look);
    }

    /** Bolts side by side: the lead on the aim, the others a few degrees to its right and left in turn. */
    private void volley(RuneEffect e, Vector3dc at, Vector3fc aim, SpellEnd next) {
        Vector3f right = new Vector3f(aim).cross(0, 1, 0);
        if (right.lengthSquared() < 1e-6f) right.set(1, 0, 0); // straight up or down
        Vector3f up = right.normalize().cross(aim, new Vector3f()).normalize();
        for (int i = 0; i < e.bolts(); i++) {
            int aside = i % 2 == 1 ? (i + 1) / 2 : -(i / 2);
            Vector3f dir = new Vector3f(aim).normalize()
                    .rotateAxis((float) Math.toRadians(aside * RUNE_MULTI_BOLT_SPREAD), up.x, up.y, up.z);
            bolt(e, at, dir, i == 0 ? next : null);
        }
    }

    /** Bolts level with the ground in every direction, the lead toward the aim. */
    private void ring(RuneEffect e, Vector3dc at, Vector3fc aim, SpellEnd next) {
        Vector3f level = new Vector3f(aim.x(), 0f, aim.z());
        if (level.lengthSquared() < 1e-6f) level.set(1, 0, 0);
        level.normalize();
        for (int i = 0; i < e.bolts(); i++) {
            bolt(e, at, new Vector3f(level).rotateY((float) (2 * Math.PI * i / e.bolts())), i == 0 ? next : null);
        }
    }

    /** One bolt; {@code next} null for one that only flies beside the lead. */
    private void bolt(RuneEffect e, Vector3dc at, Vector3f dir, SpellEnd next) {
        RuneBolt bolt = new RuneBolt(world, new Vector3d(at).add(dir.x * MUZZLE, dir.y * MUZZLE, dir.z * MUZZLE), dir, e);
        bolt.setOwnerPlayerId(caster.playerId());
        if (next != null) bolt.onEnd(next);
        else bolt.followVolley();
        entities.addEntity(bolt);
    }

    private void area(RuneEffect e, Vector3dc at, SpellEnd next) {
        RuneZone zone = new RuneZone(world, at, e);
        zone.setOwnerPlayerId(caster.playerId());
        zone.setCastId(cast.id());
        zone.onEnd(next);
        if (e.held()) {
            int area = caster.hold().claimArea();
            zone.steerBy(new RuneZone.Steering() {
                @Override
                public boolean held() {
                    return caster.hold().holdsArea(area, cast.id(), SimClock.nanoTime());
                }

                @Override
                public boolean view(Vector3d eye, Vector3f look) {
                    return caster.view().read(eye, look);
                }
            });
        }
        entities.addEntity(zone);
    }
}
