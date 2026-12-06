package com.stonebreak.ui.runes;

import com.stonebreak.ui.runtime.screens.DocumentScreen;
import com.stonebreak.ui.runtime.screens.DocumentScreenHost;
import com.stonebreak.ui.runtime.screens.PresentedDocument;

/**
 * The Runes screen as the shipped UI document {@code screens/runes.omui}, bound to the
 * {@code stonebreak:runes} contract ({@link com.stonebreak.ui.runtime.contracts.RuneContracts}).
 * Its code-behind maps clicks to that contract's actions; no rune rule lives in the document.
 */
public final class RuneDocument extends PresentedDocument implements RuneScreen.Presentation {

    public static final String ID = "runes";

    public RuneDocument(DocumentScreenHost host) {
        super(ID, host, DocumentScreen.Options.screen());
    }
}
