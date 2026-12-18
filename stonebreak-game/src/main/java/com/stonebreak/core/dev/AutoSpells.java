package com.stonebreak.core.dev;

import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.mobs.entities.RuneSpellRunner;
import com.stonebreak.mobs.entities.runes.RuneHold;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellStep;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.nio.file.Path;
import java.util.List;

/**
 * {@code -Dstonebreak.autospells=<delay s>:<out dir>}: a rune spell showcase for screenshots. After {@code delay}
 * seconds in the world, casts a fixed list of spellings one after another on the INTEGRATED SERVER (compiled by
 * {@link RuneCast}, played out like a real one, so the client shadows play their FX exactly as in play),
 * aimed at the ground ahead of the camera, and writes PNGs at set moments of each. Quits when done. Pair with
 * {@code stonebreak.autoview} to pin the camera. Needs a singleplayer/host session. Inert unless set.
 */
public final class AutoSpells {

    /**
     * One spelling, and when (seconds after it) to shoot. A held one is held for {@code held} seconds, steered to the
     * right of where it was cast.
     */
    private record Scene(String name, SpellPattern pattern, float held, float[] shots, float length) {
    }

    private static final List<Scene> SCENES = List.of(
            new Scene("fire_projectile", SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE),
                    0f, new float[]{0.12f, 0.4f}, 2.0f),
            new Scene("fire_projectile_x3",
                    SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE, RuneType.PROJECTILE, RuneType.PROJECTILE),
                    0f, new float[]{0.12f, 0.25f}, 2.0f),
            new Scene("fire_projectile_radius_duration",
                    SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE, RuneType.RADIUS, RuneType.DURATION),
                    0f, new float[]{0.45f, 1.8f}, 4.0f),
            new Scene("water_radius_projectile_ring",
                    SpellPattern.of(RuneType.WATER, RuneType.RADIUS, RuneType.PROJECTILE),
                    0f, new float[]{0.1f, 0.25f, 0.5f}, 2.0f),
            new Scene("fire_electricity_projectile_fused",
                    SpellPattern.of(RuneType.FIRE, RuneType.ELECTRICITY, RuneType.PROJECTILE),
                    0f, new float[]{0.12f, 0.4f}, 2.0f),
            new Scene("fire_duration_projectile_held",
                    SpellPattern.of(RuneType.FIRE, RuneType.DURATION, RuneType.PROJECTILE),
                    2.5f, new float[]{0.6f, 1.6f, 3.2f}, 4.0f),
            new Scene("fire_projectile_electricity_duration_radius",
                    SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE, RuneType.ELECTRICITY, RuneType.DURATION,
                            RuneType.RADIUS),
                    4f, new float[]{0.2f, 0.8f, 2.4f, 3.8f, 5.0f}, 5.5f));

    /** Ground target distance ahead of the camera, and where the bolts start (left of the view, at eye height). */
    private static final double TARGET_AHEAD = 8.0;
    private static final double BOLT_SIDE = 6.0;
    /** How far to the right of the target held areas are steered, blocks. */
    private static final double STEER_SIDE = 6.0;

    private static long startNanos = -1;
    private static int scene;
    private static long sceneStartNanos;
    private static int shotsTaken;
    private static boolean cast;
    private static boolean done;

    private AutoSpells() {
    }

    /** Call before the buffer swap each frame; true once the showcase has finished (close the game). */
    public static boolean tick(int width, int height) {
        String spec = System.getProperty("stonebreak.autospells");
        if (done || spec == null || spec.isBlank() || Game.getInstance().getState() != GameState.PLAYING) {
            return done;
        }
        var player = Game.getPlayer();
        var server = MultiplayerSession.getServer();
        if (player == null || server == null) return false;
        String[] p = spec.split(":", 2);
        String dir = p.length > 1 ? p[1] : "autospells";
        long now = System.nanoTime();
        if (startNanos < 0) {
            startNanos = now + (long) (Double.parseDouble(p[0]) * 1e9);
            sceneStartNanos = startNanos;
        }
        if (now < startNanos) return false;
        Scene s = SCENES.get(scene);
        if (!cast) {
            cast = true;
            castScene(s, player, server);
            System.out.println("[autospells] cast " + s.name() + " = " + s.pattern().displayName());
        }
        server.executeOnTick(AutoSpells::drive);
        double t = (now - sceneStartNanos) / 1e9;
        if (shotsTaken < s.shots().length && t >= s.shots()[shotsTaken]) {
            String file = Path.of(dir, String.format("%d_%s_%.2fs.png", scene + 1, s.name(), s.shots()[shotsTaken]))
                    .toString();
            if (DevScreenshot.capture(file, width, height)) {
                System.out.println("[autospells] wrote " + file);
            }
            com.stonebreak.fx.FxRuntime rt = com.stonebreak.fx.Fx.installed();
            if (rt != null) {
                System.out.printf("[autospells] live=%d instances=%d%n", rt.liveParticles(), rt.instanceCount());
            }
            for (var e : Game.getEntityManager().getAllEntities()) {
                if (e instanceof com.stonebreak.mobs.entities.RuneZone zone && zone.isAlive()) {
                    System.out.printf("[autospells] %s area at %.2f %.2f %.2f held=%b%n", zone.getElements(),
                            zone.getPosition().x, zone.getPosition().y, zone.getPosition().z, zone.isHeld());
                }
            }
            shotsTaken++;
        }
        if (t >= s.length()) {
            scene++;
            shotsTaken = 0;
            cast = false;
            sceneStartNanos = now;
            if (scene >= Math.min(SCENES.size(), Integer.getInteger("stonebreak.autospells.scenes", SCENES.size()))) {
                done = true;
                System.out.println("[autospells] done");
            }
        }
        return done;
    }

    private static void castScene(Scene s, com.stonebreak.player.Player player,
                                  com.stonebreak.network.server.IntegratedServer server) {
        RuneCast spell = RuneCast.of(scene + 1, s.pattern(), SpellCast.BASE, 5);
        Vector3d eye = new Vector3d(player.getCamera().getPosition());
        Vector3f front = new Vector3f(player.getCamera().getFront().x, 0, player.getCamera().getFront().z).normalize();
        Vector3f right = new Vector3f(-front.z, 0, front.x);
        var world = Game.getWorld();
        double tx = eye.x + front.x * TARGET_AHEAD, tz = eye.z + front.z * TARGET_AHEAD;
        double ty = world != null ? world.topY((int) Math.floor(tx), (int) Math.floor(tz)) : eye.y - 1.6;
        Vector3d target = new Vector3d(tx, ty + 0.05, tz);
        // From the left of the view at eye height, down onto the ground target; an area lies on the target.
        boolean bolts = spell.plan().first().form() == SpellStep.Form.BOLT;
        Vector3d from = bolts ? new Vector3d(eye.x - right.x * BOLT_SIDE + front.x * 3, eye.y,
                eye.z - right.z * BOLT_SIDE + front.z * 3) : new Vector3d(target).add(0, 1, 0);
        Vector3f dir = bolts ? toward(from, target) : front;
        // What steers a held area: the caster looks to the right of the target.
        Vector3f look = toward(eye, new Vector3d(target).add(right.x * STEER_SIDE, 0, right.z * STEER_SIDE));
        server.executeOnTick(() -> {
            hold.begin(spell, System.nanoTime());
            heldUntil = System.nanoTime() + (long) (s.held() * 1e9);
            volley = () -> {
                var em = server.worldContext().entityManager();
                if (em == null) return;
                RuneSpellRunner.cast(server.worldContext().world(), em, spell, new RuneSpellRunner.Caster(-1,
                        (at, way) -> {
                            at.set(eye);
                            way.set(look);
                            return true;
                        }, hold), from, dir);
            };
            nextVolley = System.nanoTime();
            repeats = spell.plan().first().held() && !spell.plan().first().heldArea();
            interval = (long) (spell.plan().first().interval() * 1e9);
            castId = spell.id();
        });
    }

    private static Vector3f toward(Vector3d from, Vector3d to) {
        return new Vector3f((float) (to.x - from.x), (float) (to.y - from.y), (float) (to.z - from.z)).normalize();
    }

    // The scene being cast; server thread only.
    private static final RuneHold hold = new RuneHold();
    private static Runnable volley;
    private static boolean repeats;
    private static long nextVolley, interval, heldUntil;
    private static int castId;

    /** Server thread: casts the scene's spell (again, while a held volley lasts) and holds its key. */
    private static void drive() {
        long now = System.nanoTime();
        hold.report(castId, now < heldUntil, now);
        if (volley != null && now >= nextVolley) {
            volley.run();
            nextVolley += interval;
            if (!repeats || nextVolley >= heldUntil) volley = null;
        }
    }
}
