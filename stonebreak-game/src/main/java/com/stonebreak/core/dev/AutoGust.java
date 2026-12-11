package com.stonebreak.core.dev;

import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;

import com.stonebreak.player.combat.arcanist.ArcanistAbilityController;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.rendering.models.entities.BodySockets;
import org.joml.Vector3d;

import java.nio.file.Path;
import java.util.List;

/**
 * {@code -Dstonebreak.autogust=<delay s>:<out dir>}: the Gust cantrip's cast gesture, for screenshots. After
 * {@code delay} seconds in the world, makes the player an Arcanist with Runic Spelling and the Wind cantrip (on the
 * client AND the integrated server, which checks the class itself), then casts the real cantrip twice (first person,
 * then third person) through {@link ArcanistAbilityController#tryCastCantrip}, writing PNGs across each wind-up and
 * throw. Quits when done. OVERWRITES the player's class and stats: run it on a scratch copy of a world. Inert unless
 * set. {@code -Dstonebreak.autogust.element=KINETIC} casts another element's cantrip instead (Kinetic's Surge: the
 * conjure-and-fist gesture and its Speed buff). {@code -Dstonebreak.autogust.hold=<s>} holds the cast key that long
 * after each cast (Fire's Ember and Water's Splash: the flame or spray runs while held) and spreads the shots over
 * the hold. {@code -Dstonebreak.autogust.at=0.1,0.3,...} shoots at those seconds after each cast instead.
 * {@code -Dstonebreak.autogust.tpcam=<metres>} films the third-person cast from that far to the player's left (negative =
 * right) instead of from behind, looking at the player's own aim point (so the cast still aims where the player looks).
 */
public final class AutoGust {

    /** When to shoot after each cast, as fractions of the cast gesture's length (wind-up, release, follow-through). */
    private static final float[] SHOTS = {0.06f, 0.2f, 0.45f, 0.7f, 0.78f, 0.82f, 0.88f, 1.0f};
    private static final float CAST_SPACING = 3.0f;
    private static final List<Player.Perspective> VIEWS = List.of(Player.Perspective.FIRST_PERSON, Player.Perspective.THIRD_PERSON);

    private static long startNanos = -1;
    private static boolean setUp;
    private static int view = -1;
    private static long castNanos;
    private static int shotsTaken;
    /** Seconds after the cast at which to shoot. */
    private static float[] shotSeconds = new float[0];
    /** The cast gesture's length, seconds (1 when the cast played none). */
    private static float gestureSeconds = 1f;
    private static boolean done;
    /** Seconds the cast key is held after each cast (0 = a tap). */
    private static float holdSeconds;
    /** True while the run holds the cast key down (read by the gameplay keys each frame). */
    private static boolean holding;

    private AutoGust() {
    }

    /** True while the run is holding the cantrip's cast key down (a channelled cantrip burns on). */
    public static boolean holdingCantrip() {
        return holding;
    }

    /** Call before the buffer swap each frame; true once the run has finished (close the game). */
    public static boolean tick(int width, int height) {
        String spec = System.getProperty("stonebreak.autogust");
        if (done || spec == null || spec.isBlank() || Game.getInstance().getState() != GameState.PLAYING) {
            return done;
        }
        Player player = Game.getPlayer();
        var server = MultiplayerSession.getServer();
        if (player == null || server == null) return false;
        String[] p = spec.split(":", 2);
        String dir = p.length > 1 ? p[1] : "autogust";
        long now = System.nanoTime();
        if (startNanos < 0) startNanos = now + (long) (Double.parseDouble(p[0]) * 1e9);
        if (now < startNanos) return false;
        if (!setUp) {
            setUp = true;
            makeArcanist(player.getCharacterStats());
            server.executeOnTick(() -> server.worldContext().players().forEach(sp -> makeArcanist(sp.serverStats())));
            player.getRunePouch().chooseCantrip(RuneType.valueOf(System.getProperty("stonebreak.autogust.element", "WIND")));
            castNanos = now + 1_000_000_000L; // let the server apply the class before the first cast
            return false;
        }
        double t = (now - castNanos) / 1e9;
        if (t < 0) return false;
        holding = view >= 0 && t < holdSeconds;
        if (view < 0 || t >= Math.max(CAST_SPACING, gestureSeconds + 1.0)) {
            view++;
            if (view >= VIEWS.size()) {
                player.getCamera().clearCinematicView();
                done = true;
                System.out.println("[autogust] done");
                return true;
            }
            if (player.getPerspective() != VIEWS.get(view)) player.togglePerspective();
            player.getCamera().setPitch(-4f);
            castNanos = now;
            shotsTaken = 0;
            holdSeconds = Float.parseFloat(System.getProperty("stonebreak.autogust.hold", "0"));
            holding = holdSeconds > 0f;
            boolean cast = player.getArcanistAbilities().tryCastCantrip(player);
            gestureSeconds = holdSeconds > 0f ? holdSeconds + 0.3f
                    : player.gesture().seconds() > 0f ? player.gesture().seconds() : 1f;
            shotSeconds = shotSeconds(gestureSeconds);
            System.out.println("[autogust] " + VIEWS.get(view) + " cast=" + cast + " gesture=" + player.gesture());
            return false;
        }
        sideCamera(player);
        if (shotsTaken < shotSeconds.length && t >= shotSeconds[shotsTaken]) {
            String name = VIEWS.get(view) == Player.Perspective.FIRST_PERSON ? "fp" : "tp";
            String file = Path.of(dir, String.format("%s_%.2fs.png", name, shotSeconds[shotsTaken])).toString();
            if (DevScreenshot.capture(file, width, height)) System.out.println("[autogust] wrote " + file);
            Vector3d palm = BodySockets.viewedPoint(player, BodySockets.PALM_LEFT, new Vector3d());
            var eye = player.getCamera().getPosition();
            System.out.printf("[autogust] t=%.2f gesture=%s mana=%.1f palm=%s eye=(%.2f,%.2f,%.2f) speed=%.1fs%n", t,
                    player.gesture(), player.getManaController().getMana(), palm == null ? "null" : String.format("(%.2f,%.2f,%.2f)", palm.x, palm.y, palm.z),
                    eye.x, eye.y, eye.z,
                    player.getEffects().remaining(com.stonebreak.player.effects.PlayerEffectType.SPEED));
            shotsTaken++;
        }
        return false;
    }

    /**
     * In the third-person pass with {@code stonebreak.autogust.tpcam} set: the camera beside the player (a little
     * behind and above the eyes), looking at the point 12 blocks along the player's own look, so both the body and
     * where it aims are in the shot and the crosshair line (which the cast aims at) stays on the player's aim.
     */
    private static void sideCamera(Player player) {
        String v = System.getProperty("stonebreak.autogust.tpcam");
        if (v == null || v.isBlank() || VIEWS.get(view) != Player.Perspective.THIRD_PERSON) return;
        float side = Float.parseFloat(v.trim());
        Vector3d eye = player.getRaycastEngine().eyeOrigin();
        org.joml.Vector3f look = new org.joml.Vector3f(player.getCamera().getLookFront()).normalize();
        org.joml.Vector3f flat = new org.joml.Vector3f(look.x, 0f, look.z).normalize();
        Vector3d cam = new Vector3d(eye).add(-flat.x * 1.2 + flat.z * side, 0.35, -flat.z * 1.2 - flat.x * side);
        Vector3d target = new Vector3d(eye).add(look.x * 12.0, look.y * 12.0, look.z * 12.0);
        player.getCamera().setCinematicView(cam, target, 0f);
    }

    /** {@code stonebreak.autogust.at}'s seconds, else {@link #SHOTS} spread over the gesture. */
    private static float[] shotSeconds(float gestureSeconds) {
        String at = System.getProperty("stonebreak.autogust.at");
        if (at != null && !at.isBlank()) {
            String[] parts = at.split(",");
            float[] out = new float[parts.length];
            for (int i = 0; i < parts.length; i++) out[i] = Float.parseFloat(parts[i].trim());
            return out;
        }
        float[] out = new float[SHOTS.length];
        for (int i = 0; i < SHOTS.length; i++) out[i] = SHOTS[i] * gestureSeconds;
        return out;
    }

    private static void makeArcanist(CharacterStats cs) {
        if (ArcanistAbilityController.canCastRunes(cs)) return;
        cs.restore(null, List.of(), java.util.Map.of(), java.util.Map.of(), java.util.Set.of(), 5, 0, 0,
                new int[]{10, 10, 10, 10, 10, 10}, 0, 1, 0);
        cs.selectClass(ArcanistAbilityController.CLASS_ID);
        cs.addRank("arcanist:p0:0");
    }
}
