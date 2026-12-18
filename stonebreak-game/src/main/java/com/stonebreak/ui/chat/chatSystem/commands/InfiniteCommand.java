package com.stonebreak.ui.chat.chatSystem.commands;

import com.stonebreak.core.Game;
import com.stonebreak.player.Player;
import com.stonebreak.ui.chat.chatSystem.ChatMessageManager;
import com.stonebreak.ui.chat.chatSystem.commands.util.ChatColors;
import com.stonebreak.ui.chat.chatSystem.commands.util.CommandValidator;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Gives the player infinite mana, stamina or runes. Each is switched on its own, so any of them can
 * be on at once. Runs on the client, which owns all three. Lasts until turned off or the player
 * leaves the world.
 *
 * Usage: /infinite &lt;mana|runes|stamina&gt; [on|off]   (no on/off toggles)
 */
public class InfiniteCommand implements ChatCommand {

    /** What can be made infinite, named as the player types it. */
    private enum Resource {
        MANA(p -> p.getManaController().isInfinite(), (p, on) -> p.getManaController().setInfinite(on)),
        RUNES(p -> p.getRunePouch().isInfinite(), (p, on) -> p.getRunePouch().setInfinite(on)),
        STAMINA(p -> p.getStaminaController().isInfinite(), (p, on) -> p.getStaminaController().setInfinite(on));

        private final Predicate<Player> isInfinite;
        private final BiConsumer<Player, Boolean> setInfinite;

        Resource(Predicate<Player> isInfinite, BiConsumer<Player, Boolean> setInfinite) {
            this.isInfinite = isInfinite;
            this.setInfinite = setInfinite;
        }

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** The resource called {@code name} in any case, or null. */
        static Resource parse(String name) {
            for (Resource r : values()) if (r.label().equalsIgnoreCase(name)) return r;
            return null;
        }
    }

    private static final List<String> RESOURCES = Arrays.stream(Resource.values()).map(Resource::label).toList();
    private static final String SYNTAX = "/infinite <" + String.join("|", RESOURCES) + "> [on|off]";

    @Override
    public void execute(String[] args, ChatMessageManager messageManager) {
        if (!CommandValidator.validateCheatCommand(messageManager)) {
            return;
        }
        apply(args, Game.getPlayer(), messageManager);
    }

    /** The command past its cheat check. */
    static void apply(String[] args, Player player, ChatMessageManager messageManager) {
        Resource resource = args.length >= 1 && args.length <= 2 ? Resource.parse(args[0]) : null;
        if (resource == null) {
            showUsage(messageManager);
            return;
        }
        boolean enable;
        switch (args.length == 2 ? args[1].toLowerCase(Locale.ROOT) : "") {
            case "" -> enable = !resource.isInfinite.test(player);
            case "on" -> enable = true;
            case "off" -> enable = false;
            default -> {
                showUsage(messageManager);
                return;
            }
        }
        resource.setInfinite.accept(player, enable);
        messageManager.addMessage("Infinite " + resource.label() + (enable ? " enabled!" : " disabled!"),
                enable ? ChatColors.GREEN : ChatColors.ORANGE);
    }

    private static void showUsage(ChatMessageManager messageManager) {
        messageManager.addMessage("Usage: " + SYNTAX, ChatColors.YELLOW);
    }

    @Override
    public String getName() {
        return "infinite";
    }

    @Override
    public String getDescription() {
        return "Never run out of mana, runes or stamina (" + SYNTAX + ")";
    }

    @Override
    public boolean requiresCheats() {
        return true;
    }

    @Override
    public List<String> getAutocompleteSuggestions(String[] args, String currentArg) {
        List<String> options = switch (args.length) {
            case 0 -> RESOURCES;
            case 1 -> List.of("on", "off");
            default -> List.of();
        };
        String prefix = currentArg == null ? "" : currentArg.toLowerCase(Locale.ROOT);
        return options.stream().filter(s -> s.startsWith(prefix)).toList();
    }
}
