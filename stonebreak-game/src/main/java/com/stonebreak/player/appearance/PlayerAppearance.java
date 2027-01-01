package com.stonebreak.player.appearance;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.character.Look;
import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_look;
import com.stonebreak.abi.CharacterAbi.sbg_look_row;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.player.PlayerCharacter;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * A player's look (#459): what they wear and the colours they chose, saved with the player on the server (like
 * health) and sent to every client. The wire and save forms are the engine's appearance record ({@link Look}, omlook
 * binary / JSON, OpenMason #162) over the slots of the {@link CosmeticCatalog}: equipment slots hold an item id (or
 * {@link CosmeticCatalog#NONE}), tints a colour, groups a visibility flag. Immutable; the codec is the only part that
 * touches native code.
 *
 * @param items  equipment slot -> item id (upper case) or {@code NONE}
 * @param tints  tint slot -> {@code 0xRRGGBB}
 * @param groups group slot -> visible
 */
public record PlayerAppearance(Map<String, String> items, Map<String, Integer> tints, Map<String, Boolean> groups) {

    /** Most bytes a binary look may take on the wire / in a save. */
    public static final int MAX_BYTES = CharacterAbi.SBG_LOOK_MOST_BYTES;

    public PlayerAppearance {
        items = Collections.unmodifiableMap(new TreeMap<>(items));
        tints = Collections.unmodifiableMap(new TreeMap<>(tints));
        groups = Collections.unmodifiableMap(new TreeMap<>(groups));
    }

    /**
     * Every slot of {@code catalog} at its default: each equipment slot its default item (the outfit) or empty,
     * default tints, groups visible.
     */
    public static PlayerAppearance defaults(CosmeticCatalog catalog) {
        return new PlayerAppearance(Map.of(), Map.of(), Map.of()).withDefaults(catalog);
    }

    /** {@link #defaults(CosmeticCatalog)} of the game's catalog. */
    public static PlayerAppearance defaults() {
        return defaults(CosmeticCatalog.get());
    }

    /** The item in {@code slot}, {@code NONE} when empty or not set. */
    public String item(String slot) {
        return items.getOrDefault(slot, CosmeticCatalog.NONE);
    }

    /** This look with {@code slot} holding {@code itemId} ({@code null} / {@code NONE} = empty). */
    public PlayerAppearance withItem(String slot, String itemId) {
        Map<String, String> next = new TreeMap<>(items);
        next.put(slot, itemId == null ? CosmeticCatalog.NONE : itemId.toUpperCase(Locale.ROOT));
        return new PlayerAppearance(next, tints, groups);
    }

    /** This look with tint {@code name} set to {@code rgb} ({@code 0xRRGGBB}). */
    public PlayerAppearance withTint(String name, int rgb) {
        Map<String, Integer> next = new TreeMap<>(tints);
        next.put(name, rgb & 0xFFFFFF);
        return new PlayerAppearance(items, next, groups);
    }

    /** Every catalog slot this look does not set, at its default (unknown slots are kept). */
    public PlayerAppearance withDefaults(CosmeticCatalog catalog) {
        try (Scratch s = Scratch.open()) {
            return given(CharacterAbi.sbg_look_fill(catalog.handle(), rows(s), count()));
        }
    }

    /**
     * Why {@code catalog} refuses this look, or null when every slot is one of its slots with a value of the right
     * kind: an equipment slot holds {@code NONE} (unless it is required) or an item made for that slot. A slot the
     * look does not set is fine ({@link #withDefaults} fills it).
     */
    public String problem(CosmeticCatalog catalog) {
        try (Scratch s = Scratch.open()) {
            MemorySegment rows = rows(s);
            return s.text((out, cap) -> CharacterAbi.sbg_look_problem(catalog.handle(), rows, count(), out, cap));
        }
    }

    // ---- codec: the engine look record ------------------------------------------------------------------

    /** The binary omlook record. */
    public byte[] toBinary() {
        return write(CharacterAbi.SBG_LOOK_BINARY);
    }

    /** The JSON omlook record (saves, Settings). */
    public String toJson() {
        return new String(write(CharacterAbi.SBG_LOOK_JSON), StandardCharsets.UTF_8);
    }

    private byte[] write(int form) {
        try (Scratch s = Scratch.open()) {
            MemorySegment rows = rows(s), character = s.of(PlayerCharacter.ASSET_ID);
            int room = MAX_BYTES * 4;
            MemorySegment out = s.bytes(room);
            int size = CharacterAbi.sbg_look_write(character, rows, count(), form, out, room);
            if (size > room) {
                out = s.bytes(size);
                size = CharacterAbi.sbg_look_write(character, rows, count(), form, out, size);
            }
            if (size < 0) throw new IllegalArgumentException(GameLibrary.error());
            return out.asSlice(0, size).toArray(ValueLayout.JAVA_BYTE);
        }
    }

    /**
     * Reads a binary or JSON omlook record. A slot of an unexpected kind (a colour in an equipment slot) makes the
     * record invalid: {@link IllegalArgumentException}, as does a malformed or newer record.
     */
    public static PlayerAppearance read(byte[] bytes) {
        try (Scratch s = Scratch.open()) {
            return given(CharacterAbi.sbg_look_read(bytes(s, bytes), bytes == null ? 0 : bytes.length));
        }
    }

    /** {@link #read(byte[])} of JSON text. */
    public static PlayerAppearance readJson(String json) {
        return read(json.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * A record somebody sent or saved as a look {@code catalog} accepts, what it does not say at its default.
     *
     * @throws IllegalArgumentException for what is no look, with the catalog's {@link #problem} for what it refuses
     */
    public static PlayerAppearance accept(CosmeticCatalog catalog, byte[] bytes) {
        try (Scratch s = Scratch.open()) {
            return given(CharacterAbi.sbg_look_accept(catalog.handle(), bytes(s, bytes), bytes == null ? 0 : bytes.length));
        }
    }

    // ---- libstonebreak's side ({@code sbg_look}, {@code stonebreak/character.h}) ----------------------------

    private static MemorySegment bytes(Scratch s, byte[] bytes) {
        if (bytes == null) return MemorySegment.NULL;
        MemorySegment to = s.bytes(Math.max(1, bytes.length));
        MemorySegment.copy(bytes, 0, to, ValueLayout.JAVA_BYTE, 0, bytes.length);
        return to;
    }

    int count() {
        return items.size() + tints.size() + groups.size();
    }

    MemorySegment rows(Scratch s) {
        MemorySegment rows = s.bytes(Math.max(1, count()) * sbg_look_row.BYTES);
        long[] at = {0};
        items.forEach((slot, item) -> row(s, rows, at, slot, CharacterAbi.SBG_LOOK_ITEM, s.of(item), 0));
        tints.forEach((slot, rgb) -> row(s, rows, at, slot, CharacterAbi.SBG_LOOK_TINT, MemorySegment.NULL, rgb));
        groups.forEach((slot, shown) -> row(s, rows, at, slot, CharacterAbi.SBG_LOOK_GROUP, MemorySegment.NULL, shown ? 1 : 0));
        return rows;
    }

    private static void row(Scratch s, MemorySegment rows, long[] at, String slot, int kind, MemorySegment item, int value) {
        sbg_look_row.set_slot(rows, at[0], s.of(slot));
        sbg_look_row.set_item(rows, at[0], item);
        sbg_look_row.set_kind(rows, at[0], kind);
        sbg_look_row.set_value(rows, at[0], value);
        at[0] += sbg_look_row.BYTES;
    }

    /** The look a call gave, which is dropped again. */
    private static PlayerAppearance given(MemorySegment look) {
        if (look.address() == 0) throw new IllegalArgumentException(GameLibrary.error());
        try {
            MemorySegment l = look.reinterpret(sbg_look.BYTES);
            int count = sbg_look.get_count(l);
            MemorySegment rows = sbg_look.get_rows(l).reinterpret(count * sbg_look_row.BYTES);
            Map<String, String> items = new TreeMap<>();
            Map<String, Integer> tints = new TreeMap<>();
            Map<String, Boolean> groups = new TreeMap<>();
            for (long at = 0; at < rows.byteSize(); at += sbg_look_row.BYTES) {
                String slot = NativeApi.text(sbg_look_row.get_slot(rows, at));
                int value = sbg_look_row.get_value(rows, at);
                switch (sbg_look_row.get_kind(rows, at)) {
                    case CharacterAbi.SBG_LOOK_ITEM -> items.put(slot, NativeApi.text(sbg_look_row.get_item(rows, at)));
                    case CharacterAbi.SBG_LOOK_TINT -> tints.put(slot, value);
                    default -> groups.put(slot, value != 0);
                }
            }
            return new PlayerAppearance(items, tints, groups);
        } finally {
            CharacterAbi.sbg_look_drop(look);
        }
    }
}
