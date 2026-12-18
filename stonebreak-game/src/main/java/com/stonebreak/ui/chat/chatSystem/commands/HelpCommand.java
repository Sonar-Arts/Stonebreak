package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.core.Game;
import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.commands.util.ChatColors;

import java.util.Map;

/**
 * Command to list all available commands
 */
public class HelpCommand implements ChatCommand {

    @Override
    public void execute(String[] args, ChatMessageManager messageManager) {
        // Get all commands from the executor
        list(Game.getInstance().getChatSystem().getCommandExecutor().getCommands(), messageManager);
    }

    /** Prints every command once, by name. */
    static void list(Map<String, ChatCommand> commands, ChatMessageManager messageManager) {
        messageManager.addMessage("=== Available Commands ===", ChatColors.CYAN);

        // Sort commands alphabetically for better readability
        commands.entrySet().stream()
            // Aliases share a map entry with their command; list each command once, under its name.
            .filter(entry -> entry.getKey().equals(entry.getValue().getName().toLowerCase()))
            .sorted(Map.Entry.comparingByKey())
            .forEach(entry -> {
                ChatCommand command = entry.getValue();
                StringBuilder names = new StringBuilder("/" + command.getName());
                command.getAliases().forEach(alias -> names.append(", /").append(alias));
                String commandInfo = names + " - " + command.getDescription();

                // Mark cheat-only commands in red
                if (command.requiresCheats()) {
                    messageManager.addMessage(commandInfo + " [Requires Cheats]", ChatColors.RED);
                } else {
                    messageManager.addMessage(commandInfo, ChatColors.WHITE);
                }
            });

        // The closed chat shows only the last few lines of this
        messageManager.addMessage("=== Open chat and scroll up to see them all ===", ChatColors.CYAN);
    }

    @Override
    public String getName() {
        return "help";
    }

    @Override
    public String getDescription() {
        return "Lists all available commands";
    }
}
