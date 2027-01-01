package com.stonebreak.items.held;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.ItemsAbi.sbg_grips;
import com.stonebreak.abi.Scratch;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.gameplay.SboGameplayCodec;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.registry.ItemRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Held-object grips as data (#458): every drawable held kind has a default grip in {@code held/held_grips.json};
 * an object's SBO may override it with a {@code held} record ({@link SboGameplay.HeldData}, edited in the SBO
 * editor's Stonebreak "Held" section). No grip constants live in code.
 */
public final class HeldGrips {

    private static final Logger logger = LoggerFactory.getLogger(HeldGrips.class);

    /** The defaults file (game resources). */
    public static final String DEFAULTS_RESOURCE = "/held/held_grips.json";

    private static volatile Map<HeldKind, HeldGrip> defaults;
    /** Per-object override cache; {@code Optional.empty()} = the object has no {@code held} record. */
    private static final Map<Item, Optional<HeldGrip>> OVERRIDES = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, OVERRIDES::clear);
    }

    private HeldGrips() {
    }

    /** The grip {@code item} is held with; null when it is not drawable in a hand. */
    public static HeldGrip of(Item item) {
        HeldKind kind = HeldKind.of(item);
        if (kind == HeldKind.NONE) return null;
        return OVERRIDES.computeIfAbsent(item, HeldGrips::lookupOverride).orElseGet(() -> defaultFor(kind));
    }

    /** The default grip of {@code kind} (throws for {@link HeldKind#NONE}). */
    public static HeldGrip defaultFor(HeldKind kind) {
        HeldGrip grip = defaults().get(kind);
        if (grip == null) throw new IllegalArgumentException("no default grip for " + kind);
        return grip;
    }

    /** The SBO {@code held} record of {@code item}, if its manifest carries one. */
    public static Optional<SboGameplay.HeldData> heldData(Item item) {
        SBOParseResult sbo = sboOf(item);
        return sbo == null ? Optional.empty() : Optional.ofNullable(SboGameplay.of(sbo).held());
    }

    private static Optional<HeldGrip> lookupOverride(Item item) {
        try {
            return heldData(item).map(HeldGrip::of);
        } catch (RuntimeException ex) {
            logger.warn("Failed to read the held grip of {}: {}", item, ex.getMessage());
            return Optional.empty();
        }
    }

    private static SBOParseResult sboOf(Item item) {
        if (item instanceof ItemType type) {
            String objectId = ItemType.objectIdFor(type);
            if (objectId == null) return null;
            return ItemRegistry.getInstance().get(objectId)
                    .map(e -> e.sboData()).orElse(null);
        }
        if (item instanceof BlockType block) {
            return BlockRegistry.getInstance().getById(block.getId())
                    .map(e -> e.sboData()).orElse(null);
        }
        return null;
    }

    private static Map<HeldKind, HeldGrip> defaults() {
        Map<HeldKind, HeldGrip> d = defaults;
        if (d == null) {
            synchronized (HeldGrips.class) {
                d = defaults;
                if (d == null) {
                    try (InputStream in = HeldGrips.class.getResourceAsStream(DEFAULTS_RESOURCE)) {
                        if (in == null) throw new IllegalStateException(DEFAULTS_RESOURCE + " is missing");
                        d = parseDefaults(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    } catch (IOException e) {
                        throw new UncheckedIOException(DEFAULTS_RESOURCE + " is unreadable", e);
                    }
                    defaults = d;
                }
            }
        }
        return d;
    }

    /**
     * The defaults document: {@code {"format": "stonebreak.heldGrips", "version": 2, "kinds": {"block": held,
     * "tool": held, "item": held, "model": held}}}, every drawable kind present. Throws when malformed.
     */
    static Map<HeldKind, HeldGrip> parseDefaults(String json) {
        MemorySegment grips;
        try (Scratch s = Scratch.open()) {
            grips = ItemsAbi.sbg_grips_read(s.of(json));
        }
        if (grips.equals(MemorySegment.NULL)) throw new IllegalStateException(DEFAULTS_RESOURCE + ": " + GameLibrary.error());
        try {
            MemorySegment all = grips.reinterpret(sbg_grips.BYTES);
            Map<HeldKind, HeldGrip> out = new EnumMap<>(HeldKind.class);
            for (HeldKind kind : HeldKind.values()) {
                if (kind != HeldKind.NONE) out.put(kind, HeldGrip.of(SboGameplayCodec.held(sbg_grips.get_of(all, kind.ordinal()))));
            }
            return Map.copyOf(out);
        } finally {
            ItemsAbi.sbg_grips_drop(grips);
        }
    }
}
