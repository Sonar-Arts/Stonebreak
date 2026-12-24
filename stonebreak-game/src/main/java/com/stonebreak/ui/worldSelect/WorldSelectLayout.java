package com.stonebreak.ui.worldSelect;

/**
 * Single source of truth for world-select screen geometry: the UI host's
 * {@code stonebreak:screen.world-select} root publishes it to the document.
 *
 * Coordinates are computed lazily for a given (windowWidth, windowHeight)
 * pair via {@link #compute(int, int)}.
 */
public final class WorldSelectLayout {

    public static final int ITEMS_PER_PAGE = 8;

    public static final float ITEM_HEIGHT = 56f;
    public static final float LIST_WIDTH = 720f;

    public static final float PANEL_PADDING = 24f;



    /** Info card shown while the cursor rests on a world row. */
    public static final float CARD_WIDTH = 342f;
    public static final float CARD_HEIGHT = 256f;
    /** Overlap between the anchor row and the card, so the cursor never crosses a gap. */
    public static final float CARD_OVERLAP = 8f;
    /** Indent of the card's left edge from the list's, lining it up under the world name. */
    public static final float CARD_INDENT = 36f;
    /** Keep-out margin from the window edges. */
    public static final float CARD_MARGIN = 8f;

    // Scaled instance dimensions (read these instead of the static constants at render/hit-test time)
    public final float itemHeight;
    public final float listWidth;
    public final float listHeight;
    public final float panelWidth;
    public final float panelPadding;
    public final float cardWidth;
    public final float cardHeight;
    public final float uiScale;

    public final int windowWidth;
    public final int windowHeight;
    public final float centerX;
    public final float titleY;
    public final float subtitleY;
    public final float panelX;
    public final float panelY;
    public final float listX;
    public final float listY;



    private WorldSelectLayout(int width, int height) {
        float s = com.stonebreak.config.Settings.getInstance().getUiScale();

        // Compute scaled dimensions from the base constants
        this.itemHeight        = ITEM_HEIGHT         * s;
        this.listWidth         = LIST_WIDTH          * s;
        this.listHeight        = this.itemHeight     * ITEMS_PER_PAGE;
        this.panelPadding      = PANEL_PADDING       * s;
        this.panelWidth        = this.listWidth      + this.panelPadding * 2f;
        this.cardWidth          = CARD_WIDTH          * s;
        this.cardHeight         = CARD_HEIGHT         * s;
        this.uiScale            = s;

        this.windowWidth = width;
        this.windowHeight = height;
        this.centerX = width / 2f;

        this.titleY = Math.max(72f * s, height * 0.11f);
        this.subtitleY = titleY + 38f * s;

        this.panelX = centerX - panelWidth / 2f;
        this.panelY = subtitleY + 28f * s;

        this.listX = panelX + panelPadding;
        this.listY = panelY + panelPadding;
    }

    public static WorldSelectLayout compute(int width, int height) {
        return new WorldSelectLayout(width, height);
    }

    /**
     * Bounds of the hover info card anchored to a row, where {@code visibleRow} is the
     * row's 0-based position on the current page (world index minus scroll offset).
     *
     * <p>The card hangs below the row and overlaps it slightly so the cursor can travel
     * from row to card without passing over anything else, and flips above the row when
     * there is not enough space below.
     */
    public SectionBounds cardBounds(int visibleRow) {
        float rowTop = listY + visibleRow * itemHeight;
        float rowBottom = rowTop + itemHeight;
        float margin = CARD_MARGIN * uiScale;

        float x = clamp(listX + CARD_INDENT * uiScale, margin, windowWidth - cardWidth - margin);

        float overlap = CARD_OVERLAP * uiScale;
        float y = rowBottom - overlap;
        if (y + cardHeight > windowHeight - margin) {
            y = rowTop + overlap - cardHeight;
        }
        y = clamp(y, margin, Math.max(margin, windowHeight - cardHeight - margin));

        return new SectionBounds(x, y, cardWidth, cardHeight);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(value, max));
    }
}
