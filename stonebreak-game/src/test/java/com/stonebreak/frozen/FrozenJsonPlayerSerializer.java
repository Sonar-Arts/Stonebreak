package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.player.PlayerStats;
import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.items.ItemStack;
import com.stonebreak.blocks.BlockType;
import org.joml.Vector2f;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 * <p>One thing is not as it was: entries of maps and sets are written by name ({@link FrozenOrder}) and no longer in the order of their hashes.
 */
public class FrozenJsonPlayerSerializer {
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
    private static final java.util.regex.Pattern INVENTORY_PATTERN = slotArray("inventory");
    private static final java.util.regex.Pattern EQUIPMENT_PATTERN = slotArray("equipment");

    private static java.util.regex.Pattern slotArray(String field) {
        return java.util.regex.Pattern.compile("\"" + field + "\"\\s*:\\s*\\[(.*?)\\]", java.util.regex.Pattern.DOTALL);
    }

    public byte[] serialize(PlayerData player) {
        StringBuilder json = new StringBuilder();
        json.append("{\n");

        org.joml.Vector3d pos = player.getPosition();
        json.append("  \"position\": {\n");
        json.append("    \"x\": ").append(pos.x).append(",\n");
        json.append("    \"y\": ").append(pos.y).append(",\n");
        json.append("    \"z\": ").append(pos.z).append("\n");
        json.append("  },\n");

        Vector2f rot = player.getRotation();
        json.append("  \"rotation\": {\n");
        json.append("    \"x\": ").append(rot.x).append(",\n");
        json.append("    \"y\": ").append(rot.y).append("\n");
        json.append("  },\n");

        json.append("  \"health\": ").append(player.getHealth()).append(",\n");
        json.append("  \"flightEnabled\": ").append(player.isFlightEnabled()).append(",\n");
        json.append("  \"isFlying\": ").append(player.isFlying()).append(",\n");
        json.append("  \"spectator\": ").append(player.isSpectator()).append(",\n");
        json.append("  \"gameMode\": ").append(player.getGameMode()).append(",\n");
        json.append("  \"selectedHotbarSlot\": ").append(player.getSelectedHotbarSlot()).append(",\n");

        if (player.getWorldName() != null) {
            json.append("  \"worldName\": \"").append(FrozenJsonParsingUtil.escapeJson(player.getWorldName())).append("\",\n");
        }
        if (player.getClientSecret() != null) {
            json.append("  \"clientSecret\": \"").append(FrozenJsonParsingUtil.escapeJson(player.getClientSecret())).append("\",\n");
        }
        String look = appearanceObject(player.getAppearance());
        if (look != null) {
            // The look (#459): the omlook record itself, as a JSON object.
            json.append("  \"appearance\": ").append(look).append(",\n");
        }

        org.joml.Vector3d vehicle = player.getVehiclePosition();
        if (vehicle != null) {
            json.append("  \"vehicle\": {\"x\": ").append(vehicle.x).append(", \"y\": ").append(vehicle.y)
                .append(", \"z\": ").append(vehicle.z).append("},\n");
        }

        json.append("  \"lastSaved\": \"").append(player.getLastSaved().format(FORMATTER)).append("\",\n");

        appendSlots(json, "inventory", player.getInventory());
        appendSlots(json, "equipment", player.getEquipment());

        // RPG / character progression
        String classId = player.getSelectedClassId();
        if (classId != null) {
            json.append("  \"characterClass\": \"").append(FrozenJsonParsingUtil.escapeJson(classId)).append("\",\n");
        } else {
            json.append("  \"characterClass\": null,\n");
        }
        if (player.getClassInvestmentOrder() != null) {
            json.append("  \"classInvestmentOrder\": [");
            List<String> order = player.getClassInvestmentOrder();
            for (int i = 0; i < order.size(); i++) {
                if (i > 0) json.append(", ");
                json.append("\"").append(FrozenJsonParsingUtil.escapeJson(order.get(i))).append("\"");
            }
            json.append("],\n");
        }
        json.append("  \"remainingCp\": ").append(player.getRemainingCp()).append(",\n");
        json.append("  \"remainingSp\": ").append(player.getRemainingSkillPoints()).append(",\n");
        json.append("  \"remainingFp\": ").append(player.getRemainingFeatPoints()).append(",\n");

        // spentAbilityCp map
        json.append("  \"spentAbilityCp\": {");
        Map<String, Integer> abilityCp = player.getSpentAbilityCp();
        boolean firstEntry = true;
        for (Map.Entry<String, Integer> e : FrozenOrder.entries(abilityCp)) {
            if (!firstEntry) json.append(", ");
            json.append("\"").append(FrozenJsonParsingUtil.escapeJson(e.getKey())).append("\": ").append(e.getValue());
            firstEntry = false;
        }
        json.append("},\n");

        // skillLevels map
        json.append("  \"skillLevels\": {");
        Map<String, Integer> skills = player.getSkillLevels();
        firstEntry = true;
        for (Map.Entry<String, Integer> e : FrozenOrder.entries(skills)) {
            if (!firstEntry) json.append(", ");
            json.append("\"").append(FrozenJsonParsingUtil.escapeJson(e.getKey())).append("\": ").append(e.getValue());
            firstEntry = false;
        }
        json.append("},\n");

        // acquiredFeats set
        json.append("  \"acquiredFeats\": [");
        Set<String> feats = player.getAcquiredFeatIds();
        firstEntry = true;
        for (String featId : FrozenOrder.names(feats)) {
            if (!firstEntry) json.append(", ");
            json.append("\"").append(FrozenJsonParsingUtil.escapeJson(featId)).append("\"");
            firstEntry = false;
        }
        json.append("],\n");

        // Ability scores
        int[] scores = player.getAbilityScores();
        json.append("  \"abilityScores\": [");
        for (int i = 0; i < scores.length; i++) {
            if (i > 0) json.append(", ");
            json.append(scores[i]);
        }
        json.append("],\n");
        json.append("  \"remainingAp\": ").append(player.getRemainingAp()).append(",\n");
        json.append("  \"level\": ").append(player.getLevel()).append(",\n");
        json.append("  \"xp\": ").append(player.getXp()).append(",\n");

        json.append("  \"statistics\": {\n");
        json.append("    \"entitiesKilled\": ").append(player.getStatEntitiesKilled()).append(",\n");
        json.append("    \"damageDealt\": ").append(player.getStatDamageDealt()).append(",\n");
        json.append("    \"totalDistance\": ").append(player.getStatTotalDistance()).append(",\n");
        json.append("    \"distanceWalked\": ").append(player.getStatDistanceWalked()).append(",\n");
        json.append("    \"distanceSprinted\": ").append(player.getStatDistanceSprinted()).append(",\n");
        json.append("    \"distanceInAir\": ").append(player.getStatDistanceInAir()).append(",\n");
        json.append("    \"timeInAir\": ").append(player.getStatTimeInAir()).append(",\n");
        // Before killsByEntityType: readStatistics only sees the block up to its first '}'.
        json.append("    \"timeFishing\": ").append(player.getStatTimeFishing()).append(",\n");
        json.append("    \"bassCaught\": ").append(player.getStatBassCaught()).append(",\n");
        json.append("    \"itemsCrafted\": ").append(player.getStatItemsCrafted()).append(",\n");
        json.append("    \"killsByEntityType\": {");
        Map<String, Long> killsByType = player.getStatKillsByEntityType();
        boolean firstKill = true;
        for (Map.Entry<String, Long> e : FrozenOrder.entries(killsByType)) {
            if (!firstKill) json.append(", ");
            json.append("\"").append(e.getKey()).append("\": ").append(e.getValue());
            firstKill = false;
        }
        json.append("}\n");
        json.append("  },\n");

        // Discoveries (entity glossary)
        json.append("  \"discoveries\": {\n");
        json.append("    \"variantsSeen\": {");
        Map<String, Set<String>> variants = player.getDiscoveredVariantsByEntityType();
        boolean firstVariant = true;
        for (Map.Entry<String, Set<String>> e : FrozenOrder.entries(variants)) {
            if (!firstVariant) json.append(", ");
            json.append("\"").append(e.getKey()).append("\": [");
            boolean firstArr = true;
            for (String v : FrozenOrder.names(e.getValue())) {
                if (!firstArr) json.append(", ");
                json.append("\"").append(FrozenJsonParsingUtil.escapeJson(v)).append("\"");
                firstArr = false;
            }
            json.append("]");
            firstVariant = false;
        }
        json.append("},\n");
        json.append("    \"weaknessesDiscovered\": [");
        Set<String> weaknesses = player.getDiscoveredWeaknessEntityTypes();
        boolean firstWeak = true;
        for (String w : FrozenOrder.names(weaknesses)) {
            if (!firstWeak) json.append(", ");
            json.append("\"").append(FrozenJsonParsingUtil.escapeJson(w)).append("\"");
            firstWeak = false;
        }
        json.append("]\n");
        json.append("  },\n");

        // Runes (Arcanist): one Jackson-written object, read back with Jackson (FrozenRunePouchJson).
        json.append("  \"runes\": ").append(FrozenRunePouchJson.write(player.getRunes())).append("\n");

        json.append("}");

        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Reads a {@code player.json}. Every scalar field is optional and falls back to its default
     * when missing or malformed (a blank {@code lastSaved} used to fail the whole world load,
     * issue #358). The inventory is the one part that must read cleanly: a missing or damaged
     * inventory throws, so the caller can set the file aside instead of letting the next save
     * replace the player's items with an empty bag.
     */
    public PlayerData deserialize(byte[] data) {
        String json = new String(data, StandardCharsets.UTF_8);

        try {
            PlayerData.Builder builder = PlayerData.builder()
                .position(tolerant("position", () -> FrozenJsonParsingUtil.extractVector3d(json, "position"),
                    new org.joml.Vector3d(0, 100, 0)))
                .rotation(tolerant("rotation", () -> FrozenJsonParsingUtil.extractVector2f(json, "rotation"),
                    new Vector2f(0, 0)))
                .health(tolerant("health", () -> FrozenJsonParsingUtil.extractFloat(json, "health", 20.0f), 20.0f))
                .flightEnabled(FrozenJsonParsingUtil.extractBoolean(json, "flightEnabled", false))
                .flying(FrozenJsonParsingUtil.extractBoolean(json, "isFlying", false))
                .spectator(FrozenJsonParsingUtil.extractBoolean(json, "spectator", false))
                .gameMode(intOrDefault(json, "gameMode", 1))
                .selectedHotbarSlot(intOrDefault(json, "selectedHotbarSlot", 0))
                .lastSaved(tolerant("lastSaved", () -> FrozenJsonParsingUtil.extractDateTime(json, "lastSaved"),
                    LocalDateTime.now()));

            String worldName = FrozenJsonParsingUtil.extractStringOptional(json, "worldName");
            if (worldName != null) {
                builder.worldName(worldName);
            }
            builder.clientSecret(FrozenJsonParsingUtil.extractStringOptional(json, "clientSecret"));
            if (json.contains("\"appearance\"")) {
                builder.appearance(tolerant("appearance", () -> readAppearance(json), (String) null));
            }
            if (json.contains("\"vehicle\"")) {
                builder.vehiclePosition(tolerant("vehicle",
                    () -> FrozenJsonParsingUtil.extractVector3d(json, "vehicle"), (org.joml.Vector3d) null));
            }

            builder.inventory(readSlots(json, INVENTORY_PATTERN, "inventory", 36));
            if (EQUIPMENT_PATTERN.matcher(json).find()) { // absent in saves from before equipment worked
                builder.equipment(readSlots(json, EQUIPMENT_PATTERN, "equipment",
                        com.stonebreak.items.Inventory.EquipmentSlot.COUNT));
            }

            // RPG / character progression (gracefully absent in old saves)
            String characterClass = FrozenJsonParsingUtil.extractStringOptional(json, "characterClass");
            if (characterClass != null) {
                builder.selectedClassId(characterClass);
            }
            builder.remainingCp(intOrDefault(json, "remainingCp", 100));
            builder.remainingSp(intOrDefault(json, "remainingSp", 100));
            builder.remainingFp(intOrDefault(json, "remainingFp", 100));
            builder.classInvestmentOrder(tolerant("classInvestmentOrder",
                () -> FrozenJsonParsingUtil.extractStringListOrNull(json, "classInvestmentOrder"), null));
            builder.spentAbilityCp(tolerant("spentAbilityCp",
                () -> FrozenJsonParsingUtil.extractStringIntMap(json, "spentAbilityCp"), Map.of()));
            builder.skillLevels(tolerant("skillLevels",
                () -> FrozenJsonParsingUtil.extractStringIntMap(json, "skillLevels"), Map.of()));
            builder.acquiredFeatIds(FrozenJsonParsingUtil.extractStringSet(json, "acquiredFeats"));

            // Ability scores (backward-compat: missing → all 10)
            int[] abilityScores = {10, 10, 10, 10, 10, 10};
            java.util.regex.Pattern scoresPattern = java.util.regex.Pattern.compile(
                "\"abilityScores\"\\s*:\\s*\\[([^\\]]+)\\]");
            java.util.regex.Matcher scoresMatcher = scoresPattern.matcher(json);
            if (scoresMatcher.find()) {
                String[] parts = scoresMatcher.group(1).trim().split("\\s*,\\s*");
                for (int i = 0; i < Math.min(6, parts.length); i++) {
                    try { abilityScores[i] = Integer.parseInt(parts[i].trim()); }
                    catch (NumberFormatException ignored) {}
                }
            }
            builder.abilityScores(abilityScores);
            builder.remainingAp(intOrDefault(json, "remainingAp", 27));
            builder.level(intOrDefault(json, "level", 1));
            builder.xp(intOrDefault(json, "xp", 0));

            // Statistics (backward-compat: missing block → all 0)
            if (json.contains("\"statistics\"")) {
                builder.stats(tolerant("statistics", () -> readStatistics(json), new PlayerStats()));
            }

            // Discoveries (backward-compat: missing block → empty)
            if (json.contains("\"discoveries\"")) {
                builder.discoveredVariantsByEntityType(tolerant("discoveries.variantsSeen",
                    () -> extractVariantsSeen(json), Map.of()));
                builder.discoveredWeaknessEntityTypes(tolerant("discoveries.weaknessesDiscovered",
                    () -> extractWeaknessesDiscovered(json), Set.of()));
            }

            // Runes (backward-compat: missing block → empty pouch)
            if (json.contains("\"runes\"")) {
                builder.runes(tolerant("runes", () -> FrozenRunePouchJson.readFrom(json),
                    com.stonebreak.player.combat.magic.runes.RunePouchSnapshot.EMPTY));
            }

            return builder.build();

        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize PlayerData: " + e.getMessage(), e);
        }
    }

    private static PlayerStats readStatistics(String json) {
        PlayerStats ps = new PlayerStats();
        ps.restore(
            (long) FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "entitiesKilled"),
            FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "damageDealt"),
            FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "totalDistance"),
            FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "distanceWalked"),
            FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "distanceSprinted"),
            FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "distanceInAir"),
            FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "timeInAir")
        );
        ps.restoreActivity(
            FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "timeFishing"),
            (long) FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "bassCaught"),
            (long) FrozenJsonParsingUtil.extractDoubleFromObject(json, "statistics", "itemsCrafted")
        );
        ps.restoreKillsByType(extractKillsByEntityType(json));
        return ps;
    }

    /** Writes a slot array as {@code {id, count, state?}} entries. */
    private static void appendSlots(StringBuilder json, String field, ItemStack[] slots) {
        json.append("  \"").append(field).append("\": [\n");
        for (int i = 0; i < slots.length; i++) {
            ItemStack stack = slots[i];
            int id = (stack == null) ? BlockType.AIR.getId() : stack.getBlockTypeId();
            int count = (stack == null) ? 0 : stack.getCount();
            String state = (stack == null) ? null : stack.getState();

            json.append("    {\"id\": ").append(id).append(", \"count\": ").append(count);
            if (state != null) {
                json.append(", \"state\": \"").append(FrozenJsonParsingUtil.escapeJson(state)).append("\"");
            }
            json.append("}");
            if (i < slots.length - 1) json.append(",");
            json.append("\n");
        }
        json.append("  ],\n");
    }

    /**
     * Strict slot read: the array must exist and every non-empty slot must carry an integer
     * {@code id} and {@code count}. Anything else throws, because silently reading a damaged slot
     * as AIR would lose the item on the next save.
     */
    private static ItemStack[] readSlots(String json, java.util.regex.Pattern array, String field, int count) {
        java.util.regex.Matcher m = array.matcher(json);
        if (!m.find()) {
            throw new IllegalArgumentException(field + " array is missing");
        }
        ItemStack[] slots = new ItemStack[count];
        String body = m.group(1);
        if (!body.isBlank()) {
            String[] items = body.split("\\}\\s*,?\\s*");
            for (int i = 0; i < Math.min(count, items.length); i++) {
                String item = items[i];
                if (item.isBlank()) {
                    continue;
                }
                ItemStack stack = new ItemStack(requireInt(item, "id", i), requireInt(item, "count", i));
                String state = extractStateFromItem(item);
                if (state != null) {
                    stack.setState(state);
                }
                slots[i] = stack;
            }
        }

        // Fill remaining slots with AIR
        for (int i = 0; i < count; i++) {
            if (slots[i] == null) {
                slots[i] = new ItemStack(BlockType.AIR.getId(), 0);
            }
        }
        return slots;
    }

    private static int requireInt(String item, String key, int slot) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
            "\"" + key + "\"\\s*:\\s*(-?\\d+)").matcher(item);
        if (!m.find()) {
            throw new IllegalArgumentException("inventory slot " + slot + " has no readable " + key);
        }
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("inventory slot " + slot + " has an invalid " + key, e);
        }
    }

    private static int intOrDefault(String json, String key, int defaultValue) {
        return tolerant(key, () -> FrozenJsonParsingUtil.extractInt(json, key, defaultValue), defaultValue);
    }

    /** Reads an optional field, logging and falling back to {@code defaultValue} if it is malformed. */
    private static <T> T tolerant(String field, Supplier<T> read, T defaultValue) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            System.err.println("[LOAD] player.json: unreadable '" + field + "' (" + e.getMessage()
                + "); using the default");
            return defaultValue;
        }
    }

    private static Map<EntityType, Long> extractKillsByEntityType(String json) {
        Map<EntityType, Long> result = new EnumMap<>(EntityType.class);
        // "killsByEntityType" appears once in player.json; search the full string to avoid nested-brace regex pitfalls.
        java.util.regex.Pattern killsBlock = java.util.regex.Pattern.compile(
            "\"killsByEntityType\"\\s*:\\s*\\{([^}]*)\\}",
            java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher km = killsBlock.matcher(json);
        if (!km.find()) return result;
        String killsContent = km.group(1);

        java.util.regex.Pattern entryPattern = java.util.regex.Pattern.compile(
            "\"([^\"]+)\"\\s*:\\s*(\\d+)");
        java.util.regex.Matcher em = entryPattern.matcher(killsContent);
        while (em.find()) {
            try {
                EntityType type = EntityType.valueOf(em.group(1));
                result.put(type, Long.parseLong(em.group(2)));
            } catch (IllegalArgumentException ignored) {}
        }
        return result;
    }

    /**
     * Extract weaknessesDiscovered array from the discoveries block.
     */
    private static Set<String> extractWeaknessesDiscovered(String json) {
        Set<String> result = new HashSet<>();
        java.util.regex.Pattern block = java.util.regex.Pattern.compile(
            "\"weaknessesDiscovered\"\\s*:\\s*\\[([^\\]]*)\\]");
        java.util.regex.Matcher m = block.matcher(json);
        if (!m.find()) return result;
        String content = m.group(1).trim();
        if (content.isEmpty()) return result;
        java.util.regex.Pattern entry = java.util.regex.Pattern.compile("\"([^\"]*)\"");
        java.util.regex.Matcher em = entry.matcher(content);
        while (em.find()) {
            result.add(em.group(1));
        }
        return result;
    }

    /**
     * Extract the variantsSeen map from the discoveries block.
     * Format: "COW": ["default", "angus"]
     */
    private static Map<String, Set<String>> extractVariantsSeen(String json) {
        Map<String, Set<String>> result = new HashMap<>();
        // Extract the variantsSeen block — note: each value is an array, so we use [^\]]* for the array content
        java.util.regex.Pattern variantsBlock = java.util.regex.Pattern.compile(
            "\"variantsSeen\"\\s*:\\s*\\{([^}]*)\\}",
            java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher vm = variantsBlock.matcher(json);
        if (!vm.find()) return result;
        String variantsContent = vm.group(1);

        // Each entry: "ENTITY_TYPE": ["variant1", "variant2"]
        java.util.regex.Pattern entryPattern = java.util.regex.Pattern.compile(
            "\"([^\"]+)\"\\s*:\\s*\\[([^\\]]*)\\]");
        java.util.regex.Matcher em = entryPattern.matcher(variantsContent);
        while (em.find()) {
            String entityType = em.group(1);
            String variantsStr = em.group(2).trim();
            Set<String> variants = new HashSet<>();
            if (!variantsStr.isEmpty()) {
                java.util.regex.Pattern variantPattern = java.util.regex.Pattern.compile("\"([^\"]*)\"");
                java.util.regex.Matcher variantMatcher = variantPattern.matcher(variantsStr);
                while (variantMatcher.find()) {
                    variants.add(variantMatcher.group(1));
                }
            }
            result.put(entityType, variants);
        }
        return result;
    }

    /**
     * Extract an inventory item's optional {@code "state"} field. Returns
     * {@code null} when the field is absent or empty (default state).
     * Inline regex avoids broadening {@link FrozenJsonParsingUtil} for one caller.
     */
    private static String extractStateFromItem(String itemJson) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\"state\"\\s*:\\s*\"([^\"]*)\"").matcher(itemJson);
        if (m.find()) {
            String s = m.group(1);
            return s.isBlank() ? null : s;
        }
        return null;
    }

    /** The look record as a one-line JSON object, or null when absent / not an object (never written then). */
    static String appearanceObject(String lookJson) {
        if (lookJson == null) return null;
        try {
            com.fasterxml.jackson.databind.JsonNode node = LOOK_MAPPER.readTree(lookJson);
            return node != null && node.isObject() ? LOOK_MAPPER.writeValueAsString(node) : null;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /** The {@code appearance} object of a player file or creation blob as JSON text; null when absent or malformed. */
    public static String appearanceOf(byte[] json) {
        if (json == null) return null;
        try {
            return readAppearance(new String(json, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The {@code appearance} object of a player file as JSON text, or null. */
    static String readAppearance(String json) {
        try {
            com.fasterxml.jackson.databind.JsonNode node = LOOK_MAPPER.readTree(json).get("appearance");
            return node != null && node.isObject() ? LOOK_MAPPER.writeValueAsString(node) : null;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper LOOK_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();
}
