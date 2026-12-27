package com.stonebreak.core.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.packet.player.ContainerActionC2S.ContainerKind;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Using a workbench opens the inventory, where the crafting box is. */
class WorkbenchOpensInventoryTest {

    private InventoryScreen inventory;
    private GameStateController states;

    @BeforeEach
    void setUp() {
        Game game = mock(Game.class);
        inventory = mock(InventoryScreen.class);
        when(game.getInventoryScreen()).thenReturn(inventory);
        states = new GameStateController(game);
        states.setState(GameState.PLAYING);
    }

    /** The server is told which bench, so it can hand back what an older crafting grid in it held. */
    @Test
    void aWorkbenchOpensTheInventory() {
        try (var session = mockStatic(MultiplayerSession.class)) {
            states.useWorkbench(new BlockPos(3, 64, -2));
            session.verify(() -> MultiplayerSession.sendContainerView(3, 64, -2, ContainerKind.WORKBENCH, true));
        }
        verify(inventory).setVisible(true);
        assertEquals(GameState.INVENTORY_UI, states.getState());
    }

    @Test
    void aWorkbenchDoesNothingWhileAScreenIsUp() {
        states.setState(GameState.CHEST_UI);
        states.useWorkbench(new BlockPos(3, 64, -2));
        verify(inventory, never()).setVisible(anyBoolean());
        assertEquals(GameState.CHEST_UI, states.getState());
    }
}
