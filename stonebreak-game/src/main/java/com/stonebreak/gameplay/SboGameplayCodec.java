package com.stonebreak.gameplay;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonebreak.items.ToolMiningRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Reads {@link SboGameplay} from the JSON of an SBO's {@code "stonebreak:gameplay"} extension (#383);
 * Open Mason writes it, from the plugin's forms and schemas.
 *
 * <p>What SBO 1.1-1.10 had at the top of the manifest has the same shape, and the engine hands it out as
 * if it were in the extension. Only {@code gameProperties.renderLayer}/{@code transparent} are left out: they are the format's
 * own {@code rendering} now.
 *
 * <p>Lenient like the old parser: a malformed section degrades to "absent" (logged) instead of
 * failing the whole SBO, and invalid recipe/drop lines are skipped.
 */
public final class SboGameplayCodec {

    private static final Logger logger = LoggerFactory.getLogger(SboGameplayCodec.class);

    private SboGameplayCodec() {
    }

    public static SboGameplay decode(JsonNode root) {
        if (!root.isObject()) {
            throw new IllegalArgumentException("it must be an object");
        }
        return new SboGameplay(readGameProperties(root), readRecipes(root), readSmelting(root), readFuel(root),
                readDrops(root), readTool(root), readWeapon(root), readDictionaries(root), readFuelTable(root),
                readConnectTags(root), readMultipart(root), readHeld(root));
    }

    private static boolean present(JsonNode root, String field) {
        return root.has(field) && !root.get(field).isNull();
    }

    static SboGameplay.GameProperties readGameProperties(JsonNode root) {
        if (!present(root, "gameProperties")) return null;
        var gp = root.get("gameProperties");
        return new SboGameplay.GameProperties(
                gp.has("numericId") ? gp.get("numericId").asInt() : -1,
                gp.has("hardness") ? (float) gp.get("hardness").asDouble() : 1.0f,
                !gp.has("solid") || gp.get("solid").asBoolean(),
                !gp.has("breakable") || gp.get("breakable").asBoolean(),
                gp.has("atlasX") ? gp.get("atlasX").asInt() : -1,
                gp.has("atlasY") ? gp.get("atlasY").asInt() : -1,
                gp.has("flower") && gp.get("flower").asBoolean(),
                gp.has("stackable") && gp.get("stackable").asBoolean(),
                gp.has("maxStackSize") ? gp.get("maxStackSize").asInt() : 64,
                gp.has("category") ? gp.get("category").asText() : null,
                !gp.has("placeable") || gp.get("placeable").asBoolean(),
                gp.hasNonNull("material") ? gp.get("material").asText() : null,
                gp.has("requiredTier") ? readTier(gp.get("requiredTier"), "gameProperties.requiredTier") : 0,
                gp.has("facing") && gp.get("facing").asBoolean());
    }

    static SboGameplay.RecipeData readRecipes(JsonNode root) {
        if (!present(root, "recipes")) return null;
        var recipesNode = root.get("recipes");
        List<SboGameplay.AssemblyRecipe> assembly = new ArrayList<>();
        for (var rNode : recipesNode.path("assembly")) {
            addRecipe(assembly, () -> readAssembly(rNode));
        }
        // Grid patterns (SBO 1.4 until the crafting rework): only their ingredient counts matter now.
        for (var rNode : recipesNode.path("shaped")) {
            addRecipe(assembly, () -> readShaped(rNode));
        }
        return assembly.isEmpty() ? null : new SboGameplay.RecipeData(assembly);
    }

    /** Adds a recipe unless it is invalid, or the same recipe is already there (mirrored grid patterns). */
    private static void addRecipe(List<SboGameplay.AssemblyRecipe> out, Supplier<SboGameplay.AssemblyRecipe> read) {
        try {
            SboGameplay.AssemblyRecipe recipe = read.get();
            if (out.stream().noneMatch(r -> sameRecipe(r, recipe))) {
                out.add(recipe);
            }
        } catch (IllegalArgumentException ex) {
            logger.warn("Skipping invalid recipe in manifest: {}", ex.getMessage());
        }
    }

    private static boolean sameRecipe(SboGameplay.AssemblyRecipe a, SboGameplay.AssemblyRecipe b) {
        return a.outputCount() == b.outputCount()
                && Set.copyOf(a.ingredients()).equals(Set.copyOf(b.ingredients()));
    }

    private static SboGameplay.AssemblyRecipe readAssembly(JsonNode rNode) {
        List<SboGameplay.RecipeIngredient> ingredients = new ArrayList<>();
        for (var i : rNode.path("ingredients")) {
            ingredients.add(new SboGameplay.RecipeIngredient(i.path("item").asText(""), i.path("count").asInt(1)));
        }
        return new SboGameplay.AssemblyRecipe(ingredients, rNode.path("outputCount").asInt(1),
                rNode.path("alwaysSucceeds").asBoolean(false));
    }

    private static SboGameplay.AssemblyRecipe readShaped(JsonNode rNode) {
        List<SboGameplay.RecipeIngredient> cells = new ArrayList<>();
        for (var slot : rNode.path("pattern")) {
            if (!slot.isNull() && !slot.asText().isBlank()) {
                cells.add(new SboGameplay.RecipeIngredient(slot.asText(), 1));
            }
        }
        return new SboGameplay.AssemblyRecipe(cells, rNode.path("outputCount").asInt(1), false);
    }

    static SboGameplay.SmeltingRecipeData readSmelting(JsonNode root) {
        if (!present(root, "smeltingRecipes")) return null;
        var smeltNode = root.get("smeltingRecipes");
        List<SboGameplay.SmeltingRecipeEntry> list = new ArrayList<>();
        if (smeltNode.has("recipes") && smeltNode.get("recipes").isArray()) {
            for (var rNode : smeltNode.get("recipes")) {
                String input = rNode.has("input") ? rNode.get("input").asText() : "";
                int outputCount = rNode.has("outputCount") ? rNode.get("outputCount").asInt() : 1;
                try {
                    list.add(new SboGameplay.SmeltingRecipeEntry(input, outputCount));
                } catch (IllegalArgumentException ex) {
                    logger.warn("Skipping invalid smelting recipe in manifest: {}", ex.getMessage());
                }
            }
        }
        return list.isEmpty() ? null : new SboGameplay.SmeltingRecipeData(list);
    }

    static List<String> readDictionaries(JsonNode root) {
        if (!present(root, "dictionaries")) return List.of();
        var node = root.get("dictionaries");
        if (!node.isArray()) {
            logger.warn("Ignoring non-array 'dictionaries' in manifest");
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (var id : node) {
            if (id.isTextual()) ids.add(id.asText());
        }
        return ids; // the record strips blanks/duplicates
    }

    static List<String> readConnectTags(JsonNode root) {
        if (!present(root, "connectTags")) return List.of();
        var node = root.get("connectTags");
        if (!node.isArray()) {
            logger.warn("Ignoring non-array 'connectTags' in manifest");
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (var tag : node) {
            if (tag.isTextual()) tags.add(tag.asText());
        }
        return tags; // the record strips blanks/duplicates
    }

    /**
     * The {@code multipart} section. A malformed part is skipped (logged), so one bad row can't
     * strip a block of its whole shape; a section with no valid part reads as absent.
     */
    static MultipartData readMultipart(JsonNode root) {
        if (!present(root, "multipart")) return null;
        var node = root.get("multipart");
        if (!node.isArray()) {
            logger.warn("Ignoring non-array 'multipart' in manifest");
            return null;
        }
        List<MultipartData.Part> parts = new ArrayList<>();
        for (var pNode : node) {
            try {
                parts.add(readPart(pNode));
            } catch (IllegalArgumentException ex) {
                logger.warn("Skipping invalid multipart part in manifest: {}", ex.getMessage());
            }
        }
        return parts.isEmpty() ? null : new MultipartData(parts);
    }

    private static MultipartData.Part readPart(JsonNode pNode) {
        String state = pNode.hasNonNull("state") ? pNode.get("state").asText() : "";
        var when = new java.util.EnumMap<MultipartData.Side, MultipartData.Condition>(MultipartData.Side.class);
        JsonNode whenNode = pNode.get("when");
        if (whenNode != null && whenNode.isObject()) {
            var fields = whenNode.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                MultipartData.Side side = MultipartData.Side.ofKey(field.getKey());
                if (side == null) {
                    throw new IllegalArgumentException("unknown side '" + field.getKey() + "'");
                }
                when.put(side, MultipartData.Condition.parse(field.getValue().asText()));
            }
        }
        List<MultipartData.Box> boxes = new ArrayList<>();
        JsonNode boxesNode = pNode.get("boxes");
        if (boxesNode != null && boxesNode.isArray()) {
            for (var b : boxesNode) {
                if (!b.isArray() || b.size() != 6) {
                    throw new IllegalArgumentException("a box is [minX, minY, minZ, maxX, maxY, maxZ]");
                }
                boxes.add(new MultipartData.Box((float) b.get(0).asDouble(), (float) b.get(1).asDouble(),
                        (float) b.get(2).asDouble(), (float) b.get(3).asDouble(), (float) b.get(4).asDouble(),
                        (float) b.get(5).asDouble()));
            }
        }
        return new MultipartData.Part(state, when, boxes);
    }

    static SboGameplay.FuelTableData readFuelTable(JsonNode root) {
        if (!present(root, "fuelTable")) return null;
        var node = root.get("fuelTable");
        List<SboGameplay.FuelTableEntry> list = new ArrayList<>();
        if (node.has("entries") && node.get("entries").isArray()) {
            for (var e : node.get("entries")) {
                String ingredient = e.has("ingredient") ? e.get("ingredient").asText() : "";
                int burnTicks = e.has("burnTicks") ? e.get("burnTicks").asInt() : 0;
                try {
                    list.add(new SboGameplay.FuelTableEntry(ingredient, burnTicks));
                } catch (IllegalArgumentException ex) {
                    logger.warn("Skipping invalid fuel table entry in manifest: {}", ex.getMessage());
                }
            }
        }
        return new SboGameplay.FuelTableData(list);
    }

    static SboGameplay.FuelData readFuel(JsonNode root) {
        if (!present(root, "fuel")) return null;
        var fuelNode = root.get("fuel");
        int burnTicks = fuelNode.has("burnTicks") ? fuelNode.get("burnTicks").asInt() : 0;
        if (burnTicks <= 0) return null;
        try {
            return new SboGameplay.FuelData(burnTicks);
        } catch (IllegalArgumentException ex) {
            logger.warn("Skipping invalid fuel block in manifest: {}", ex.getMessage());
            return null;
        }
    }

    /**
     * The {@code drops} section: null when absent (or not an object) so the game keeps its default
     * rule; a present section always yields a table, even an empty one ("drops nothing").
     */
    static SboGameplay.DropData readDrops(JsonNode root) {
        if (!present(root, "drops") || !root.get("drops").isObject()) return null;
        var dropsNode = root.get("drops");
        List<SboGameplay.DropEntry> defaults = readDropEntries(dropsNode.get("default"), "default");
        List<SboGameplay.ToolDropOverride> overrides = new ArrayList<>();
        if (dropsNode.has("byTool") && dropsNode.get("byTool").isArray()) {
            for (var oNode : dropsNode.get("byTool")) {
                String tool = oNode.has("tool") ? oNode.get("tool").asText() : "";
                List<SboGameplay.DropEntry> lines = readDropEntries(oNode.get("drops"), "byTool[" + tool + "]");
                try {
                    overrides.add(new SboGameplay.ToolDropOverride(tool, lines));
                } catch (IllegalArgumentException ex) {
                    logger.warn("Skipping invalid tool drop override in manifest: {}", ex.getMessage());
                }
            }
        }
        try {
            return new SboGameplay.DropData(defaults, overrides);
        } catch (IllegalArgumentException ex) {
            logger.warn("Ignoring invalid drops block in manifest: {}", ex.getMessage());
            return null;
        }
    }

    private static List<SboGameplay.DropEntry> readDropEntries(JsonNode arr, String where) {
        List<SboGameplay.DropEntry> out = new ArrayList<>();
        if (arr == null || !arr.isArray()) return out;
        for (var dNode : arr) {
            String objectId = dNode.has("objectId") ? dNode.get("objectId").asText() : "";
            int min = dNode.has("min") ? dNode.get("min").asInt() : 1;
            int max = dNode.has("max") ? dNode.get("max").asInt() : min;
            float chance = dNode.has("chance") ? (float) dNode.get("chance").asDouble() : 1f;
            try {
                out.add(new SboGameplay.DropEntry(objectId, min, max, chance));
            } catch (IllegalArgumentException ex) {
                logger.warn("Skipping invalid drop entry ({}) in manifest: {}", where, ex.getMessage());
            }
        }
        return out;
    }

    /** The {@code tool} section; a malformed one degrades to "not a mining tool" (logged). */
    static SboGameplay.ToolData readTool(JsonNode root) {
        if (!present(root, "tool") || !root.get("tool").isObject()) return null;
        var t = root.get("tool");
        List<String> materials = new ArrayList<>();
        if (t.has("materials") && t.get("materials").isArray()) {
            for (var m : t.get("materials")) materials.add(m.asText());
        }
        try {
            return new SboGameplay.ToolData(
                    t.has("toolClass") ? t.get("toolClass").asText() : "",
                    t.has("tier") ? readTier(t.get("tier"), "tool.tier") : 0,
                    t.has("speedMultiplier") ? (float) t.get("speedMultiplier").asDouble() : 1.0f,
                    materials,
                    t.hasNonNull("durability") ? t.get("durability").asInt() : null,
                    t.hasNonNull("attackDamage") ? (float) t.get("attackDamage").asDouble() : null);
        } catch (IllegalArgumentException ex) {
            logger.warn("Ignoring invalid tool block in manifest: {}", ex.getMessage());
            return null;
        }
    }

    /** The {@code weapon} section; a malformed one degrades to "not a weapon" (logged). */
    static SboGameplay.WeaponData readWeapon(JsonNode root) {
        if (!present(root, "weapon") || !root.get("weapon").isObject()) return null;
        var w = root.get("weapon");
        try {
            return new SboGameplay.WeaponData(
                    w.has("group") ? w.get("group").asText() : "",
                    w.has("damageType") ? w.get("damageType").asText() : "",
                    w.hasNonNull("dice") ? DamageDice.parse(w.get("dice").asText())
                            : DamageDice.flat(w.has("damage") ? (float) w.get("damage").asDouble() : -1f),
                    w.has("swingSeconds") ? (float) w.get("swingSeconds").asDouble() : 0f);
        } catch (IllegalArgumentException ex) {
            logger.warn("Ignoring invalid weapon block in manifest: {}", ex.getMessage());
            return null;
        }
    }

    /** The {@code held} section (#458); a malformed one degrades to the held kind's default grip (logged). */
    static SboGameplay.HeldData readHeld(JsonNode root) {
        if (!present(root, "held") || !root.get("held").isObject()) return null;
        try {
            return heldOf(root.get("held"));
        } catch (IllegalArgumentException ex) {
            logger.warn("Ignoring invalid held block in manifest: {}", ex.getMessage());
            return null;
        }
    }

    /**
     * One {@code held} object ({@code socket}, {@code position}, {@code rotation}, {@code scale}); throws
     * {@link IllegalArgumentException} when malformed (the held-grip defaults file reads its entries with it).
     */
    public static SboGameplay.HeldData heldOf(JsonNode h) {
        if (h == null || !h.isObject()) throw new IllegalArgumentException("held must be an object");
        java.util.LinkedHashMap<String, SboGameplay.HeldPoint> points = new java.util.LinkedHashMap<>();
        JsonNode p = h.get("points");
        if (p != null && !p.isNull()) {
            if (!p.isObject()) throw new IllegalArgumentException("held points must be an object");
            for (var it = p.fields(); it.hasNext(); ) {
                var e = it.next();
                if (!e.getValue().isObject()) throw new IllegalArgumentException("held point " + e.getKey() + " must be an object");
                points.put(e.getKey(), new SboGameplay.HeldPoint(readVec3(e.getValue().get("position")),
                        readVec3(e.getValue().get("rotation"))));
            }
        }
        return new SboGameplay.HeldData(
                h.has("socket") ? h.get("socket").asText() : "",
                readVec3(h.get("position")),
                readVec3(h.get("rotation")),
                h.has("scale") ? (float) h.get("scale").asDouble() : 1f,
                points);
    }

    /** {@code [x, y, z]}; absent = zero, anything else malformed throws. */
    static SboGameplay.Vec3 readVec3(JsonNode node) {
        if (node == null || node.isNull()) return SboGameplay.Vec3.ZERO;
        if (!node.isArray() || node.size() != 3) {
            throw new IllegalArgumentException("a vector must be [x, y, z]");
        }
        for (JsonNode c : node) {
            if (!c.isNumber()) throw new IllegalArgumentException("a vector component must be a number");
        }
        return new SboGameplay.Vec3((float) node.get(0).asDouble(), (float) node.get(1).asDouble(),
                (float) node.get(2).asDouble());
    }

    /** A tier written as an int or a tier name ("stone"); unreadable values become 0 with a warning. */
    private static int readTier(JsonNode node, String where) {
        if (node == null || node.isNull()) return 0;
        if (node.isNumber()) return node.asInt();
        int tier = ToolMiningRules.parseTier(node.asText());
        if (tier < 0) {
            logger.warn("Unknown tier '{}' at {} — treating as 0", node.asText(), where);
            return 0;
        }
        return tier;
    }
}
