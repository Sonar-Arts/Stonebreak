package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.commands.util.ChatColors;

/**
 * The goblin watch: toggles the debug overlay's goblin view — only the goblin camps and bands near
 * the player (food, raw meat, hunger, every goblin's doings) and a small FPS readout, every other
 * debug card hidden. A debugging aid, executed ON THE SERVER where the packs live; needs cheats.
 *
 * Usage: /goblins [on|off] — or /goblins list to print the same once to chat, or
 * /goblins grow &lt;n&gt; to give the nearest camp n more goblins, to watch it grow and build its walls.
 */
public class GoblinsCommand implements ChatCommand {

    @Override
    public void execute(String[] args, ChatMessageManager messageManager) {
        // Not reached in-world: executedOnServer() forwards the line to the server.
        messageManager.addMessage("No server session — /goblins runs on the server.", ChatColors.RED);
    }

    @Override
    public String getName() {
        return "goblins";
    }

    @Override
    public String getDescription() {
        return "Toggle the goblin debug view (/goblins list | grow <n>)";
    }

    @Override
    public boolean requiresCheats() {
        return true;
    }

    @Override
    public boolean executedOnServer() {
        return true;
    }
}
