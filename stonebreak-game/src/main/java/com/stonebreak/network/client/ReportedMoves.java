package com.stonebreak.network.client;

import com.openmason.engine.replication.Prediction;
import com.stonebreak.network.packet.player.PlayerPositionS2C;

/**
 * Reconciles the local player's movement with the server (the engine's {@link Prediction}). The
 * client moves its own player and reports where it is; the server refuses a report that is further
 * than the player could have travelled ({@code MovementGuard}) and names it. The player then goes
 * back to where the server holds it.
 *
 * <p>Nothing done since the refused report is kept: it was all built on a move that did not
 * happen. A refusal of another report from that same stretch, sent before the server knew of the
 * return, finds the player corrected already and does not pull it back a second time.
 */
public final class ReportedMoves {

    /** Puts the local player somewhere. */
    @FunctionalInterface
    public interface Teleport {
        void to(double x, double y, double z);
    }

    /** Reports kept, at 20 a second: more than any answer takes. */
    private static final int KEPT = 256;
    /** Positions lose less than this on the wire. */
    private static final double TOLERANCE = 1e-3;
    private static final double[] NO_COMMAND = {};

    private final Prediction reports = new Prediction(KEPT, 3, 0, TOLERANCE);

    /** The local player is reported at this position; returns the report's number. */
    public int report(double x, double y, double z) {
        return reports.predicted(NO_COMMAND, new double[] {x, y, z});
    }

    public void corrected(PlayerPositionS2C correction, Teleport player) {
        if (correction.refused() <= 0) {
            reports.reset();
            player.to(correction.x(), correction.y(), correction.z());
            return;
        }
        double[] held = {correction.x(), correction.y(), correction.z()};
        reports.answered(correction.refused(), held, new Prediction.Model() {
            @Override
            public void rewind(double[] state) {
                player.to(state[0], state[1], state[2]);
            }

            @Override
            public void replay(double[] command, double[] predicted, double[] state) {
                // The player is still where it was put: `state` stays.
            }
        });
    }
}
