package com.stonebreak.ui.startupIntro;

import com.stonebreak.ui.runtime.GameUiHost;
import com.stonebreak.ui.runtime.screens.DocumentScreen;
import com.stonebreak.ui.runtime.screens.DocumentScreenHost;
import com.stonebreak.ui.runtime.screens.PresentedDocument;

/**
 * The STARTUP_INTRO state screen as the shipped {@code ui/documents/intro.sbui}: the pre-rendered film
 * through the {@code stonebreak:intro-video} provider plus the skip input. Before each paint it publishes
 * {@code stonebreak:screen.intro} and sets the document's {@code intro} clock to the film's time (the
 * intro's explicit clock: anything animated on it follows the film, never the frame clock).
 */
public final class IntroDocument extends PresentedDocument {

    /** The external UI clock the intro document's animations read. */
    public static final String CLOCK = "intro";

    private final SonarArtsIntroScreen intro;

    public IntroDocument(SonarArtsIntroScreen intro, DocumentScreenHost host) {
        super(SonarArtsIntroScreen.DOCUMENT_ID, host, DocumentScreen.Options.menu());
        this.intro = intro;
    }

    @Override
    public boolean paint(int width, int height) {
        DocumentScreen s = screen();
        if (s == null) {
            return false;
        }
        GameUiHost.get().intro().poll();
        if (s.view() != null) {
            IntroVideo film = intro.video();
            s.view().instance().clocks().set(CLOCK, film == null ? 0 : film.time());
        }
        return super.paint(width, height);
    }
}
