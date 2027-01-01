package com.stonebreak.ui.fidelity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiContent;
import com.openmason.engine.ui.runtime.UiDocument;
import com.openmason.engine.ui.runtime.UiDocumentInstance;
import com.openmason.engine.ui.runtime.UiDocuments;
import com.stonebreak.ui.runtime.GameUiAssets;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * UI documents that tests put together: each part as its JSON file in an {@code .omui} has it ({@link UiDocument#json}).
 * {@code document(id, node("root", "Box", props, style, List.of(node(...))))}. Not a test class.
 */
public final class DocumentParts {

    private DocumentParts() {
    }

    /** An object from name, value pairs, in that order; a pair whose value is null is left out. */
    public static UiValue.Obj object(Object... pairs) {
        Map<String, UiValue> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                out.put((String) pairs[i], (UiValue) pairs[i + 1]);
            }
        }
        return new UiValue.Obj(out);
    }

    /** A list of texts. */
    public static UiValue texts(String... values) {
        return new UiValue.Arr(Stream.of(values).map(v -> (UiValue) UiValue.of(v)).toList());
    }

    public static UiValue.Obj node(String id, String type, Map<String, UiValue> props, Map<String, UiValue> style,
                                   List<UiValue.Obj> children) {
        return object("id", UiValue.of(id), "type", UiValue.of(type), "props", new UiValue.Obj(props),
            "style", new UiValue.Obj(style), "children", new UiValue.Arr(List.copyOf(children)));
    }

    /**
     * {@code node} with one more member: {@code "name"} (a text), {@code "classes"} ({@link #texts}), {@code "dataSource"} (a path),
     * {@code "bindings"} (a list of {@link #binding}), {@code "events"}.
     */
    public static UiValue.Obj with(UiValue.Obj node, String member, UiValue value) {
        Map<String, UiValue> out = new LinkedHashMap<>(node.fields());
        out.put(member, value);
        return new UiValue.Obj(out);
    }

    /** A one-way binding of {@code target} ({@code prop:text}, {@code style:opacity}) to {@code path}. */
    public static UiValue.Obj binding(String target, String path) {
        return object("target", UiValue.of(target), "path", UiValue.of(path));
    }

    /** {@code {id, version}} rows: what a manifest's {@code hostApis} or {@code providers} lists. */
    public static UiValue requirements(Map<String, Integer> versions) {
        return new UiValue.Arr(versions.entrySet().stream()
            .map(v -> (UiValue) object("id", UiValue.of(v.getKey()), "version", UiValue.of(v.getValue()))).toList());
    }

    /** The running document of a screen that no host has: for tests that only need its elements. */
    public static UiDocumentInstance instance(UiDocument document) {
        return UiDocuments.open(document, UiDocuments.Options.of(null, Map.of())).instance();
    }

    /** A screen that needs nothing of its host. */
    public static UiDocument document(String id, UiValue.Obj root) throws IOException {
        return document(object("documentId", UiValue.of(id)), object("root", root), Map.of());
    }

    /**
     * @param manifest {@code {documentId, hostApis: [{id, version, optional?}], ...}}
     * @param document {@code {root, styles: [sheet ids]?}}
     * @param parts    by what an archive calls them: {@code styles: {id: sheet}}, {@code scripts: {id: source}},
     *                 {@code animations}, {@code stateMachines}, {@code graphs}, {@code dependencies}
     */
    public static UiDocument document(UiValue.Obj manifest, UiValue.Obj document, Map<String, UiValue> parts)
            throws IOException {
        return document(GameUiAssets.CONTENT, manifest, document, parts, false);
    }

    /** @param exported as a game ships it, its shared assets resolved, instead of as its author has it */
    public static UiDocument document(UiContent content, UiValue.Obj manifest, UiValue.Obj document,
                                      Map<String, UiValue> parts, boolean exported) throws IOException {
        Map<String, UiValue> all = new LinkedHashMap<>();
        all.put("manifest", manifest);
        all.put("document", document);
        all.putAll(parts);
        return UiDocument.json(content, json(new UiValue.Obj(all)), exported);
    }

    /** The value of a JSON text. */
    public static UiValue parse(String json) throws IOException {
        return value(new ObjectMapper().readTree(json));
    }

    private static UiValue value(JsonNode node) {
        if (node.isObject()) {
            Map<String, UiValue> out = new LinkedHashMap<>();
            node.fields().forEachRemaining(f -> out.put(f.getKey(), value(f.getValue())));
            return new UiValue.Obj(out);
        }
        if (node.isArray()) {
            List<UiValue> out = new ArrayList<>();
            node.forEach(n -> out.add(value(n)));
            return new UiValue.Arr(out);
        }
        return node.isTextual() ? UiValue.of(node.asText()) : node.isNumber() ? UiValue.of(node.asDouble())
            : node.isBoolean() ? UiValue.of(node.asBoolean()) : UiValue.NULL;
    }

    /** {@code value} as JSON text: two spaces an indent, members in the value's order. */
    public static String json(UiValue value) {
        StringBuilder out = new StringBuilder();
        write(value, "\n", out);
        return out.toString();
    }

    private static void write(UiValue value, String line, StringBuilder out) {
        switch (value) {
            case UiValue.Null _ -> out.append("null");
            case UiValue.Bool b -> out.append(b.value());
            case UiValue.Num n -> out.append(n.isIntegral() ? Long.toString((long) n.value()) : Double.toString(n.value()));
            case UiValue.Str s -> text(s.value(), out);
            case UiValue.Arr a -> {
                String before = "[";
                for (UiValue item : a.items()) {
                    out.append(before).append(line).append("  ");
                    write(item, line + "  ", out);
                    before = ",";
                }
                out.append(a.items().isEmpty() ? "[]" : line + "]");
            }
            case UiValue.Obj o -> {
                String before = "{";
                for (Map.Entry<String, UiValue> f : o.fields().entrySet()) {
                    text(f.getKey(), out.append(before).append(line).append("  "));
                    write(f.getValue(), line + "  ", out.append(": "));
                    before = ",";
                }
                out.append(o.isEmpty() ? "{}" : line + "}");
            }
        }
    }

    private static void text(String s, StringBuilder out) {
        out.append('"');
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < ' ') {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        out.append('"');
    }
}
