package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.player.Player;
import com.stonebreak.player.combat.ManaController;
import com.stonebreak.player.combat.StaminaController;
import com.stonebreak.player.combat.magic.runes.RunePouch;
import com.stonebreak.ui.chat.chatSystem.ChatCommandExecutor;
import com.stonebreak.ui.chat.chatSystem.ChatInputHandler;
import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.TextWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** /infinite switches each pool on its own, and Tab completes it like the other commands. */
class InfiniteCommandTest {

    private final ManaController mana = new ManaController(50f, 1f);
    private final StaminaController stamina = new StaminaController(50f);
    private final RunePouch runes = new RunePouch();
    private final Player player = mock(Player.class);
    private final ChatMessageManager messages = new ChatMessageManager(new TextWrapper());

    @BeforeEach
    void setUp() {
        when(player.getManaController()).thenReturn(mana);
        when(player.getStaminaController()).thenReturn(stamina);
        when(player.getRunePouch()).thenReturn(runes);
    }

    private void run(String... args) {
        InfiniteCommand.apply(args, player, messages);
    }

    @Test
    void eachPoolTogglesOnItsOwn() {
        run("mana");
        assertTrue(mana.isInfinite());
        assertFalse(stamina.isInfinite());
        run("Stamina");
        assertTrue(mana.isInfinite() && stamina.isInfinite(), "both can be on at once");
        assertFalse(runes.isInfinite());
        run("runes");
        run("mana");
        assertFalse(mana.isInfinite());
        assertTrue(stamina.isInfinite() && runes.isInfinite());
    }

    @Test
    void onAndOffAreExplicitAndBadArgumentsChangeNothing() {
        run("mana", "on");
        run("mana", "on");
        assertTrue(mana.isInfinite());
        run("mana", "banana");
        run("health");
        run();
        assertTrue(mana.isInfinite());
        assertFalse(stamina.isInfinite());
        run("mana", "off");
        assertFalse(mana.isInfinite());
    }

    @Test
    void suggestionsFollowTheArgumentBeingTyped() {
        ChatCommandExecutor executor = new ChatCommandExecutor(messages);
        assertEquals(List.of("infinite"), executor.getMatchingCommands("inf"));
        assertEquals(List.of("mana", "runes", "stamina"), executor.getArgumentSuggestions("infinite", new String[0], ""));
        assertEquals(List.of("runes"), executor.getArgumentSuggestions("infinite", new String[0], "r"));
        assertEquals(List.of("stamina"), executor.getArgumentSuggestions("infinite", new String[0], "s"));
        assertEquals(List.of("off"), executor.getArgumentSuggestions("infinite", new String[]{"mana"}, "of"));
    }

    @Test
    void tabCompletesTheTypedLine() {
        ChatCommandExecutor executor = new ChatCommandExecutor(messages);
        ChatInputHandler input = new ChatInputHandler();
        for (char ch : "/infinite st".toCharArray()) {
            input.handleCharInput(ch);
        }
        assertTrue(input.handleTab(executor));
        assertEquals("/infinite stamina", input.getCurrentInput());
    }
}
