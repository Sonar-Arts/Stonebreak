package com.stonebreak.player.appearance;

import com.fasterxml.jackson.databind.JsonNode;
import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_cosmetics_view;
import com.stonebreak.abi.CharacterAbi.sbg_tint;
import com.stonebreak.abi.CharacterAbi.sbg_wear_item;
import com.stonebreak.abi.CharacterAbi.sbg_wear_slot;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The player's appearance slots and the items they take (#459), read from {@code appearance/cosmetics.json} (format
 * {@code stonebreak.cosmetics} 2; 1 is read too) by libstonebreak ({@code sbg_cosmetics}, {@code stonebreak/character.h}), which also
 * holds looks to it ({@link PlayerAppearance#problem}). GL-free: the server checks every look against it, the client lists
 * the options and puts the chosen items on bodies. No cosmetic constants live in code.
 *
 * <p>An equipment slot is one of two kinds: a {@link SlotKind#SOCKET} slot hangs a rigid model on a socket of the
 * body (hats, hair, earrings), a {@link SlotKind#GARMENT} slot dresses the body in a skinned garment posed with the
 * wearer's own skeleton (the outfit pieces: shirt, jacket, trousers, ...), hiding the skin it {@code covers}. A slot
 * may name a {@code default} item (what a new look wears) and be {@code required} (it can never be empty).
 */
public final class CosmeticCatalog {

    public static final String RESOURCE = "/appearance/cosmetics.json";
    /** The item id an equipment slot holds when it is empty. */
    public static final String NONE = CharacterAbi.SBG_NOTHING_WORN;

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
    }

    private static volatile CosmeticCatalog shipped;

    private final MemorySegment cosmetics;
    private final List<Tint> tints;
    private final List<String> groups;
    private final List<Slot> slots;
    private final List<Item> items;

    private CosmeticCatalog(byte[] json) {
        try (Scratch s = Scratch.open()) {
            MemorySegment bytes = s.bytes(Math.max(1, json.length));
            MemorySegment.copy(json, 0, bytes, ValueLayout.JAVA_BYTE, 0, json.length);
            MemorySegment made = CharacterAbi.sbg_cosmetics_read(bytes, json.length);
            if (made.address() == 0) throw new IllegalArgumentException(GameLibrary.error());
            cosmetics = made.reinterpret(Arena.ofAuto(), CharacterAbi::sbg_cosmetics_destroy);
        }
        MemorySegment v = CharacterAbi.sbg_cosmetics_get(cosmetics).reinterpret(sbg_cosmetics_view.BYTES);
        tints = rows(sbg_cosmetics_view.get_tints(v), sbg_cosmetics_view.get_tint_count(v), sbg_tint.BYTES,
                t -> new Tint(NativeApi.text(sbg_tint.get_name(t)), sbg_tint.get_color(t)));
        groups = texts(sbg_cosmetics_view.get_groups(v), sbg_cosmetics_view.get_group_count(v));
        slots = rows(sbg_cosmetics_view.get_slots(v), sbg_cosmetics_view.get_slot_count(v), sbg_wear_slot.BYTES,
                s -> new Slot(NativeApi.text(sbg_wear_slot.get_name(s)), NativeApi.text(sbg_wear_slot.get_socket(s)),
                        NativeApi.text(sbg_wear_slot.get_nothing(s)),
                        sbg_wear_slot.get_kind(s) == CharacterAbi.SBG_WORN_AS_GARMENT ? SlotKind.GARMENT : SlotKind.SOCKET,
                        NativeApi.text(sbg_wear_slot.get_usual(s)), sbg_wear_slot.get_required(s) != 0));
        items = rows(sbg_cosmetics_view.get_items(v), sbg_cosmetics_view.get_item_count(v), sbg_wear_item.BYTES,
                i -> new Item(NativeApi.text(sbg_wear_item.get_id(i)), NativeApi.text(sbg_wear_item.get_slot(i)),
                        NativeApi.text(sbg_wear_item.get_name(i)), NativeApi.text(sbg_wear_item.get_asset(i)),
                        NativeApi.text(sbg_wear_item.get_variant(i)), NativeApi.text(sbg_wear_item.get_socket(i)),
                        texts(sbg_wear_item.get_covers(i), sbg_wear_item.get_cover_count(i))));
    }

    private static <T> List<T> rows(MemorySegment from, int count, long size, java.util.function.Function<MemorySegment, T> read) {
        MemorySegment all = from.reinterpret(count * size);
        List<T> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(read.apply(all.asSlice(i * size, size)));
        return List.copyOf(out);
    }

    private static List<String> texts(MemorySegment from, int count) {
        return rows(from, count, ValueLayout.ADDRESS.byteSize(), t -> NativeApi.text(t.get(ValueLayout.ADDRESS, 0)));
    }

    /** {@code sbg_cosmetics*}; it goes with this object. */
    MemorySegment handle() {
        return cosmetics;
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
                        c = shipped = new CosmeticCatalog(in.readAllBytes());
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
        return new CosmeticCatalog((root == null ? "" : root.toString()).getBytes(StandardCharsets.UTF_8));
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
        return items;
    }

    /** The items {@code slot} takes, in file order. */
    public List<Item> itemsFor(String slot) {
        return items.stream().filter(i -> i.slot().equals(slot)).toList();
    }

    /** The item {@code id} (case-insensitive), or null ({@link #NONE} too). */
    public Item item(String id) {
        for (Item i : items) {
            if (i.id().equalsIgnoreCase(id)) return i;
        }
        return null;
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
