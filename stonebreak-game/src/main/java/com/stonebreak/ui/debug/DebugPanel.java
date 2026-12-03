package com.stonebreak.ui.debug;

import java.util.List;

/**
 * A source of F3 debug overlay cards. Implementations gather their numbers and return freshly
 * built {@link DebugCard}s (empty cards are left out by the overlay); the overlay decides how often
 * to rebuild each panel, the document where each card goes.
 */
public interface DebugPanel {

    /** Gathers current values and builds this panel's cards, in display order. */
    List<DebugCard> build();
}
