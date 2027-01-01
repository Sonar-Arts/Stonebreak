package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.data.UiValue;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.ui.UiOnlineState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The online override (#296) reaches both what the UI reads as online ({@link UiOnlineState#isOnline})
 * and the {@code session.online} value documents bind to (the pause menu's Resync button).
 */
class UiOnlineStateSessionTest {

    @AfterEach
    void release() {
        UiOnlineState.override(null);
    }

    @Test
    void overrideFeedsTheUiStateAndTheSessionDataRootAlike() {
        assertEquals(UiValue.FALSE, online(MultiplayerSession.Mode.SINGLEPLAYER));
        assertEquals(UiValue.TRUE, online(MultiplayerSession.Mode.JOIN));

        UiOnlineState.override(() -> true);
        assertEquals(UiValue.TRUE, online(MultiplayerSession.Mode.SINGLEPLAYER));
        assertTrue(UiOnlineState.isOnline());

        UiOnlineState.override(() -> false);
        assertEquals(UiValue.FALSE, online(MultiplayerSession.Mode.HOST));
        assertFalse(UiOnlineState.isOnline());
    }

    private static UiValue online(MultiplayerSession.Mode mode) {
        return GameUiHost.sessionValue(mode).get("online");
    }
}
