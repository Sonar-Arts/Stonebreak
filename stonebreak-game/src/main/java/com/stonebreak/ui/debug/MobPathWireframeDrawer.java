package com.stonebreak.ui.debug;

import com.openmason.engine.audio.emitters.SoundEmitter;
import com.openmason.engine.audio.emitters.SoundEmitterManager;
import com.openmason.engine.rendering.debug.DebugDraw;
import com.openmason.engine.rendering.debug.DebugStyle;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.ai.nav.AirPathAgent;
import com.openmason.engine.nav.NavPath;
import com.stonebreak.mobs.entities.ai.nav.PathAgent;
import com.stonebreak.mobs.goose.Goose;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.server.IntegratedServer;
import com.stonebreak.rendering.models.entities.EntityRenderer;
import java.util.List;
import org.joml.Vector3f;

/**
 * The F3 entity debug view, as debug shapes: every AI-driven mob's model as a
 * behaviour-coloured wireframe, plus the ground/air route it has planned
 * (remaining waypoints and a goal marker) and the sound emitters. Routes are
 * read from both the rendered and the authoritative entity managers so
 * server-simulated mobs are covered in single-player and hosted games.
 */
public final class MobPathWireframeDrawer {

    /** The route a mob still has to walk. */
    private static final DebugStyle PATH = DebugStyle.of(0.2f, 0.6f, 1.0f, 1.0f).width(2f);
    /** Where it is trying to get to. */
    private static final DebugStyle GOAL = DebugStyle.of(1.0f, 0.25f, 0.85f, 1.0f).width(2f);

    private static final DebugStyle EMITTER = DebugStyle.of(1.0f, 1.0f, 0.0f, 1.0f);
    /** Half the side of the triangle that marks a sound emitter. */
    private static final double EMITTER_SIZE = 0.5;

    /** Half-size of the cross drawn at a mob's destination. */
    private static final float GOAL_MARKER_SIZE = 0.4f;

    /**
     * How far a ground route is lifted off the surface for drawing.
     *
     * <p>A waypoint sits at exactly the height the mob's feet will rest — the top face of the block
     * it stands on. Drawn there, with the depth test on, the line is coplanar with that face and
     * z-fights it into invisibility, which is why ground routes never appeared while the geese's
     * mid-air ones did. Small enough that the line still reads as being on the ground.
     */
    private static final float ROUTE_GROUND_LIFT = 0.25f;

    /**
     * Adds the shapes of the mobs of type {@code only} (every mob, and the sound emitters, when null).
     *
     * <p>Each mob is outlined by the edges of its actual model mesh, seen through everything, so
     * the overlay tracks the animated model exactly, coloured by what it is currently doing.
     *
     * <p>The lines show the route each mob has <em>planned</em> — the waypoints still ahead of it,
     * and a marker at its destination. That is the useful view: it says where a mob has decided to
     * go and how it intends to get there, so a mob pressed against a wall is immediately either a
     * routing bug (no path, or a path through the wall) or a steering one (a sensible path it is
     * failing to walk).
     */
    public void draw(DebugDraw debug, EntityRenderer models, com.stonebreak.mobs.entities.EntityType only) {
        EntityManager rendered = Game.getEntityManager();
        if (rendered == null) {
            return;
        }

        // Wireframes go on the mobs actually on screen — the client's shadows.
        List<LivingEntity> renderedMobs = aiMobsOf(rendered, only);
        for (LivingEntity mob : renderedMobs) {
            models.wireframe(debug, mob, styleForState(mob));
        }

        // Planned routes. Every AI-driven mob gets the same treatment, so
        // there is no per-mob code here and a future mob appears automatically.
        //
        // Both managers are drawn, rather than picking one. A mob's AI runs in exactly one of them
        // and contributes nothing from the other — a network shadow's route is permanently empty
        // because its AI is never ticked — so the union costs an empty pass and cannot silently
        // drop a source. Picking one would: replicated mobs navigate server-side, while
        // owner-local entities (the types that do not replicate) navigate here.
        drawRoutesOf(debug, renderedMobs);
        EntityManager authoritative = authoritativeEntitySource();
        if (authoritative != null && authoritative != rendered) {
            drawRoutesOf(debug, aiMobsOf(authoritative, only));
        }
        if (only == null) {
            drawSoundEmitters(debug);
        }
    }

    /** An upright triangle at each sound emitter that shows itself, turned to the player. */
    private static void drawSoundEmitters(DebugDraw debug) {
        SoundEmitterManager emitters = Game.getSoundEmitterManager();
        if (emitters == null || Game.getPlayer() == null) {
            return;
        }
        org.joml.Vector3d player = Game.getPlayer().getPosition();
        for (SoundEmitter emitter : emitters.getDebugVisibleEmitters()) {
            Vector3f at = emitter.getPosition();
            double yaw = Math.atan2(player.x - at.x, player.z - at.z);
            double sideX = Math.cos(yaw) * EMITTER_SIZE, sideZ = -Math.sin(yaw) * EMITTER_SIZE;
            debug.path(new double[] {
                    at.x - sideX, at.y, at.z - sideZ,
                    at.x + sideX, at.y, at.z + sideZ,
                    at.x, at.y + EMITTER_SIZE * Math.sqrt(3), at.z}, true, EMITTER);
        }
    }

    /** The AI-driven living mobs of one manager. */
    private static List<LivingEntity> aiMobsOf(EntityManager manager, com.stonebreak.mobs.entities.EntityType only) {
        List<LivingEntity> mobs = new java.util.ArrayList<>();
        for (Entity entity : manager.getAllEntities()) {
            if (entity.isAlive() && entity instanceof LivingEntity mob && mob.getAI() != null
                    && (only == null || entity.getType() == only)) {
                mobs.add(mob);
            }
        }
        return mobs;
    }

    private static void drawRoutesOf(DebugDraw debug, List<LivingEntity> mobs) {
        for (LivingEntity mob : mobs) {
            drawPlannedRoute(debug, mob);
            // A flying goose routes through the air domain instead, which the ground agent knows
            // nothing about — draw that too, or an airborne flock looks unnavigated.
            if (mob instanceof Goose goose && goose.flight().isAirborne()) {
                drawAirRoute(debug, goose.flight().route(), goose.getPosition());
            }
        }
    }

    /**
     * The authoritative server's entity manager, or {@code null} when this JVM has none.
     *
     * <p>Replicated mobs are simulated on the authoritative server world; what a client renders are
     * interpolated network shadows. A shadow is a real {@code Cow} or {@code Goose} and so builds a
     * {@code MobAI} in its constructor — which is why every {@code getAI() != null} guard passes —
     * but {@code EntityManager.update} skips AI for shadows, so its route is permanently empty and
     * its goose never leaves the ground. The state-coloured wireframes do work on shadows, because
     * behaviour state arrives over the wire; only the routes are missing.
     *
     * <p>Single-player and hosting clients run that server in this same JVM, so the real mobs are
     * reachable. A remote client has no access to them and honestly draws no routes for replicated
     * mobs; that is the same gap the server-side footstep sounds have.
     *
     * <p>The entity list is a {@code CopyOnWriteArrayList} handed out as a copy, so iterating it
     * off the server tick is safe. The per-agent fields read from it are not synchronised — a
     * marker may lag a frame or land between two updates, which for a debug overlay is the right
     * trade against putting a lock in the navigation hot path.
     */
    static EntityManager authoritativeEntitySource() {
        if (!MultiplayerSession.hasIntegratedServer()) {
            return null;
        }
        IntegratedServer server = MultiplayerSession.getServer();
        return server == null ? null : server.worldContext().entityManager();
    }

    /**
     * Draws a flying mob's air route the same way, so a leader steering round a peak shows the
     * corridor it chose and the wingmen following it can be read against that line.
     */
    private static void drawAirRoute(DebugDraw debug, AirPathAgent route, org.joml.Vector3dc mobPosition) {
        // Route points are FRAME positions: the agent's frame origin is added back in double.
        drawRoute(debug, route.path(), route.cursor(), route.originX(), route.originY(), route.originZ(),
                mobPosition.x(), mobPosition.y(), mobPosition.z());

        if (route.hasGoal()) {
            org.joml.Vector3d goal = route.goal(new org.joml.Vector3d());
            debug.line(goal.x, goal.y - GOAL_MARKER_SIZE, goal.z, goal.x, goal.y + GOAL_MARKER_SIZE, goal.z, GOAL);
        }
    }

    private static void drawPlannedRoute(DebugDraw debug, LivingEntity mob) {
        PathAgent nav = mob.getAI().nav();
        org.joml.Vector3d position = mob.getPosition();
        // Start at the mob's feet — where its route is measured from — rather than its origin,
        // which sits a leg-length higher and made the first leg dive into the ground.
        drawRoute(debug, nav.path(), nav.cursor(), nav.originX(), nav.originY() + ROUTE_GROUND_LIFT, nav.originZ(),
                position.x, position.y - mob.getLegHeight() + ROUTE_GROUND_LIFT, position.z);

        if (nav.hasGoal()) {
            org.joml.Vector3d goal = nav.goal(new org.joml.Vector3d());
            double y = goal.y + ROUTE_GROUND_LIFT;
            debug.line(goal.x - GOAL_MARKER_SIZE, y, goal.z, goal.x + GOAL_MARKER_SIZE, y, goal.z, GOAL);
            debug.line(goal.x, y, goal.z - GOAL_MARKER_SIZE, goal.x, y, goal.z + GOAL_MARKER_SIZE, GOAL);
        }
    }

    /** From where the mob is through the route's points still ahead of it, which are relative to an origin. */
    private static void drawRoute(DebugDraw debug, NavPath path, int cursor, double originX, double originY,
                                  double originZ, double startX, double startY, double startZ) {
        if (path.isEmpty()) {
            return;
        }
        int ahead = Math.max(0, path.size() - cursor);
        double[] points = new double[(ahead + 1) * 3];
        points[0] = startX;
        points[1] = startY;
        points[2] = startZ;
        for (int i = 0; i < ahead; i++) {
            points[i * 3 + 3] = path.x(cursor + i) + originX;
            points[i * 3 + 4] = path.y(cursor + i) + originY;
            points[i * 3 + 5] = path.z(cursor + i) + originZ;
        }
        debug.path(points, false, PATH);
    }

    /**
     * Picks the wireframe colour for what a mob is currently doing, so the overlay doubles as an
     * at-a-glance behaviour readout. One palette for every mob.
     */
    private static DebugStyle styleForState(LivingEntity mob) {
        MobBehaviorState state = mob.getAI() != null
                ? mob.getAI().getCurrentState() : MobBehaviorState.IDLE;
        DebugStyle color = switch (state) {
            case IDLE, SLEEPING      -> DebugStyle.of(0.25f, 0.85f, 1.0f, 1.0f); // cyan
            case WANDERING           -> DebugStyle.of(0.30f, 1.0f, 0.35f, 1.0f); // green
            case GRAZING, WING_FLAP  -> DebugStyle.of(1.0f, 0.80f, 0.20f, 1.0f); // amber
            case SWIMMING            -> DebugStyle.of(0.20f, 0.55f, 1.0f, 1.0f); // blue
            case FLYING, GLIDING     -> DebugStyle.of(1.0f, 0.45f, 0.15f, 1.0f); // orange
            case STAB, SMASH, DRAW_BOW, RELEASE_BOW, WOOSH, CAST, SCRATCH,
                 SWOOP, CARRY, PECK
                                     -> DebugStyle.of(1.0f, 0.20f, 0.20f, 1.0f); // red: attacking
            case PEEK, JERK_BACK, DISSOLVE, THREAT
                                     -> DebugStyle.of(0.75f, 0.40f, 1.0f, 1.0f); // violet: a scare
        };
        return color.seenThrough();
    }
}
