package com.stonebreak.input;

import com.openmason.engine.input.KeyEdges;

import com.stonebreak.ui.chat.ChatSystem;

import static com.openmason.engine.input.InputCodes.KEY_BACKSPACE;
import static com.openmason.engine.input.InputCodes.KEY_C;
import static com.openmason.engine.input.InputCodes.KEY_ENTER;
import static com.openmason.engine.input.InputCodes.KEY_ESCAPE;
import static com.openmason.engine.input.InputCodes.KEY_LEFT_CONTROL;
import static com.openmason.engine.input.InputCodes.KEY_RIGHT_CONTROL;
import static com.openmason.engine.input.InputCodes.KEY_T;
import static com.openmason.engine.input.InputCodes.KEY_TAB;
import static com.openmason.engine.input.InputCodes.KEY_V;
import static com.openmason.engine.input.InputCodes.PRESS;
import static com.openmason.engine.input.InputCodes.REPEAT;

/**
 * Key input routed to an open chat: the chat key switch
 * (backspace/enter/escape/copy/paste/tab-complete). The chat document takes
 * the chat's pointer input.
 */
final class ChatInputRouter {

    private final KeyEdges keys;

    ChatInputRouter(KeyEdges keys) {
        this.keys = keys;
    }

    /** Handles key input while chat is open (the chat swallows everything else). */
    void handleKeyInput(ChatSystem chatSystem, int key, int action) {
        if (action != PRESS && action != REPEAT) {
            return;
        }
        switch (key) {
            case KEY_BACKSPACE -> chatSystem.handleBackspace();
            case KEY_ENTER -> chatSystem.handleEnter();
            case KEY_ESCAPE -> chatSystem.closeChat();
            case KEY_V -> {
                if (isCtrlDown()) {
                    chatSystem.handlePaste();
                }
            }
            case KEY_C -> {
                if (isCtrlDown()) {
                    chatSystem.handleCopy();
                }
            }
            case KEY_T -> {
                // T does nothing when chat is already open.
            }
            case KEY_TAB -> chatSystem.handleTab();
        }
    }

    private boolean isCtrlDown() {
        return keys.isDown(KEY_LEFT_CONTROL) || keys.isDown(KEY_RIGHT_CONTROL);
    }
}
