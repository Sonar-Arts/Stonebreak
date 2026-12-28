package com.stonebreak.ui.debug;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.AwarenessController;
import com.stonebreak.mobs.entities.ai.perception.Loudness;
import com.stonebreak.mobs.entities.ai.perception.PerceptionProfile;
import com.stonebreak.mobs.entities.ai.perception.PerceptionSnapshot;
import com.stonebreak.player.Player;
import com.openmason.engine.rendering.debug.DebugDraw;
import com.openmason.engine.rendering.debug.DebugStyle;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The F3 stealth-perception view (#321), which tuning a mob's {@link PerceptionProfile} depends on:
 * each aware mob's vision cone (out to its darkness-adjusted range) and hearing rings drawn in
 * the world — how far a sprint, a walk and a stealthed step carry to its ears — coloured by
 * awareness state, and a "Perception" section on the debug card listing the nearest mobs' state,
 * meter, live rate, alertness multiplier and what fed the rate.
 *
 * <p>Perception runs on the authoritative server mob, so the numbers come from that manager in
 * single-player and hosted games; a remote client has none and shows only the replicated state.
 */
public final class PerceptionDebug {

    /** Mobs further than this from the player are left off the card. */
    private static final float CARD_RADIUS = 32f;
    private static final int CARD_ROWS = 5;
    private static final int ARC_SEGMENTS = 16;
    private static final Vector3f UP = new Vector3f(0, 1, 0);

    /** Adds every aware mob's cone and hearing circles. */
    public void draw(DebugDraw debug) {
        for (LivingEntity mob : awareMobs()) {
            AwarenessController awareness = mob.getAwareness();
            DebugStyle style = styleFor(awareness.getState());
            drawCone(debug, mob, awareness, style);
            drawHearing(debug, mob, awareness.profile(), style);
        }
    }

    /** Adds a row per nearest aware mob (its awareness state and meter) to {@code panel}; nothing when none are near. */
    public static void appendRows(DebugCard panel) {
        Player player = Game.getPlayer();
        if (player == null) {
            return;
        }
        Vector3d at = player.getPosition();
        List<LivingEntity> near = new ArrayList<>();
        for (LivingEntity mob : awareMobs()) {
            if (mob.getPosition().distance(at) <= CARD_RADIUS) {
                near.add(mob);
            }
        }
        if (near.isEmpty()) {
            return;
        }
        near.sort(Comparator.comparingDouble(m -> m.getPosition().distanceSquared(at)));
        for (LivingEntity mob : near.subList(0, Math.min(CARD_ROWS, near.size()))) {
            AwarenessController awareness = mob.getAwareness();
            PerceptionSnapshot s = awareness.snapshot();
            String memory = s.memory() > 0f ? String.format(" mem %.1fs", s.memory()) : "";
            panel.row(mob.getType().name() + " #" + mob.getNetworkId(), String.format(
                    "%s %.0f/%.0f %+.0f/s x%.1f (vis %.0f hear %.0f) light %.2f%s",
                    awareness.getState(), s.meter(), awareness.profile().alarmThreshold(), s.rate(),
                    awareness.profile().alertness().of(awareness.getState()),
                    s.vision(), s.hearing(), s.light(), memory));
        }
    }

    /**
     * The living mobs that track awareness, from the authoritative manager when this JVM has one
     * (where perception actually runs), else the rendered one.
     */
    private static List<LivingEntity> awareMobs() {
        EntityManager source = MobPathWireframeDrawer.authoritativeEntitySource();
        if (source == null) {
            source = Game.getEntityManager();
        }
        List<LivingEntity> mobs = new ArrayList<>();
        if (source == null) {
            return mobs;
        }
        for (Entity entity : source.getAllEntities()) {
            if (entity.isAlive() && entity instanceof LivingEntity mob && mob.getAwareness() != null) {
                mobs.add(mob);
            }
        }
        return mobs;
    }

    /** The forward cone at full strength, its side bands, and the arc at the vision range. */
    private static void drawCone(DebugDraw debug, LivingEntity mob, AwarenessController awareness, DebugStyle style) {
        PerceptionProfile profile = awareness.profile();
        float range = awareness.snapshot().effRange() > 0f ? awareness.snapshot().effRange() : profile.visionRange();
        Vector3d eye = new Vector3d(mob.getPosition()).add(0, mob.getType().getHeight() * 0.9f, 0);
        Vector3f forward = mob.getForwardDirection();
        double yaw = Math.atan2(forward.z, forward.x);
        double half = Math.toRadians(profile.fovDeg() * 0.5);

        double[] cone = new double[(ARC_SEGMENTS + 2) * 3];
        put(cone, 0, eye, 0, 0);
        for (int i = 0; i <= ARC_SEGMENTS; i++) {
            put(cone, i + 1, eye, yaw - half + 2 * half * i / ARC_SEGMENTS, range);
        }
        debug.path(cone, true, style);

        if (profile.sideVisionFactor() > 0f) {
            double side = Math.toRadians(PerceptionProfile.SIDE_LIMIT_DEG), reach = range * profile.sideVisionFactor();
            double[] band = new double[9];
            put(band, 0, eye, yaw - side, reach);
            put(band, 1, eye, 0, 0);
            put(band, 2, eye, yaw + side, reach);
            debug.path(band, false, style.alpha(0.35f));
        }
    }

    /** One ring per movement loudness, fainter as the step gets quieter (unstealthed walk, then a base-stealth step). */
    private static void drawHearing(DebugDraw debug, LivingEntity mob, PerceptionProfile profile, DebugStyle style) {
        float[] loudness = {Loudness.SPRINT, Loudness.WALK, Loudness.STEALTH};
        float[] alpha = {0.45f, 0.3f, 0.2f};
        Vector3d at = mob.getPosition();
        for (int i = 0; i < loudness.length; i++) {
            debug.circle(at.x, at.y + 0.1, at.z, UP, Loudness.audibleRadius(loudness[i], profile.hearingRange()),
                    style.alpha(alpha[i]));
        }
    }

    /** Point {@code index} of {@code points}: {@code distance} from {@code origin} at {@code angle}. */
    private static void put(double[] points, int index, Vector3d origin, double angle, double distance) {
        points[index * 3] = origin.x + Math.cos(angle) * distance;
        points[index * 3 + 1] = origin.y;
        points[index * 3 + 2] = origin.z + Math.sin(angle) * distance;
    }

    private static DebugStyle styleFor(AwarenessController.AwarenessState state) {
        DebugStyle color = switch (state) {
            case UNAWARE    -> DebugStyle.of(0.30f, 1.0f, 0.35f, 1.0f); // green
            case SUSPICIOUS -> DebugStyle.of(0.95f, 0.82f, 0.29f, 1.0f); // amber, as the "?"
            case ALERTED    -> DebugStyle.of(0.88f, 0.28f, 0.24f, 1.0f); // red, as the "!"
            case SEARCHING  -> DebugStyle.of(0.70f, 0.70f, 0.70f, 1.0f); // grey
        };
        return color.width(2f);
    }
}
