package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.battletest.BattleTestSession;
import com.stonebreak.battletest.FiringRange;
import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.commands.util.ChatColors;
import java.util.List;
import java.util.Locale;

/** {@code /firingrange}: to the {@link FiringRange} and back. */
public final class FiringRangeCommand implements ChatCommand {

    @Override
    public String getName() {
        return "firingrange";
    }

    @Override
    public String getDescription() {
        return "Practise on goblins that never die: /firingrange [leave] (singleplayer)";
    }

    @Override
    public void execute(String[] args, ChatMessageManager messages) {
        try {
            String result;
            if (args.length == 0) {
                result = FiringRange.enter();
            } else if (args.length == 1 && args[0].equalsIgnoreCase("leave")) {
                result = FiringRange.isActive() && BattleTestSession.leave() ? "Back from the firing range."
                        : "You are not in the firing range.";
            } else {
                result = "Usage: /firingrange [leave]";
            }
            messages.addMessage(result, ChatColors.WHITE);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(FiringRangeCommand.class).error("Unable to enter the firing range", e);
            messages.addMessage("Could not open the firing range: " + e.getMessage(), ChatColors.RED);
        }
    }

    @Override
    public List<String> getAutocompleteSuggestions(String[] args, String currentArg) {
        return args.length == 0 && "leave".startsWith(currentArg.toLowerCase(Locale.ROOT)) ? List.of("leave") : List.of();
    }
}
