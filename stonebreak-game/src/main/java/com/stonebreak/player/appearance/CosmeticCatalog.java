package com.stonebreak.player.appearance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The player's appearance slots and the items they take (#459), read from {@code appearance/cosmetics.json} (format
 * {@code stonebreak.cosmetics} 2; 1 is read too). GL-free: the server checks every look against it, the client lists
 * the options and puts the chosen items on bodies. No cosmetic constants live in code.
 *
 * <p>An equipment slot is one of two kinds: a {@link SlotKind#SOCKET} slot hangs a rigid model on a socket of the
 * body (hats, hair, earrings), a {@link SlotKind#GARMENT} slot dresses the body in a skinned garment posed with the
 * wearer's own skeleton (the outfit pieces: shirt, jacket, trousers, ...), hiding the skin it {@code covers}. A slot
 * may name a {@code default} item (what a new look wears) and be {@code required} (it can never be empty).
 */
public final class CosmeticCatalog {

    public static final String RESOURCE = "/appearance/cosmetics.json";
    public static final String FORMAT = "stonebreak.cosmetics";
    /** The item id an equipment slot holds when it is empty. */
    public static final String NONE = "NONE";

    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

    /** A tint slot and its default colour ({@code 0xRRGGBB}). */
    public record Tint(String name, int defaultRgb) {}

    /** How a slot's items are worn. */
    public enum SlotKind {
        /** A rigid model on a socket of the body. */
        SOCKET,
        /** A skinned garment posed with the wearer's skeleton. */
        GARMENT
    }

    /**
     * An equipment slot.
     *
     * @param socket      the socket its items hang on (null for a garment slot)
     * @param noneName    what "empty" is called in the UI
     * @param kind        how its items are worn
     * @param defaultItem the item a new look wears here, or null = empty
     * @param required    whether it may never be empty (it then has a default)
     */
    public record Slot(String name, String socket, String noneName, SlotKind kind, String defaultItem,
                       boolean required) {
        public Slot(String name, String socket, String noneName) {
            this(name, socket, noneName, SlotKind.SOCKET, null, false);
        }

        public boolean garment() {
            return kind == SlotKind.GARMENT;
        }
    }

    /**
     * An item an equipment slot takes.
     *
     * @param socket  its own socket, or null = the slot's (socket slots only)
     * @param variant the asset's appearance variant, or null = its default
     * @param covers  the garments whose covered skin wearing it hides ({@code covered_<name>} vertex groups of the
     *                body, {@link CoveredSkin}); empty for most items
     */
    public record Item(String id, String slot, String name, String asset, String variant, String socket,
                       List<String> covers) {
        public Item {
            covers = covers == null ? List.of() : List.copyOf(covers);
        }

        public Item(String id, String slot, String name, String asset, String variant, String socket) {
            this(id, slot, name, asset, variant, socket, List.of());
        }
    }

    private static volatile CosmeticCatalog shipped;

    private final List<Tint> tints;
    private final List<String> groups;
    private final List<Slot> slots;
    private final Map<String, Item> items;

    private CosmeticCatalog(List<Tint> tints, List<String> groups, List<Slot> slots, Map<String, Item> items) {
        this.tints = List.copyOf(tints);
        this.groups = List.copyOf(groups);
        this.slots = List.copyOf(slots);
        this.items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
    }

    /** The game's catalog (loaded once). */
    public static CosmeticCatalog get() {
        CosmeticCatalog c = shipped;
        if (c == null) {
            synchronized (CosmeticCatalog.class) {
                c = shipped;
                if (c == null) {
                    try (InputStream in = CosmeticCatalog.class.getResourceAsStream(RESOURCE)) {
                        if (in == null) throw new IllegalStateException(RESOURCE + " is missing");
                        c = shipped = parse(new ObjectMapper().readTree(in));
                    } catch (IOException e) {
                        throw new UncheckedIOException(RESOURCE + " is unreadable", e);
                    }
                }
            }
        }
        return c;
    }

    /** Parses a catalog document; throws {@link IllegalArgumentException} on anything malformed. */
    public static CosmeticCatalog parse(JsonNode root) {
        if (root == null || !FORMAT.equals(root.path("format").asText())) {
            throw new IllegalArgumentException("not a " + FORMAT + " document");
        }
        int version = root.path("version").asInt(0);
        if (version != 1 && version != 2) {
            throw new IllegalArgumentException("unsupported " + FORMAT + " version " + root.path("version"));
        }
        java.util.Set<String> names = new java.util.HashSet<>();
        List<Tint> tints = new ArrayList<>();
        for (JsonNode t : root.path("tints")) {
            String name = required(t, "name");
            tints.add(new Tint(unique(names, name), parseColor(required(t, "default"))));
        }
        List<String> groups = new ArrayList<>();
        for (JsonNode g : root.path("groups")) {
            groups.add(unique(names, g.isTextual() ? g.asText() : required(g, "name")));
        }
        List<Slot> slots = new ArrayList<>();
        for (JsonNode s : root.path("slots")) {
            String name = unique(names, required(s, "name"));
            String kindText = s.path("kind").asText("socket").strip().toUpperCase(Locale.ROOT);
            SlotKind kind;
            try {
                kind = SlotKind.valueOf(kindText);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("slot " + name + " has unknown kind " + kindText);
            }
            String socket = kind == SlotKind.SOCKET ? required(s, "socket") : null;
            String def = s.hasNonNull("default") ? s.get("default").asText().strip() : null;
            if (def != null && (def.isEmpty() || def.equalsIgnoreCase(NONE))) def = null;
            boolean req = s.path("required").asBoolean(false);
            if (req && def == null) throw new IllegalArgumentException("required slot " + name + " has no default");
            slots.add(new Slot(name, socket, s.path("none").asText("None"), kind,
                    def == null ? null : def.toUpperCase(Locale.ROOT), req));
        }
        Map<String, Item> items = new LinkedHashMap<>();
        for (JsonNode i : root.path("items")) {
            String id = required(i, "id");
            if (id.equalsIgnoreCase(NONE)) throw new IllegalArgumentException("item id " + NONE + " is reserved");
            String slot = required(i, "slot");
            Slot owner = slots.stream().filter(s -> s.name().equals(slot)).findFirst().orElseThrow(
                    () -> new IllegalArgumentException("item " + id + " names unknown slot " + slot));
            if (owner.garment() && i.hasNonNull("socket")) {
                throw new IllegalArgumentException("garment item " + id + " cannot name a socket");
            }
            List<String> covers = new ArrayList<>();
            for (JsonNode c : i.path("covers")) {
                if (!c.isTextual() || c.asText().isBlank()) {
                    throw new IllegalArgumentException("item " + id + " has a blank covers entry");
                }
                covers.add(c.asText().strip());
            }
            Item item = new Item(id, slot, i.path("name").asText(id), required(i, "asset"),
                    i.hasNonNull("variant") ? i.get("variant").asText() : null,
                    i.hasNonNull("socket") ? i.get("socket").asText() : null, covers);
            if (items.put(id.toUpperCase(Locale.ROOT), item) != null) {
                throw new IllegalArgumentException("duplicate item " + id);
            }
        }
        for (Slot s : slots) {
            if (s.defaultItem() == null) continue;
            Item d = items.get(s.defaultItem());
            if (d == null || !d.slot().equals(s.name())) {
                throw new IllegalArgumentException("slot " + s.name() + " defaults to " + s.defaultItem()
                        + ", which is not one of its items");
            }
        }
        return new CosmeticCatalog(tints, groups, slots, items);
    }

    private static String required(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || !v.isTextual() || v.asText().isBlank()) {
            throw new IllegalArgumentException("missing " + field + " in " + n);
        }
        return v.asText().strip();
    }

    private static String unique(java.util.Set<String> names, String name) {
        if (!names.add(name)) throw new IllegalArgumentException("duplicate slot name " + name);
        return name;
    }

    /** {@code #rrggbb} to {@code 0xRRGGBB}. */
    public static int parseColor(String text) {
        if (text == null || !COLOR.matcher(text).matches()) {
            throw new IllegalArgumentException("a colour must be #rrggbb, got " + text);
        }
        return Integer.parseInt(text.substring(1), 16);
    }

    public List<Tint> tints() {
        return tints;
    }

    public List<String> groups() {
        return groups;
    }

    public List<Slot> slots() {
        return slots;
    }

    /** Every item, in file order. */
    public List<Item> items() {
        return List.copyOf(items.values());
    }

    /** The items {@code slot} takes, in file order. */
    public List<Item> itemsFor(String slot) {
        return items.values().stream().filter(i -> i.slot().equals(slot)).toList();
    }

    /** The item {@code id} (case-insensitive), or null ({@link #NONE} too). */
    public Item item(String id) {
        return id == null ? null : items.get(id.toUpperCase(Locale.ROOT));
    }

    public Slot slot(String name) {
        for (Slot s : slots) {
            if (s.name().equals(name)) return s;
        }
        return null;
    }

    public Tint tint(String name) {
        for (Tint t : tints) {
            if (t.name().equals(name)) return t;
        }
        return null;
    }

    /** The socket {@code item} hangs on: its own, else its slot's (null for a garment). */
    public String socketOf(Item item) {
        if (item.socket() != null) return item.socket();
        Slot s = slot(item.slot());
        return s != null ? s.socket() : null;
    }

    /** The slots dressing the body in garments, in file order. */
    public List<Slot> garmentSlots() {
        return slots.stream().filter(Slot::garment).toList();
    }
}
