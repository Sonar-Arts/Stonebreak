package com.stonebreak.blocks.bed;

import com.stonebreak.network.MultiplayerSession;

/**
 * Right-click on a bed. Sleeping is an intent to the authoritative server ({@code BlockToggleC2S},
 * the packet a door uses): it decides whether it is night, who is asleep, and when every player
 * sleeping skips the world to morning ({@code SleepCoordinator}), and answers in chat. Using the
 * bed again, or walking away, gets the player up. Without a live session a bed does nothing.
 */
public final class BedInteraction {

    private BedInteraction() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static void use(int x, int y, int z) {
        MultiplayerSession.sendBlockToggle(x, y, z);
    }
}
