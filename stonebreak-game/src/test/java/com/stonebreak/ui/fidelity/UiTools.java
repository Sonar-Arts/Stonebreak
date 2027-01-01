package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.data.UiAuthoring;
import com.openmason.engine.ui.data.UiValue;

/**
 * The checks an editor runs on documents, hosts and scripts ({@code mua_call}, mason/ui_author.h; the operations are in
 * OpenMason's {@code native/ui_author/src/*_ops.cpp}). The game itself needs none of them. Not a test class.
 */
public final class UiTools {

    private UiTools() {
    }

    /** @throws IllegalArgumentException when the operation refuses its arguments */
    public static UiValue ask(String operation, UiValue... args) {
        return UiAuthoring.ask(operation, args);
    }
}
