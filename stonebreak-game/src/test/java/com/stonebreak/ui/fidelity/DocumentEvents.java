package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.Wire;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Hears the events of a document, which only its own code-behind does in the game. Not a test class.
 * {@code DocumentEvents.on(el, "KEY_DOWN", e -> { ...; e.stop(); })}
 */
public final class DocumentEvents {

    /** One event at a handler. {@link #get} reads the rest: {@code key, mods, button, dx, dy, text, previous, x, y}. */
    public static final class Event {
        private final UiDocumentInstance ui;
        private final UiValue about;
        private UiValue payload;
        private boolean stopped;

        Event(UiDocumentInstance ui, UiValue about) {
            this.ui = ui;
            this.about = about;
        }

        public UiValue get(String field) {
            return Wire.get(about, field);
        }

        public int number(String field) {
            return Wire.whole(get(field));
        }

        /** Null when it left the document. */
        public UiElement target() {
            return ui.element(get("target"));
        }

        /** Of {@code DRAG_END}: why the drag was cancelled ({@code DISCONNECT, SCREEN_CLOSED, ESCAPE, ...}), null when it was not. */
        public String cancelReason() {
            String word = Wire.text(Wire.get(get("drag"), "reason"));
            return word == null ? null : word.toUpperCase(Locale.ROOT).replace('-', '_');
        }

        /** Nobody after this handler's element hears it, and the game does not either. */
        public void stop() {
            stopped = true;
        }

        /** Of {@code DRAG_START}: what is dragged; without it there is no drag. */
        public void startDrag(UiValue what) {
            payload = what;
        }
    }

    @FunctionalInterface
    public interface Handler {
        void handle(Event event);
    }

    private static final Map<UiDocumentInstance, List<Handler>> HANDLERS = new WeakHashMap<>();

    private DocumentEvents() {
    }

    /** @param type as {@code CLICK, KEY_DOWN, WHEEL, FOCUS_IN, CHANGE, COMMIT, SUBMIT, CANCEL, DRAG_START, DRAG_END} */
    public static void on(UiElement el, String type, Handler handler) {
        listen(el, type, handler, false);
    }

    /** On the way down, before the element the event is for. */
    public static void onTrickleDown(UiElement el, String type, Handler handler) {
        listen(el, type, handler, true);
    }

    /** Whether something is being dragged in the document. */
    public static boolean dragging(UiDocumentInstance ui) {
        return "IN_PROGRESS".equals(Wire.text(Wire.get(ui.call("drag"), "outcome")));
    }

    private static void listen(UiElement el, String type, Handler handler, boolean trickleDown) {
        UiDocumentInstance ui = el.owner();
        List<Handler> handlers = HANDLERS.computeIfAbsent(ui, u -> new ArrayList<>());
        if (handlers.isEmpty()) {
            ui.answer("event", v -> {
                Event e = new Event(ui, v);
                handlers.get(Wire.whole(Wire.get(v, "handler")) - 1).handle(e);
                return Wire.object("stop", UiValue.of(e.stopped), "payload", e.payload);
            });
        }
        handlers.add(handler);
        ui.call("listen", el.handle(), UiValue.of(type.toLowerCase(Locale.ROOT).replace('_', '-')),
            UiValue.of(trickleDown), UiValue.of(handlers.size()));
    }
}
