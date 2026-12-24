package com.stonebreak.network.client;

import com.stonebreak.network.packet.player.PlayerPositionS2C;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The local player and the server's refusals of its moves (issue #336, OpenMason #135). */
class ReportedMovesTest {

    private final ReportedMoves moves = new ReportedMoves();
    private final List<Double> teleports = new ArrayList<>();
    private double x;

    @BeforeEach
    void startWalking() {
        for (int i = 0; i < 5; i++) walk(0.2);
    }

    private int walk(double dx) {
        x += dx;
        return moves.report(x, 64, 0);
    }

    private void correct(double toX, int refused) {
        moves.corrected(new PlayerPositionS2C(toX, 64, 0, refused), (px, py, pz) -> {
            x = px;
            teleports.add(px);
        });
    }

    @Test
    void aRefusedMoveGoesBackToWhereTheServerHoldsThePlayer() {
        int jump = walk(100);
        walk(0.2);
        walk(0.2);
        correct(1, jump);
        assertEquals(List.of(1.0), teleports, "exactly there: nothing done after the jump is kept");
    }

    /** With a slow connection the server refuses reports from before the player went back as well. */
    @Test
    void aSecondRefusalFromTheSameStretchDoesNotPullThePlayerBackAgain() {
        int jump = walk(100);
        int stillAway = walk(0.2);
        correct(1, jump);
        walk(0.2);
        walk(0.2);
        correct(1, stillAway);
        assertEquals(List.of(1.0), teleports);
        assertEquals(1.4, x, 1e-9);

        int again = walk(50); // a new one counts
        correct(1.4, again);
        assertEquals(List.of(1.0, 1.4), teleports);
    }

    @Test
    void theServersOwnTeleportAlwaysCounts() {
        int before = walk(0.2);
        correct(500, 0); // a respawn
        assertEquals(List.of(500.0), teleports);
        correct(500, before); // refused on arrival: the player had been moved by then
        assertEquals(List.of(500.0), teleports);
        correct(500, 0);
        assertEquals(List.of(500.0, 500.0), teleports);
    }
}
