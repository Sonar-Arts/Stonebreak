package com.stonebreak.frozen;



import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenHeldGrips {

    private static final Logger logger = LoggerFactory.getLogger(FrozenHeldGrips.class);

    /** The defaults file (game resources). */
    public static final String DEFAULTS_RESOURCE = "/held/held_grips.json";
    /** Its {@code format} value. */
    public static final String FORMAT = "stonebreak.heldGrips";

    private static volatile Map<FrozenHeldKind, FrozenHeldGrip> defaults;
    /** Per-object override cache; {@code Optional.empty()} = the object has no {@code held} record. */
    private static final Map<Item, Optional<FrozenHeldGrip>> OVERRIDES = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, OVERRIDES::clear);
    }

    private FrozenHeldGrips() {
    }

    /** The grip {@code item} is held with; null when it is not drawable in a hand. */
    public static FrozenHeldGrip of(Item item) {
        FrozenHeldKind kind = FrozenHeldKind.of(item);
        if (kind == FrozenHeldKind.NONE) return null;
        return OVERRIDES.computeIfAbsent(item, FrozenHeldGrips::lookupOverride).orElseGet(() -> defaultFor(kind));
    }

    /** The default grip of {@code kind} (throws for {@link FrozenHeldKind#NONE}). */
    public static FrozenHeldGrip defaultFor(FrozenHeldKind kind) {
        FrozenHeldGrip grip = defaults().get(kind);
        if (grip == null) throw new IllegalArgumentException("no default grip for " + kind);
        return grip;
    }

    /** The SBO {@code held} record of {@code item}, if its manifest carries one. */
    public static Optional<SboGameplay.HeldData> heldData(Item item) {
        SBOParseResult sbo = sboOf(item);
        return sbo == null ? Optional.empty() : Optional.ofNullable(SboGameplay.of(sbo).held());
    }

    /** Whether {@code type}'s SBO declares it a mining tool or a weapon (held like a handle: {@link FrozenHeldKind#TOOL}). */
    public static boolean isToolOrWeapon(ItemType type) {
        try {
            SBOParseResult sbo = sboOf(type);
            if (sbo == null) return false;
            SboGameplay g = SboGameplay.of(sbo);
            return g.hasTool() || g.hasWeapon();
        } catch (RuntimeException ex) {
            logger.warn("Failed to read the tool/weapon data of {}: {}", type, ex.getMessage());
            return false;
        }
    }

    /** Whether {@code type}'s SBO declares it a mining tool ({@code tool} data): held with both hands. */
    public static boolean isMiningTool(ItemType type) {
        try {
            SBOParseResult sbo = sboOf(type);
            return sbo != null && SboGameplay.of(sbo).hasTool();
        } catch (RuntimeException ex) {
            logger.warn("Failed to read the tool data of {}: {}", type, ex.getMessage());
            return false;
        }
    }

    /** Whether {@code type}'s SBO grip is on the left hand ({@code grip_l}): held like a bow. */
    public static boolean isHeldInTheLeftHand(ItemType type) {
        try {
            return heldData(type).map(h -> "grip_l".equals(h.socket())).orElse(false);
        } catch (RuntimeException ex) {
            logger.warn("Failed to read the held grip of {}: {}", type, ex.getMessage());
            return false;
        }
    }

    private static Optional<FrozenHeldGrip> lookupOverride(Item item) {
        try {
            return heldData(item).map(FrozenHeldGrip::of);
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

    private static Map<FrozenHeldKind, FrozenHeldGrip> defaults() {
        Map<FrozenHeldKind, FrozenHeldGrip> d = defaults;
        if (d == null) {
            synchronized (FrozenHeldGrips.class) {
                d = defaults;
                if (d == null) {
                    try (InputStream in = FrozenHeldGrips.class.getResourceAsStream(DEFAULTS_RESOURCE)) {
                        if (in == null) throw new IllegalStateException(DEFAULTS_RESOURCE + " is missing");
                        d = parseDefaults(new ObjectMapper().readTree(in));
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
    public static Map<FrozenHeldKind, FrozenHeldGrip> parseDefaults(JsonNode root) {
        if (root == null || !FORMAT.equals(root.path("format").asText())) {
            throw new IllegalStateException(DEFAULTS_RESOURCE + ": format must be " + FORMAT);
        }
        // Version 2 (2026-12-04): the canonical sprite frame faces -Z like every model. Only that is read.
        if (root.path("version").asInt(0) != 2) {
            throw new IllegalStateException(DEFAULTS_RESOURCE + ": unsupported version " + root.path("version"));
        }
        JsonNode kinds = root.path("kinds");
        Map<FrozenHeldKind, FrozenHeldGrip> out = new EnumMap<>(FrozenHeldKind.class);
        for (FrozenHeldKind kind : FrozenHeldKind.values()) {
            if (kind == FrozenHeldKind.NONE) continue;
            JsonNode entry = kinds.get(kind.name().toLowerCase(Locale.ROOT));
            if (entry == null) throw new IllegalStateException(DEFAULTS_RESOURCE + ": no grip for " + kind);
            try {
                out.put(kind, FrozenHeldGrip.of(live(entry)));
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException(DEFAULTS_RESOURCE + ": " + kind + ": " + ex.getMessage(), ex);
            }
        }
        return Map.copyOf(out);
    }

    private static SboGameplay.HeldData live(JsonNode entry) {
        FrozenGameplay.HeldData h = FrozenGameplayCodec.heldOf(entry);
        java.util.Map<String, SboGameplay.HeldPoint> points = new java.util.LinkedHashMap<>();
        h.points().forEach((name, p) -> points.put(name, new SboGameplay.HeldPoint(live(p.position()), live(p.rotation()))));
        return new SboGameplay.HeldData(h.socket(), live(h.position()), live(h.rotation()), h.scale(), points);
    }

    private static SboGameplay.Vec3 live(FrozenGameplay.Vec3 v) {
        return new SboGameplay.Vec3(v.x(), v.y(), v.z());
    }
}
