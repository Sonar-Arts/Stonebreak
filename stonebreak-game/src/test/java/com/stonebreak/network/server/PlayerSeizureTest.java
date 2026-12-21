package com.stonebreak.network.server;

import com.openmason.engine.net.server.ConnectionRegistry;
import com.openmason.engine.net.server.ServerConnection;
import com.stonebreak.items.weapon.FixedRolls;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.network.packet.player.PlayerHealthS2C;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.server.handlers.ServerHealthHandler;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.vehicles.Rideable;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Who can be carried off, the saving throw against it, and everything that ends the hold on the server. */
class PlayerSeizureTest {

    private static final int ID = 4;
    private static final short AIRBORNE = (short) PlayerStateFlags.AIRBORNE;
    private static final short GROUNDED = (short) PlayerStateFlags.ON_GROUND;

    private final ServerWorldContext ctx = new ServerWorldContext(mock(ConnectionRegistry.class));
    private final ServerHealthHandler health = new ServerHealthHandler();
    private final Set<Integer> asleep = new HashSet<>();
    private final ServerPlayerLocator locator =
            new ServerPlayerLocator(ctx.players(), ctx, health, asleep::contains);
    private final DireVulture vulture = new DireVulture(null, new Vector3d(0, 66, 0));
    private ServerPlayer player;

    @BeforeEach
    void aPlayerInTheOpen() {
        ServerLevel level = mock(ServerLevel.class);
        when(level.world()).thenReturn(mock(World.class));
        when(level.spawn()).thenReturn(new Vector3d(0, 80, 0));
        ctx.setServerLevel(level);
        player = new ServerPlayer(mock(ServerConnection.class), ID);
        player.markHandshakeDone();
        player.updateState(0, 64, 0, 0f, 0f);
        ctx.addPlayer(player);
    }

    @AfterEach
    void realDice() {
        FixedRolls.restore();
    }

    private void seize() {
        assertTrue(locator.seizePlayer(ID, vulture));
        vulture.holdPlayer(ID);
        assertTrue(player.isConstrained());
    }

    @Test
    void aPlayerInTheOpenCanBeSeizedOnce() {
        assertTrue(locator.canSeizePlayer(ID));
        assertFalse(locator.canSeizePlayer(ID + 1), "nobody by that id");
        seize();
        assertTrue(locator.holdsPlayer(ID, vulture));
        assertNull(player.seatedVehicle(), "talons are no boat to save them in");

        DireVulture rival = new DireVulture(null, new Vector3d(0, 66, 0));
        assertFalse(locator.canSeizePlayer(ID));
        assertFalse(locator.seizePlayer(ID, rival));
        locator.releasePlayer(ID, rival);
        assertTrue(player.isConstrained(), "only their own captor lets them go");
    }

    @Test
    void theFlyingTheSpectatingAndTheCreativeAreOutOfReach() {
        player.setMovementFlags((short) PlayerStateFlags.FLYING);
        assertFalse(locator.canSeizePlayer(ID));
        player.setMovementFlags((short) 0);
        player.setSpectator(true);
        assertFalse(locator.canSeizePlayer(ID));
        player.setSpectator(false);
        player.setGameMode(1);
        assertFalse(locator.canSeizePlayer(ID));
        player.setGameMode(0);
        assertTrue(locator.canSeizePlayer(ID));

        player.setDead(true);
        assertFalse(locator.canSeizePlayer(ID));
    }

    @Test
    void sleepersAndRowersAreLeftAlone() {
        asleep.add(ID);
        assertFalse(locator.canSeizePlayer(ID));
        asleep.clear();

        Dinghy boat = new Dinghy(null, new Vector3d(0, 64, 0), 0f);
        boat.boardPlayer(ID);
        player.setBoardedVehicle(boat);
        assertFalse(locator.canSeizePlayer(ID));
    }

    @Test
    void spawnProtectionAndADodgeKeepThemSafe() {
        player.vitals().protect(System.nanoTime());
        assertFalse(locator.canSeizePlayer(ID));

        ServerPlayer dodging = new ServerPlayer(mock(ServerConnection.class), ID + 1);
        dodging.markHandshakeDone();
        dodging.updateState(5, 64, 0, 0f, 0f);
        ctx.addPlayer(dodging);
        long longAgo = System.nanoTime() - 60_000_000_000L;
        dodging.vitals().onStateReport(5, 64, 0, GROUNDED, false, longAgo);
        assertTrue(locator.canSeizePlayer(ID + 1));
        dodging.vitals().onStateReport(5, 64, 0, (short) (GROUNDED | PlayerStateFlags.DODGING), false,
                System.nanoTime());
        assertFalse(locator.canSeizePlayer(ID + 1));
    }

    @Test
    void theSavingThrowAddsDexterity() {
        FixedRolls.install(12, false);
        assertFalse(locator.playerSaves(ID, 13), "12 + 0 at DEX 10");
        player.serverStats().restore(null, List.of(), Map.of(), Map.of(), Set.of(), 0, 0, 0,
                new int[]{14, 14, 14, 14, 14, 14}, 0, 1, 0);
        assertTrue(locator.playerSaves(ID, 13), "12 + 2 at DEX 14");
        assertFalse(locator.playerSaves(ID, 15));
    }

    @Test
    void theHoldEndsWithTheCaptorOrItsGrip() {
        seize();
        vulture.openTalons();
        assertFalse(player.isConstrained(), "its seat names nobody");

        locator.releasePlayer(ID, vulture);
        seize();
        locator.releasePlayer(ID, vulture);
        vulture.openTalons();
        assertFalse(player.isConstrained());

        seize();
        vulture.setAlive(false);
        assertFalse(locator.holdsPlayer(ID, vulture));
    }

    @Test
    void teleportingAwayEndsTheHold() {
        seize();
        player.updateState(3, 66, 0, 0f, 0f);
        health.onPlayerState(player, AIRBORNE, System.nanoTime(), ctx);
        assertTrue(player.isConstrained(), "swinging a little behind");
        player.updateState(3 + Rideable.CAPTIVE_RANGE, 66, 0, 0f, 0f);
        health.onPlayerState(player, AIRBORNE, System.nanoTime(), ctx);
        assertFalse(player.isConstrained());
    }

    @Test
    void dyingEndsTheHoldForGood() {
        seize();
        health.hurt(player, 1000f, PlayerHealthS2C.CAUSE_SELF, System.nanoTime(), ctx);
        assertTrue(player.isDead());
        assertFalse(locator.holdsPlayer(ID, vulture));
        player.setDead(false);
        assertFalse(player.isConstrained(), "a respawn does not bring it back");
    }

    @Test
    void theCarryIsNoFallButTheDropIs() {
        long now = 0L;
        now = report(64, GROUNDED, now);
        now += 60_000_000_000L; // spawn protection is long over
        now = report(64, GROUNDED, now);
        vulture.holdPlayer(ID);
        player.setCaptor(vulture);
        double y = 64;
        for (; y < 110; y += 2) {
            vulture.setPosition(0, y + 2, 0);
            now = report(y, AIRBORNE, now);
        }
        for (; y > 90; y -= 2) { // the captor comes down with them: not their fall
            vulture.setPosition(0, y + 2, 0);
            now = report(y, AIRBORNE, now);
        }
        assertEquals(player.vitals().maxHealth(), player.vitals().health());

        vulture.openTalons();
        for (; y >= 84; y -= 2) {
            now = report(y, AIRBORNE, now);
        }
        report(82, GROUNDED, now);
        float lost = player.vitals().maxHealth() - player.vitals().health();
        assertEquals((92 - 82 - PlayerVitals.SAFE_FALL_BLOCKS) * PlayerVitals.DAMAGE_PER_FALL_BLOCK, lost, 1e-3,
                "measured from where they were let go");
    }

    private long report(double y, short flags, long now) {
        player.updateState(0, y, 0, 0f, 0f);
        health.onPlayerState(player, flags, now, ctx);
        return now + 50_000_000L;
    }
}
