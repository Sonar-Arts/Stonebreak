package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.commands.util.ChatColors;

/**
 * The nearest loaded Dire Vulture nest: its place, its birds, when the dead ones come back. A debugging
 * aid, executed ON THE SERVER where the nests live; needs cheats.
 *
 * Usage: /nest — or /nest here to lay one, birds and all, below a flying player or ahead of a standing one.
 */
public class NestCommand implements ChatCommand {

    @Override
    public void execute(String[] args, ChatMessageManager messageManager) {
        // Not reached in-world: executedOnServer() forwards the line to the server.
        messageManager.addMessage("No server session: /nest runs on the server.", ChatColors.RED);
    }

    @Override
    public String getName() {
        return "nest";
    }

    @Override
    public String getDescription() {
        return "Find the nearest vulture nest (/nest here lays one)";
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
