package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.ui.chat.ChatMessage;
import com.stonebreak.ui.chat.chatSystem.ChatCommandExecutor;
import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.TextWrapper;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** /help lists every command, and the open chat can scroll back to all of them. */
class HelpCommandTest {

    @Test
    void everyCommandAndAliasCanBeReadInTheOpenChat() {
        ChatMessageManager messages = new ChatMessageManager(new TextWrapper());
        ChatCommandExecutor executor = new ChatCommandExecutor(messages);
        HelpCommand.list(executor.getCommands(), messages);

        Set<String> lines = new HashSet<>();
        for (int scroll = 0; scroll < messages.getHistoryCount(); scroll++) {
            for (ChatMessage m : messages.getVisibleMessages(true, scroll)) lines.add(m.getText());
        }
        for (String name : executor.getCommands().keySet()) {
            assertTrue(lines.stream().anyMatch(l -> l.matches("(.*, )?/" + name + "(,.*| -.*)")), "/" + name);
        }
        assertTrue(lines.contains("=== Available Commands ==="), "nothing was pushed out of the history");
    }
}
