package com.stonebreak.ui.startupIntro;

import com.openmason.engine.audio.SoundSystem;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;

import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/**
 * The Sonar Arts intro: the pre-rendered film ({@link IntroVideo}) with its soundtrack, then the hand-off
 * to the terrain model's setup screen or the main menu. Esc, Space, Enter or a left press skip it.
 *
 * <p>The film and the soundtrack run on one clock: the wall time since the first update, so a slow frame
 * (shader compiles, the first decode) never pulls the picture out of step with the audio. The film is
 * opened off the main thread (the decoder counts its frames once, ~0.75 s); the screen stays black and the
 * clock waits until it is ready. Without the native video decoder or the film the intro is skipped (logged).
 *
 * <p>The shipped document {@code screens/intro.omui} ({@link IntroDocument}, the STARTUP_INTRO state
 * screen) shows it through the {@code stonebreak:intro-video} provider.
 */
public final class SonarArtsIntroScreen {

    /** The shipped document: {@code screens/intro.omui}. */
    public static final String DOCUMENT_ID = "intro";

    /** Dev: {@code -Dstonebreak.skip_intro=true} goes straight to the next screen (tests, benchmarks, captures). */
    private static final boolean SKIP = Boolean.getBoolean("stonebreak.skip_intro");

    static final String SOUND_NAME = "SonarArtsIntro";
    /** The soundtrack's fade when the intro is skipped. */
    static final float SKIP_FADE_SECONDS = 0.35f;

    private final CompletableFuture<IntroVideo.Frames> loading;
    private IntroVideo video;
    private final LongSupplier clock;
    private final Runnable handOff;
    private boolean soundRegistered;
    private long voice;
    private long startNanos = -1;
    private boolean finished;

    public SonarArtsIntroScreen() {
        this(SKIP ? CompletableFuture.completedFuture(null) : CompletableFuture.supplyAsync(IntroVideo::openShipped),
            System::nanoTime, SonarArtsIntroScreen::enterNextScreen);
        if (!SKIP) registerSound();
    }

    /** Tests: a given film, clock and hand-off; no audio. */
    SonarArtsIntroScreen(IntroVideo video, LongSupplier clock, Runnable handOff) {
        this((CompletableFuture<IntroVideo.Frames>) null, clock, handOff);
        this.video = video;
    }

    private SonarArtsIntroScreen(CompletableFuture<IntroVideo.Frames> loading, LongSupplier clock, Runnable handOff) {
        this.loading = loading;
        this.clock = clock;
        this.handOff = handOff;
    }

    private void registerSound() {
        SoundSystem sound = SoundSystem.getInstance();
        if (sound == null) return;
        try {
            com.stonebreak.audio.GameSoundLoader.load(sound, SOUND_NAME, IntroVideo.AUDIO_RESOURCE);
            soundRegistered = sound.isSoundLoaded(SOUND_NAME);
        } catch (Throwable t) {
            // The soundtrack is cosmetic: no audio device or a missing resource plays the film silently.
            System.err.println("[SonarIntro] Failed to load the intro soundtrack: " + t.getMessage());
        }
    }

    private void startSound() {
        if (!soundRegistered) return;
        SoundSystem sound = SoundSystem.getInstance();
        if (sound != null) {
            voice = sound.play(SOUND_NAME, SoundSystem.BUS_MUSIC, 1f, 1f, false, false, 100, 0, 0, 0);
        }
    }

    private void stopSound(float fadeSeconds) {
        if (voice != 0) {
            SoundSystem sound = SoundSystem.getInstance();
            if (sound != null) {
                sound.stopVoice(voice, fadeSeconds);
            }
        }
        voice = 0;
    }

    /** The intro's film and timeline (what the intro document and its provider show); null while it opens. */
    public IntroVideo video() {
        return video;
    }

    /** Advances the intro; once the film is open the first call starts it and its soundtrack. */
    public void update(float deltaTime) {
        if (finished) return;
        if (SKIP && video == null) { // a film given by a test still plays
            finish();
            return;
        }
        if (video == null) {
            if (!loading.isDone()) return; // still opening: black screen, clock not started
            video = new IntroVideo(loading.join()); // openShipped never throws: null = no film
        }
        long now = clock.getAsLong();
        if (startNanos < 0) {
            startNanos = now;
            startSound();
        }
        if (video.seek((now - startNanos) / 1e9)) {
            finish();
        }
    }

    public void skipToMainMenu() {
        if (finished) return;
        stopSound(SKIP_FADE_SECONDS);
        finish();
    }

    private void finish() {
        finished = true;
        if (video != null) {
            video.complete();
        } else if (loading != null) {
            loading.thenAccept(f -> { if (f != null) f.close(); }); // skipped while still opening
        }
        voice = 0; // a film that ran to its end has already faded its own soundtrack out
        handOff.run();
    }

    /** The terrain model's first-launch setup (or an update) gets its own screen; otherwise the main menu. */
    private static void enterNextScreen() {
        boolean setup = com.stonebreak.world.generation.diffusion.tgmpipe.ModelSetup.getInstance().shouldShowScreen();
        Game.getInstance().setState(setup ? GameState.MODEL_SETUP : GameState.MAIN_MENU);
    }

    public boolean isComplete() {
        return finished;
    }
}
