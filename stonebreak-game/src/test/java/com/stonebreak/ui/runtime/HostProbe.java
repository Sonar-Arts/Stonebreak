package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.data.DataState;
import com.openmason.engine.ui.data.UiHost;
import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiContent;
import com.openmason.engine.ui.runtime.UiDocument;
import com.openmason.engine.ui.runtime.UiDocuments;
import com.openmason.engine.ui.runtime.UiDocumentView;
import com.openmason.engine.ui.runtime.Wire;
import com.stonebreak.ui.fidelity.DocumentParts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * An empty document open on a host, for tests that run the host's actions and read its data as a document does. What a
 * script of that document would see is what these methods answer. Not a test class.
 */
public final class HostProbe implements AutoCloseable {

    /** Where an action call stands. */
    public enum State { PENDING, SUCCEEDED, FAILED, CANCELLED, REJECTED }

    /** @param error why it did not succeed, else null */
    public record Call(long id, State state, UiValue result, String error) {
    }

    /** A call or read that does not fit the document's contracts; {@code code} is e.g. {@code CAPABILITY_MISSING}. */
    public static final class Refused extends RuntimeException {
        private final String code;

        Refused(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final UiDocumentView view;
    private final UiHost host; // kept for as long as the document is on it
    private final Map<Integer, BiConsumer<DataState, List<UiValue>>> watches = new HashMap<>();

    private HostProbe(UiHost host, String documentId, Map<String, UiValue> contracts) {
        this.host = host;
        List<UiValue> declared = contracts.entrySet().stream()
            .map(c -> (UiValue) DocumentParts.object("id", UiValue.of(c.getKey()), "version", c.getValue())).toList();
        try (UiDocument document = UiDocument.json(UiContent.EMPTY, DocumentParts.json(DocumentParts.object(
            "manifest", DocumentParts.object("documentId", UiValue.of(documentId), "hostApis", new UiValue.Arr(declared)),
            "document", DocumentParts.object("root", DocumentParts.node("root", "Box", Map.of(), Map.of(), List.of())))),
            false)) {
            view = UiDocuments.open(document, UiDocuments.Options.of(null, Map.of())); // undeclared contracts are the test's
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        view.instance().answer("watched", v -> {
            watches.get(Wire.whole(Wire.item(v, 0))).accept(DataState.read(Wire.item(v, 1)), Wire.items(Wire.item(v, 2)));
            return null;
        });
        UiDocuments.bind(view, host);
    }

    /** A document that declares every contract of the host. */
    public static HostProbe on(UiHost host, String documentId) {
        return new HostProbe(host, documentId, offered(host));
    }

    /** A document that declares only {@code contracts}, at the host's versions. */
    public static HostProbe on(UiHost host, String documentId, Set<String> contracts) {
        Map<String, UiValue> declared = new HashMap<>(offered(host));
        declared.keySet().retainAll(contracts);
        return new HostProbe(host, documentId, declared);
    }

    private static Map<String, UiValue> offered(UiHost host) {
        return Wire.fields(Wire.get(host.describe(), "hostApis"));
    }

    /**
     * Calls an action as the element {@code site} of the document. {@code args} null: none.
     *
     * @throws Refused when the call does not fit the contract
     */
    public Call invoke(String action, UiValue.Obj args, String site) {
        return call(view.instance().call("invoke", UiValue.of(action), args == null ? UiValue.Obj.EMPTY : args,
            UiValue.of(site), UiValue.of("SCRIPT")));
    }

    /** What the document reads at {@code path}, edits in progress included. */
    public DataState read(String path) {
        return DataState.read(view.instance().call("read", UiValue.of(path)));
    }

    /** @throws Refused when the document does not declare the contract of the path's root */
    public void requireDeclared(String path, String site) {
        checked(view.instance().call("require_declared", UiValue.of(path), UiValue.of(site), UiValue.of("SCRIPT")));
    }

    /** Stages an edit. @return what is wrong with it, null when it was accepted */
    public String stage(String path, UiValue value, String site) {
        return Wire.text(view.instance().call("stage", UiValue.of(path), value, UiValue.of(site), UiValue.of("BINDING")));
    }

    /** Applies the staged edits of {@code root}; null when there are none. */
    public Call applyEdits(String root, String site) {
        UiValue v = view.instance().call("apply_edits", UiValue.of(root), UiValue.of(site), UiValue.of("BINDING"));
        return v == UiValue.NULL ? null : call(v);
    }

    /** Roots with staged edits. */
    public List<String> dirtyRoots() {
        return Wire.list(view.instance().call("dirty_roots"), Wire::text);
    }

    /**
     * Hears every change at {@code path}: the new state and the single edits that led there, {@code ["insert", index, item]},
     * {@code ["remove", index]}, {@code ["update", index, item]}, {@code ["move", from, to]} (none when the value was replaced).
     *
     * @return whether it watches; false when the document may not see the root, or there is none
     */
    public boolean watch(String path, BiConsumer<DataState, List<UiValue>> changed) {
        int id = watches.size() + 1;
        watches.put(id, changed);
        int before = watching();
        view.instance().call("watch", UiValue.of(path), UiValue.of(id));
        return watching() > before;
    }

    /** Ids of the actions the document still waits for. */
    public List<String> pendingActions() {
        return Wire.list(view.instance().call("pending_actions"), Wire::text);
    }

    private int watching() {
        return Wire.whole(Wire.item(view.instance().call("watch_count"), 0));
    }

    private static Call call(UiValue v) {
        checked(v);
        State state = State.valueOf(Wire.text(Wire.item(v, 1)));
        return new Call((long) Wire.number(Wire.item(v, 0)), state, state == State.SUCCEEDED ? Wire.item(v, 2) : null,
            state == State.PENDING || state == State.SUCCEEDED ? null : Wire.text(Wire.item(v, 3)));
    }

    private static void checked(UiValue v) {
        String code = Wire.text(Wire.get(v, "error"));
        if (code != null) {
            throw new Refused(code, Wire.text(Wire.get(v, "message")));
        }
    }

    /** The member of a root's {@code value} at {@code path}, which begins with the root's name; null when absent. */
    public static UiValue at(UiValue value, String path) {
        String[] names = path.split("\\.");
        UiValue v = value;
        for (int i = 1; i < names.length; i++) {
            v = v instanceof UiValue.Obj o ? o.get(names[i]) : null;
        }
        return v;
    }

    @Override
    public void close() {
        view.close();
    }
}
