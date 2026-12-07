package com.stonebreak.world.save.serialization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneOrigin;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellSlot;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code "runes"} object of {@code player.json}:
 * <pre>
 * "runes": {"freshRunes": {"FIRE": 4}, "stableRunes": {"WATER": 2},
 *           "spellSlots": [{"spelling": ["FIRE", "PROJECTILE"], "inscribed": ["FRESH", null]}, {}],
 *           "lastRestDay": 12, "cantrip": "WATER"}
 * </pre>
 * Runes are saved by name. Reading is forgiving: unknown runes are dropped, an invalid spelling
 * empties its slot, a missing or non-element cantrip reads as the default (Fire), and a missing or
 * broken object reads as {@link RunePouchSnapshot#EMPTY}.
 * Its keys are unique in the file, so the serializer's regex field readers never match inside it.
 */
final class RunePouchJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RunePouchJson() {
    }

    /** The pouch as a one-line JSON object. */
    static String write(RunePouchSnapshot pouch) {
        ObjectNode root = MAPPER.createObjectNode();
        root.set("freshRunes", counts(pouch.fresh()));
        root.set("stableRunes", counts(pouch.stable()));
        ArrayNode slots = root.putArray("spellSlots");
        for (SpellSlot slot : pouch.slots()) {
            ObjectNode s = slots.addObject();
            if (slot.pattern() == null) continue;
            ArrayNode spelling = s.putArray("spelling");
            slot.pattern().runes().forEach(r -> spelling.add(r.name()));
            ArrayNode inscribed = s.putArray("inscribed");
            slot.fills().forEach(o -> {
                if (o == null) inscribed.addNull();
                else inscribed.add(o.name());
            });
        }
        root.put("lastRestDay", pouch.lastRestDay());
        root.put("cantrip", pouch.cantrip().name());
        try {
            return MAPPER.writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException("Rune pouch did not serialize", e);
        }
    }

    /** The {@code runes} object of a whole player file, or EMPTY when it has none. */
    static RunePouchSnapshot readFrom(String playerJson) {
        try {
            JsonNode node = MAPPER.readTree(playerJson).get("runes");
            return node != null && node.isObject() ? read(node) : RunePouchSnapshot.EMPTY;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    static RunePouchSnapshot read(JsonNode node) {
        List<SpellSlot> slots = new ArrayList<>();
        JsonNode slotsNode = node.path("spellSlots");
        for (JsonNode s : slotsNode) {
            slots.add(readSlot(s));
        }
        long day = node.path("lastRestDay").asLong(RunePouchSnapshot.NEVER_RESTED);
        RuneType cantrip = RuneType.byName(node.path("cantrip").asText(null));
        return new RunePouchSnapshot(readCounts(node.path("freshRunes")), readCounts(node.path("stableRunes")),
                slots, day, cantrip).sanitized();
    }

    private static SpellSlot readSlot(JsonNode s) {
        List<RuneType> runes = new ArrayList<>();
        for (JsonNode r : s.path("spelling")) {
            runes.add(RuneType.byName(r.asText(null)));
        }
        if (SpellPattern.validate(runes) != null) return SpellSlot.EMPTY;
        List<RuneOrigin> fills = new ArrayList<>();
        for (JsonNode o : s.path("inscribed")) {
            fills.add(o.isNull() ? null : origin(o.asText()));
        }
        return new SpellSlot(new SpellPattern(runes), fills);
    }

    private static RuneOrigin origin(String name) {
        for (RuneOrigin o : RuneOrigin.values()) {
            if (o.name().equals(name)) return o;
        }
        return null;
    }

    private static ObjectNode counts(RuneCounts c) {
        ObjectNode n = MAPPER.createObjectNode();
        c.asMap().forEach((t, count) -> n.put(t.name(), count));
        return n;
    }

    private static RuneCounts readCounts(JsonNode n) {
        Map<RuneType, Integer> m = new EnumMap<>(RuneType.class);
        n.fields().forEachRemaining(e -> {
            RuneType t = RuneType.byName(e.getKey());
            if (t != null && e.getValue().canConvertToInt()) m.merge(t, e.getValue().asInt(), Integer::sum);
        });
        return RuneCounts.of(m);
    }
}
