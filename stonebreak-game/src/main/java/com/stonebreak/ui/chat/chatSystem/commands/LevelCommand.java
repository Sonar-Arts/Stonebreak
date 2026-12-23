package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.commands.util.ChatColors;

/**
 * Shows or sets the sender's character level — executed ON THE SERVER, which owns level, XP and the
 * point pools (#334). A level set only on the client was undone by the server's next progression
 * echo, and the class ranks bought with its points were refused.
 *
 * Usage: /level          - Show the current level
 *        /level <level>  - Set the level (1 or higher)
 */
public class LevelCommand implements ChatCommand {

    @Override
    public void execute(String[] args, ChatMessageManager messageManager) {
        // Not reached in-world: executedOnServer() forwards the line to the server.
        messageManager.addMessage("No server session: /level runs on the server.", ChatColors.RED);
    }

    @Override
    public String getName() {
        return "level";
    }

    @Override
    public String getDescription() {
        return "Set your character level (/level <level>)";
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
