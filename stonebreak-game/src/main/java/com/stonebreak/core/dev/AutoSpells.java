package com.stonebreak.core.dev;

import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneEffect;
import com.stonebreak.player.combat.magic.runes.RuneEffectCompiler;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.nio.file.Path;
import java.util.List;

/**
 * {@code -Dstonebreak.autospells=<delay s>:<out dir>}: a rune spell showcase for screenshots. After {@code delay}
 * seconds in the world, casts a fixed list of spellings one after another on the INTEGRATED SERVER (compiled by
 * {@link RuneEffectCompiler}, spawned like a real cast, so the client shadows play their FX exactly as in play),
 * aimed at the ground ahead of the camera, and writes PNGs at set moments of each. Quits when done. Pair with
 * {@code stonebreak.autoview} to pin the camera. Needs a singleplayer/host session. Inert unless set.
 */
public final class AutoSpells {

    /** One spelling, how it is cast, and when (seconds after it) to shoot. */
    private record Scene(String name, SpellPattern pattern, float[] shots, float length) {
    }

    private static final List<Scene> SCENES = List.of(
            new Scene("fire_bolt_radius_power",
                    SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE, RuneType.RADIUS, RuneType.POWER),
                    new float[]{0.04f, 0.12f, 0.45f, 0.8f}, 2.5f),
            new Scene("water_burst_duration",
                    SpellPattern.of(RuneType.WATER, RuneType.RADIUS, RuneType.DURATION),
                    new float[]{0.15f, 1.6f}, 3.5f),
            new Scene("electricity_bolt_radius",
                    SpellPattern.of(RuneType.ELECTRICITY, RuneType.PROJECTILE, RuneType.RADIUS),
                    new float[]{0.12f, 0.4f}, 2.0f),
            new Scene("wind_burst_radius2",
                    SpellPattern.of(RuneType.WIND, RuneType.RADIUS, RuneType.RADIUS),
                    new float[]{0.15f, 0.45f}, 2.0f),
            new Scene("kinetic_bolt_radius_duration",
                    SpellPattern.of(RuneType.KINETIC, RuneType.PROJECTILE, RuneType.RADIUS, RuneType.DURATION),
                    new float[]{0.4f, 1.8f}, 3.5f),
            new Scene("luminosity_burst_duration_power",
                    SpellPattern.of(RuneType.LUMINOSITY, RuneType.DURATION, RuneType.POWER),
                    new float[]{0.2f, 1.7f}, 3.5f),
            new Scene("blight_bolt_radius_duration",
                    SpellPattern.of(RuneType.BLIGHT, RuneType.PROJECTILE, RuneType.RADIUS, RuneType.DURATION),
                    new float[]{0.4f, 1.8f}, 3.5f),
            new Scene("fire_single_target_bolt",
                    SpellPattern.of(RuneType.FIRE, RuneType.PROJECTILE),
                    new float[]{0.12f, 0.4f}, 2.0f));

    /** Ground target distance ahead of the camera, and where the bolts start (left of the view, at eye height). */
    private static final double TARGET_AHEAD = 8.0;
    private static final double BOLT_SIDE = 6.0;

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
        RuneEffect e = RuneEffectCompiler.compile(s.pattern(), SpellCast.BASE, 5);
        Vector3d eye = new Vector3d(player.getCamera().getPosition());
        Vector3f front = new Vector3f(player.getCamera().getFront().x, 0, player.getCamera().getFront().z).normalize();
        Vector3f right = new Vector3f(-front.z, 0, front.x);
        var world = Game.getWorld();
        double tx = eye.x + front.x * TARGET_AHEAD, tz = eye.z + front.z * TARGET_AHEAD;
        double ty = world != null ? world.topY((int) Math.floor(tx), (int) Math.floor(tz)) : eye.y - 1.6;
        server.executeOnTick(() -> {
            var em = server.worldContext().entityManager();
            if (em == null) return;
            if (e.isBolt()) {
                // From the left of the view at eye height, down onto the ground target.
                Vector3d from = new Vector3d(eye.x - right.x * BOLT_SIDE + front.x * 3, eye.y,
                        eye.z - right.z * BOLT_SIDE + front.z * 3);
                Vector3f dir = new Vector3f((float) (tx - from.x), (float) (ty + 0.05 - from.y), (float) (tz - from.z))
                        .normalize();
                em.spawnRuneBolt(from, dir, e.element(), e.damage(), e.range(), e.radius(), e.zoneDuration(),
                        e.pulseDamage());
            } else {
                em.spawnRuneZone(new Vector3d(tx, ty + 0.05, tz), e.element(), e.radius(), e.damage(),
                        e.pulseDamage(), e.zoneDuration());
            }
        });
    }
}
