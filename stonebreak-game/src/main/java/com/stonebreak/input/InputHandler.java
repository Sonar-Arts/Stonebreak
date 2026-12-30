package com.stonebreak.input;


import com.openmason.engine.input.ActionKeys;
import com.openmason.engine.input.KeyEdges;
import com.openmason.engine.input.MouseButtons;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.player.Player;
import com.stonebreak.ui.characterScreen.CharacterScreen;
import com.stonebreak.ui.chat.ChatSystem;
import com.stonebreak.ui.inventoryScreen.InventoryScreen;
import com.stonebreak.ui.runtime.GameUiInput;

import static com.openmason.engine.input.InputCodes.PRESS;
import static com.openmason.engine.input.InputCodes.REPEAT;

/**
 * Facade for player input. Owns the raw input state and delegates to focused
 * collaborators; Main's window events and the game loop only talk to this
 * class, and UI screens poll it for mouse/key state.
 *
 * Collaborators (all package-private, in this package):
 * <ul>
 *   <li>engine {@link MouseButtons} — which mouse buttons are down</li>
 *   <li>engine {@link KeyEdges} — polled key edge detection, masked by open UI documents (#288)</li>
 *   <li>engine {@link ActionKeys} over {@link GameplayAction} — the gameplay keys as actions (#96)</li>
 *   <li>{@link UiToggleKeyHandler} — Escape/E/C/T/Q UI toggles</li>
 *   <li>{@link GameplayKeyHandler} — movement, flight, abilities, breaking, hotbar keys</li>
 *   <li>{@link DebugKeyHandler} — F1 hide HUD, F2 screenshot, F3–F8 development keys</li>
 *   <li>{@link UiMouseRouter} — click routing to active UI surfaces</li>
 *   <li>{@link WorldMouseHandler} — attack/use clicks that reach the world</li>
 *   <li>{@link ChatInputRouter} — keys routed to an open chat</li>
 *   <li>{@link HotbarSelector} — hotbar slot selection (keys + scroll)</li>
 * </ul>
 */
public class InputHandler {

    private final MouseButtons mouse = new MouseButtons();
    private final KeyEdges keys;
    private final ActionKeys<GameplayAction> actions;
    private final HotbarSelector hotbar = new HotbarSelector();
    private final UiToggleKeyHandler uiToggleKeys;
    private final GameplayKeyHandler gameplayKeys;
    private final DebugKeyHandler debugKeys;
    private final ChatInputRouter chatRouter;
    private final UiMouseRouter mouseRouter;

    /** @param heldKeys the window's held keys ({@code Window.keys()}) */
    public InputHandler(java.lang.foreign.MemorySegment heldKeys) {
        // A key an open UI document owns reads as up, and its edge is spent (#288).
        this.keys = new KeyEdges(heldKeys, key -> GameUiInput.get().masksKey(key));
        this.actions = new ActionKeys<>(GameplayAction.defaults(), keys);
        this.uiToggleKeys = new UiToggleKeyHandler(actions);
        this.gameplayKeys = new GameplayKeyHandler(actions, mouse, hotbar);
        this.debugKeys = new DebugKeyHandler(keys);
        this.chatRouter = new ChatInputRouter(keys);
        this.mouseRouter = new UiMouseRouter(new WorldMouseHandler());
    }

    /**
     * Call when a key-event driven surface (the Focus battle HUD) hands control back to the polled
     * in-game input: toggle keys still held from that surface (the Escape that opened the pause
     * menu, the E that confirmed "Explore arena") are ignored until released, instead of firing
     * again as a fresh press on the next poll.
     */
    public void suppressHeldUiToggleKeys() {
        uiToggleKeys.suppressUntilReleased();
    }

    /** Per-frame polled input, called from the game loop. */
    public void handleInput(Player player) {
        if (player == null) {
            return;
        }

        try {
            // An open chat owns all input; its own key/char callbacks handle everything.
            ChatSystem chatSystem = Game.getInstance().getChatSystem();
            if (chatSystem != null && chatSystem.isOpen()) {
                player.getArcanistAbilities().releaseHeldKeys(); // typing puts a held flame out
                return;
            }

            // System-level toggles first, as they might change the active UI.
            uiToggleKeys.pollEscape();
            uiToggleKeys.pollInventoryToggle();
            uiToggleKeys.pollCharacterToggle();
            uiToggleKeys.pollRunePouchToggle();
            gameplayKeys.pollClassAbilityKeys(player);
            uiToggleKeys.pollChatOpen();
            uiToggleKeys.pollItemDrop();
            debugKeys.poll();

            // Movement and world actions only while actually playing: the in-game screens' documents take
            // their own pointer input (#298-#301).
            if (Game.getInstance().getState() == GameState.PLAYING) {
                gameplayKeys.processPlaying(player);
            }
        } catch (Exception e) {
            System.err.println("Error processing input: " + e.getMessage());
        }
    }

    /** A mouse button event (wired in Main). */
    public void processMouseButton(int button, int action, int mods) {
        // Record raw state first so screens polling this frame see the event,
        // then route it to whichever UI surface (or the world) should react.
        mouse.onButton(button, action);
        mouseRouter.route(button, action);
    }

    /** A scroll event: chat/screen scrolling first, else hotbar cycling. */
    public void handleScroll(double yOffset) {
        Game game = Game.getInstance();
        ChatSystem chatSystem = game.getChatSystem();
        if (chatSystem != null && chatSystem.isOpen()) {
            chatSystem.handleScroll(yOffset);
            return;
        }

        // An open inventory or character sheet keeps the hotbar from cycling (the
        // character sheet's document takes the wheel).
        InventoryScreen inventoryScreen = game.getInventoryScreen();
        if (inventoryScreen != null && inventoryScreen.isVisible()) {
            return;
        }
        CharacterScreen characterScreen = game.getCharacterScreen();
        if (characterScreen != null && characterScreen.isVisible()) {
            return;
        }

        if (game.getState() != GameState.PLAYING) {
            return;
        }
        hotbar.cycle(yOffset);
    }

    /**
     * Forgets which mouse buttons are down. Called when the game state
     * transitions back to PLAYING so clicks consumed by a menu (e.g. the pause
     * menu's Resume button) don't leak into gameplay as attacks/block breaking.
     */
    public void clearMouseButtonStates() {
        mouse.clear();
    }

    // ── Key/char callback routing ────────────────────────────────────────

    /** Routes character input to whichever text consumer is active (chat). */
    public void handleCharacterInput(char character) {
        Game game = Game.getInstance();

        ChatSystem chatSystem = game.getChatSystem();
        if (chatSystem != null && chatSystem.isOpen()) {
            chatSystem.handleCharInput(character);
        }
    }

    /** Routes key events to whichever text consumer is active (chat). */
    public void handleKeyInput(int key, int action, int mods) {
        Game game = Game.getInstance();

        ChatSystem chatSystem = game.getChatSystem();
        if (chatSystem != null && chatSystem.isOpen()) {
            chatRouter.handleKeyInput(chatSystem, key, action);
        }
    }
}
