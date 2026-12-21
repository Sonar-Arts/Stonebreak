package com.stonebreak.vehicles;

import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.player.combat.ConstrainedGuard;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** Hanging from a captor's talons: who its replicated seat names, where they hang, and how they get loose. */
class CaptorSeatTest {

    private static final int ME = 7;
    private static final float FRAME = 1f / 60f;

    private final DireVulture vulture = new DireVulture(null, new Vector3d(100, 90, 100));
    private MockedStatic<Game> globals;
    private Player player;
    private PlayerRiding riding;

    @BeforeEach
    void headlessPlayer() {
        World world = mock(World.class);
        when(world.getSpawnPosition()).thenAnswer(i -> new Vector3f(100, 80, 100));
        globals = mockStatic(Game.class);
        globals.when(Game::getInstance).thenReturn(mock(Game.class));
        globals.when(Game::getWorld).thenReturn(world);
        player = new Player(world);
        riding = player.getRiding();
        player.setPosition(100, 80, 100);
    }

    @AfterEach
    void close() {
        globals.close();
    }

    private void names(String token) {
        vulture.applyNetworkState("fly;" + token);
    }

    private boolean tick() {
        return riding.tickHeld(player, List.of(vulture), ME, FRAME);
    }

    private double gripY() {
        return vulture.seatPosition(DireVulture.TALONS, new Vector3d()).y;
    }

    @Test
    void theSeatNamingThePlayerSeizesThemAndTheyHangBelowTheGrip() {
        assertFalse(tick(), "an empty grip holds nobody");
        assertFalse(ConstrainedGuard.isConstrained(player));

        names(SeatToken.player(ME));
        assertTrue(tick());

        assertTrue(ConstrainedGuard.isConstrained(player));
        assertFalse(riding.isRiding(), "being held is not riding a boat");
        assertEquals(gripY() - PlayerConstants.PLAYER_HEIGHT, player.getPosition().y, 1e-4);
        assertFalse(player.isOnGround());
    }

    @Test
    void someoneElseInTheTalonsIsNotThePlayer() {
        names(SeatToken.player(ME + 1));
        assertFalse(tick());
        names(SeatToken.entity(ME));
        assertFalse(tick());
    }

    @Test
    void lettingGoLeavesThemWhereTheyHang() {
        names(SeatToken.player(ME));
        tick();
        vulture.setPosition(120, 110, 90);
        tick();
        Vector3d hanging = new Vector3d(player.getPosition());

        names(SeatToken.EMPTY);
        assertFalse(tick());

        assertFalse(riding.isCaptive());
        assertEquals(hanging, player.getPosition());
        assertEquals(0f, player.getVelocity().length());
    }

    @Test
    void aDeadOrVanishedCaptorHoldsNobody() {
        names(SeatToken.player(ME));
        tick();
        vulture.setAlive(false);
        assertFalse(tick());
        assertFalse(riding.isCaptive());

        vulture.setAlive(true);
        assertTrue(tick());
        assertFalse(riding.tickHeld(player, List.of(), ME, FRAME), "gone from the world");
        assertFalse(riding.isCaptive());
    }

    @Test
    void aStaleSeatDoesNotTakeBackWhoeverGotAway() {
        names(SeatToken.player(ME));
        tick();
        riding.escape(player); // died, say
        assertFalse(tick(), "the seat still names them, but that is old news");

        names(SeatToken.EMPTY);
        assertFalse(tick());
        names(SeatToken.player(ME));
        assertTrue(tick(), "seized anew");
    }

    @Test
    void aSeatThatGoesOnNamingThemIsBelievedInTheEnd() {
        names(SeatToken.player(ME));
        tick();
        riding.escape(player);
        assertFalse(riding.tickHeld(player, List.of(vulture), ME, 1f));
        assertTrue(riding.tickHeld(player, List.of(vulture), ME, 1f), "the server holds them after all");
    }

    @Test
    void onlyATeleportOutOfReachEndsTheHold() {
        names(SeatToken.player(ME));
        tick();
        player.teleport(101, 88, 100);
        assertTrue(riding.isCaptive(), "a position correction near the captor");
        player.teleport(500, 88, 100);
        assertFalse(riding.isCaptive());
        assertEquals(500, player.getPosition().x);
    }

    @Test
    void remotePlayersAndMobsHangByTheirOwnHeight() {
        RemotePlayer other = new RemotePlayer(null, new Vector3d(), 9, "Other");
        names(SeatToken.player(9));
        RiderSystem.updateClient(List.of(vulture, other), id -> null, ME);
        assertSame(vulture, other.getVehicle());
        assertEquals(gripY() - PlayerConstants.PLAYER_HEIGHT, other.getPosition().y, 1e-4);

        StubMob cow = new StubMob(EntityType.COW, new Vector3d());
        cow.setNetworkId(31);
        names(SeatToken.entity(31));
        RiderSystem.updateClient(List.of(vulture, other, cow), id -> id == 31 ? cow : null, ME);
        assertNull(other.getVehicle(), "the seat names someone else now");
        assertSame(vulture, cow.getVehicle());
        assertEquals(gripY(), cow.getPosition().y - cow.getLegHeight() + cow.getHeight(), 1e-4, "its back is at the grip");
    }

    @Test
    void aMobLetGoOnTheServerStaysWhereItWas() {
        StubMob cow = new StubMob(EntityType.COW, new Vector3d());
        vulture.holdEntity(cow);
        List<Entity> world = List.of(vulture, cow);
        RiderSystem.updateServer(world);
        Vector3d hanging = new Vector3d(cow.getPosition());
        assertEquals(gripY() + cow.getLegHeight() - cow.getHeight(), hanging.y, 1e-4);

        vulture.setAlive(false);
        RiderSystem.updateServer(world);
        assertNull(cow.getVehicle());
        assertEquals(hanging, cow.getPosition());
    }

    @Test
    void aBoatStillSeatsItsRidersOnTheBench() {
        Dinghy boat = new Dinghy(null, new Vector3d(10, 64, 20), 0f);
        double bench = boat.seatPosition(Dinghy.PASSENGER_SEAT, new Vector3d()).y;
        StubMob cow = new StubMob(EntityType.COW, new Vector3d());
        assertTrue(boat.boardMob(cow));
        RiderSystem.updateServer(List.of(boat, cow));
        assertEquals(bench + cow.getLegHeight(), cow.getPosition().y, 1e-4, "a mob stands on the bench");
        assertEquals(-RiderSystem.PLAYER_SIT_DROP, RiderSystem.playerOffset(boat), "a player sits");
        assertFalse(riding.tickHeld(player, List.of(boat), ME, FRAME), "a boat never takes anyone by itself");
    }
}
