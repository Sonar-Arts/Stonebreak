package com.stonebreak.ui.debug;

import com.stonebreak.network.packet.world.GoblinWatchS2C;

import java.util.ArrayList;
import java.util.List;

/**
 * The client's copy of the goblin watch (`/goblins`, {@link GoblinWatchS2C}): while it is on, the
 * F3 overlay switches to its goblin view — these cards and a small FPS readout, nothing else
 * ({@link com.stonebreak.ui.DebugOverlay}). Camps stack on the left, campless bands on the right.
 *
 * <p>Written by the packet handler, read by the overlay: each update swaps in a fresh, never-changed
 * card list, so the overlay compares by identity.
 */
public final class GoblinWatchView {

    private static volatile List<DebugCard> cards;

    private GoblinWatchView() {
    }

    /** Takes in an update from the server: new cards, or the view turned off. */
    public static void apply(GoblinWatchS2C packet) {
        if (packet == null || !packet.active()) {
            cards = null;
            return;
        }
        cards = toCards(packet.cards());
    }

    /** Whether the goblin view is on. */
    public static boolean active() {
        return cards != null;
    }

    /** The goblin cards to show (empty while the view is off). */
    public static List<DebugCard> cards() {
        List<DebugCard> c = cards;
        return c == null ? List.of() : c;
    }

    /** Turns the view off locally — the world was left. */
    public static void clear() {
        cards = null;
    }

    static List<DebugCard> toCards(List<GoblinWatchS2C.Card> in) {
        List<DebugCard> out = new ArrayList<>(in.size());
        int n = 0;
        for (GoblinWatchS2C.Card c : in) {
            DebugCard.Column column = c.title().startsWith("Band") ? DebugCard.Column.RIGHT : DebugCard.Column.LEFT;
            DebugCard card = new DebugCard("goblins-" + n++, c.title(), column);
            for (GoblinWatchS2C.Row r : c.rows()) {
                if (r.section()) {
                    card.section(r.label());
                } else {
                    card.row(r.label(), r.value(), tone(r.tone()));
                }
            }
            out.add(card);
        }
        return List.copyOf(out);
    }

    private static DebugCard.Tone tone(int wire) {
        DebugCard.Tone[] all = DebugCard.Tone.values();
        return wire >= 0 && wire < all.length ? all[wire] : DebugCard.Tone.NORMAL;
    }
}
