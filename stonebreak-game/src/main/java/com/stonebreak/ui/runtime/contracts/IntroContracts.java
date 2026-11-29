package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.ui.data.ActionSpec;
import com.openmason.engine.ui.data.DataCell;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.stonebreak.ui.startupIntro.IntroVideo;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The startup intro ({@code stonebreak:screen.intro} 2): root {@code intro} with the film's {@code time}
 * (seconds since it started, also the document's {@code intro} clock), {@code duration} (seconds) and
 * {@code phase} ({@code playing}, {@code complete}); action {@code stonebreak:screen.intro.skip} (Esc,
 * Space, Enter or a left press). The game's {@link IntroVideo} is the timeline: the document only presents
 * it through the {@code stonebreak:intro-video} provider. Version 2 replaced the procedural intro's
 * {@code reveal}/{@code fade}/{@code scale}/{@code logo} with the pre-rendered film.
 */
public final class IntroContracts {

    public static final HostContract INTRO = HostContract.of("stonebreak:screen.intro", 2);

    public static final DataType.Obj TYPE = DataType.object("time", DataType.number(),
        "duration", DataType.number(), "phase", DataType.string());

    /** The game behind the intro. */
    public interface Services {
        /** The showing intro's film, or null. */
        default IntroVideo introVideo() {
            return null;
        }

        /** Skips to the main menu; null on success or why it refused. */
        default String introSkip() {
            return "no intro is showing";
        }
    }

    private final Services services;
    private final DataCell cell;
    private UiValue last;

    public IntroContracts(UiHost ui, Services services) {
        this.services = services;
        cell = ui.data().register("intro", new DataCell(TYPE, value(null)), INTRO);
        ui.actions().register(ActionSpec.of(INTRO.id() + ".skip", INTRO, null, DataType.ANY), (args, ctx) -> {
            String problem = services.introSkip();
            return problem == null ? CompletableFuture.completedFuture(UiValue.NULL)
                : CompletableFuture.failedFuture(new IllegalStateException(problem));
        });
    }

    /** UI thread: every frame the intro runs (its time changes every frame). */
    public void poll() {
        UiValue v = value(services.introVideo());
        if (!v.equals(last)) {
            last = v;
            cell.set(v);
        }
    }

    static UiValue.Obj value(IntroVideo v) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        m.put("time", SettingsContract.exact(v == null ? 0f : (float) v.time()));
        m.put("duration", SettingsContract.exact(v == null ? 0f : (float) v.duration()));
        m.put("phase", UiValue.of(v == null ? IntroVideo.Phase.PLAYING.wire() : v.phase().wire()));
        return new UiValue.Obj(m);
    }
}
