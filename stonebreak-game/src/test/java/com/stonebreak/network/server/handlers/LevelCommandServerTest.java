package com.stonebreak.network.server.handlers;

import com.openmason.engine.net.server.ServerConnection;
import com.stonebreak.network.packet.player.ProgressS2C;
import com.stonebreak.network.server.PlayerPrefsValidator;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerPlayerDataFactory;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.rpg.classes.ClassRegistry;
import com.stonebreak.world.save.model.PlayerData;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** /level runs on the server, so the class ranks bought with its points are accepted and saved. */
class LevelCommandServerTest {

    private ServerPlayer sp;
    private ServerWorldContext ctx;
    private ServerLevel level;
    private final ServerCommandHandler commands = new ServerCommandHandler();

    @BeforeEach
    void freshPlayer() {
        sp = new ServerPlayer(mock(ServerConnection.class), 5);
        sp.acceptBaseline(PlayerPrefsValidator.freshCharacter(null, null, "w", new Vector3d(0, 64, 0)));
        ctx = mock(ServerWorldContext.class);
        level = mock(ServerLevel.class);
        when(ctx.serverLevel()).thenReturn(level);
    }

    @Test
    void refusedWithoutCheatsAndOutOfRange() {
        assertTrue(commands.handleCommand(sp, "/level 5", ctx), "consumed as a command, not chat");
        assertEquals(1, sp.serverStats().getLevel());

        when(level.cheatsEnabled()).thenReturn(true);
        for (String bad : new String[] {"0", "-3", "1001", "banana"}) {
            commands.handleCommand(sp, "/level " + bad, ctx);
            assertEquals(1, sp.serverStats().getLevel(), bad);
        }
    }

    @Test
    void classRanksBoughtWithTheGrantedPointsAreAcceptedAndSaved() {
        when(level.cheatsEnabled()).thenReturn(true);
        commands.handleCommand(sp, "/level 10", ctx);
        verify(sp.connection(), atLeastOnce()).send(isA(ProgressS2C.class), anyBoolean());

        // The client spends more CP in one class than a level-1 character owns.
        PlayerData base = sp.progressionBaseline();
        CharacterStats client = new CharacterStats(null);
        client.restore(base.getSelectedClassId(), base.getClassInvestmentOrder(), base.getSpentAbilityCp(),
                base.getSkillLevels(), base.getAcquiredFeatIds(), base.getRemainingCp(),
                base.getRemainingSkillPoints(), base.getRemainingFeatPoints(), base.getAbilityScores(),
                base.getRemainingAp(), base.getLevel(), base.getXp());
        var cls = ClassRegistry.ALL.get(0);
        for (String key : ClassRegistry.keysOf(cls)) {
            while (client.addRank(key)) { }
        }
        assertTrue(client.derivedSpentCp() > CharacterStats.grantedCp(1));

        PlayerData accepted = PlayerPrefsValidator.normalize(sp.serverStats(), base, sp.spendFloor(),
                new PlayerData.Builder(base)
                        .selectedClassId(client.getSelectedClassId())
                        .classInvestmentOrder(client.getClassInvestmentOrder())
                        .spentAbilityCp(client.getSpentAbilityCp())
                        .build());
        assertNotNull(accepted, "the server granted these points");
        sp.acceptBaseline(accepted);

        PlayerData saved = ServerPlayerDataFactory.build(sp, "w");
        assertEquals(10, saved.getLevel());
        assertEquals(client.getSpentAbilityCp(), saved.getSpentAbilityCp());
        assertEquals(client.getRemainingCp(), saved.getRemainingCp());
    }
}
