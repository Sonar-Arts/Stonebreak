package com.stonebreak.gameplay;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ContentAbi;
import com.stonebreak.abi.ContentAbi.sbg_condition;
import com.stonebreak.abi.ContentAbi.sbg_drop;
import com.stonebreak.abi.ContentAbi.sbg_drops;
import com.stonebreak.abi.ContentAbi.sbg_fuel;
import com.stonebreak.abi.ContentAbi.sbg_fuel_table;
import com.stonebreak.abi.ContentAbi.sbg_gameplay;
import com.stonebreak.abi.ContentAbi.sbg_held;
import com.stonebreak.abi.ContentAbi.sbg_held_point;
import com.stonebreak.abi.ContentAbi.sbg_ingredient;
import com.stonebreak.abi.ContentAbi.sbg_part;
import com.stonebreak.abi.ContentAbi.sbg_properties;
import com.stonebreak.abi.ContentAbi.sbg_recipe;
import com.stonebreak.abi.ContentAbi.sbg_smelting;
import com.stonebreak.abi.ContentAbi.sbg_tool;
import com.stonebreak.abi.ContentAbi.sbg_tool_drops;
import com.stonebreak.abi.ContentAbi.sbg_weapon;
import com.stonebreak.abi.ContentAbi.sbg_dice;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * {@link SboGameplay} as Java has it, copied from what libstonebreak read ({@code sbg_gameplay}, {@code stonebreak/content.h}). What counts as
 * malformed and what becomes of it is decided there.
 */
public final class SboGameplayCodec {

    private SboGameplayCodec() {
    }

    /** From the JSON of an SBO's {@code "stonebreak:gameplay"} extension. @throws IllegalArgumentException when it is no JSON object */
    public static SboGameplay decode(String json) {
        MemorySegment read;
        try (Scratch s = Scratch.open()) {
            read = ContentAbi.sbg_gameplay_read(s.of(json));
        }
        if (read.equals(MemorySegment.NULL)) throw new IllegalArgumentException(GameLibrary.error());
        try {
            return of(read);
        } finally {
            ContentAbi.sbg_gameplay_drop(read);
        }
    }

    /** A copy of a {@code sbg_gameplay}. */
    public static SboGameplay of(MemorySegment gameplay) {
        MemorySegment g = gameplay.reinterpret(sbg_gameplay.BYTES);
        List<SboGameplay.AssemblyRecipe> recipes = list(sbg_gameplay.get_recipes(g), sbg_gameplay.get_recipe_count(g), sbg_recipe.BYTES,
            (s, o) -> new SboGameplay.AssemblyRecipe(
                list(sbg_recipe.get_ingredients(s, o), sbg_recipe.get_ingredient_count(s, o), sbg_ingredient.BYTES,
                    (i, at) -> new SboGameplay.RecipeIngredient(NativeApi.text(sbg_ingredient.get_item(i, at)), sbg_ingredient.get_count(i, at))),
                sbg_recipe.get_output_count(s, o), sbg_recipe.get_always_succeeds(s, o) != 0));
        List<SboGameplay.SmeltingRecipeEntry> smelting = list(sbg_gameplay.get_smelting(g), sbg_gameplay.get_smelting_count(g), sbg_smelting.BYTES,
            (s, o) -> new SboGameplay.SmeltingRecipeEntry(NativeApi.text(sbg_smelting.get_input(s, o)), sbg_smelting.get_output_count(s, o)));
        int burns = sbg_gameplay.get_burn_ticks(g);
        List<MultipartData.Part> parts = list(sbg_gameplay.get_parts(g), sbg_gameplay.get_part_count(g), sbg_part.BYTES, SboGameplayCodec::part);
        return new SboGameplay(
            one(sbg_gameplay.get_properties(g), sbg_properties.BYTES, SboGameplayCodec::properties),
            recipes.isEmpty() ? null : new SboGameplay.RecipeData(recipes),
            smelting.isEmpty() ? null : new SboGameplay.SmeltingRecipeData(smelting),
            burns > 0 ? new SboGameplay.FuelData(burns) : null,
            one(sbg_gameplay.get_drops(g), sbg_drops.BYTES, SboGameplayCodec::drops),
            one(sbg_gameplay.get_tool(g), sbg_tool.BYTES, SboGameplayCodec::tool),
            one(sbg_gameplay.get_weapon(g), sbg_weapon.BYTES, SboGameplayCodec::weapon),
            texts(sbg_gameplay.get_dictionaries(g), sbg_gameplay.get_dictionary_count(g)),
            one(sbg_gameplay.get_fuel_table(g), sbg_fuel_table.BYTES, (s, at) -> new SboGameplay.FuelTableData(
                list(sbg_fuel_table.get_entries(s), sbg_fuel_table.get_count(s), sbg_fuel.BYTES,
                    (e, o) -> new SboGameplay.FuelTableEntry(NativeApi.text(sbg_fuel.get_ingredient(e, o)), sbg_fuel.get_burn_ticks(e, o))))),
            texts(sbg_gameplay.get_connect_tags(g), sbg_gameplay.get_connect_tag_count(g)),
            parts.isEmpty() ? null : new MultipartData(parts),
            one(sbg_gameplay.get_held(g), sbg_held.BYTES, SboGameplayCodec::held));
    }

    private static SboGameplay.GameProperties properties(MemorySegment p, long at) {
        return new SboGameplay.GameProperties(sbg_properties.get_number(p), sbg_properties.get_hardness(p), sbg_properties.get_solid(p) != 0,
            sbg_properties.get_breakable(p) != 0, sbg_properties.get_atlas_x(p), sbg_properties.get_atlas_y(p), sbg_properties.get_flower(p) != 0,
            sbg_properties.get_stackable(p) != 0, sbg_properties.get_max_stack(p), NativeApi.text(sbg_properties.get_category(p)),
            sbg_properties.get_placeable(p) != 0, NativeApi.text(sbg_properties.get_material(p)), sbg_properties.get_required_tier(p),
            sbg_properties.get_facing(p) != 0);
    }

    private static SboGameplay.DropData drops(MemorySegment d, long at) {
        return new SboGameplay.DropData(dropLines(sbg_drops.get_drops(d), sbg_drops.get_count(d)),
            list(sbg_drops.get_by_tool(d), sbg_drops.get_by_tool_count(d), sbg_tool_drops.BYTES, (t, o) -> new SboGameplay.ToolDropOverride(
                NativeApi.text(sbg_tool_drops.get_tool(t, o)), dropLines(sbg_tool_drops.get_drops(t, o), sbg_tool_drops.get_count(t, o)))));
    }

    private static List<SboGameplay.DropEntry> dropLines(MemorySegment lines, int count) {
        return list(lines, count, sbg_drop.BYTES, (d, o) -> new SboGameplay.DropEntry(NativeApi.text(sbg_drop.get_object(d, o)),
            sbg_drop.get_min(d, o), sbg_drop.get_max(d, o), sbg_drop.get_chance(d, o)));
    }

    private static SboGameplay.ToolData tool(MemorySegment t, long at) {
        int durability = sbg_tool.get_durability(t);
        float damage = sbg_tool.get_attack_damage(t);
        return new SboGameplay.ToolData(NativeApi.text(sbg_tool.get_tool_class(t)), sbg_tool.get_tier(t), sbg_tool.get_speed(t),
            texts(sbg_tool.get_materials(t), sbg_tool.get_material_count(t)), durability > 0 ? durability : null, damage >= 0 ? damage : null);
    }

    private static SboGameplay.WeaponData weapon(MemorySegment w, long at) {
        return new SboGameplay.WeaponData(NativeApi.text(sbg_weapon.get_group(w)), NativeApi.text(sbg_weapon.get_damage_type(w)),
            new DamageDice(sbg_dice.get_count(w, sbg_weapon.dice), sbg_dice.get_sides(w, sbg_weapon.dice), sbg_dice.get_bonus(w, sbg_weapon.dice)),
            sbg_weapon.get_swing_seconds(w));
    }

    private static MultipartData.Part part(MemorySegment p, long at) {
        Map<MultipartData.Side, MultipartData.Condition> when = new EnumMap<>(MultipartData.Side.class);
        for (var c : list(sbg_part.get_when(p, at), sbg_part.get_condition_count(p, at), sbg_condition.BYTES, (s, o) -> Map.entry(
                MultipartData.Side.values()[sbg_condition.get_side(s, o)], new MultipartData.Condition(
                    MultipartData.Test.values()[sbg_condition.get_test(s, o)], NativeApi.text(sbg_condition.get_tag(s, o)),
                    sbg_condition.get_negate(s, o) != 0)))) {
            when.put(c.getKey(), c.getValue());
        }
        List<MultipartData.Box> boxes = list(sbg_part.get_boxes(p, at), sbg_part.get_box_count(p, at), 24, (b, o) -> new MultipartData.Box(
            number(b, o, 0), number(b, o, 1), number(b, o, 2), number(b, o, 3), number(b, o, 4), number(b, o, 5)));
        return new MultipartData.Part(NativeApi.text(sbg_part.get_state(p, at)), when, boxes);
    }

    private static float number(MemorySegment s, long at, int index) {
        return s.get(ValueLayout.JAVA_FLOAT, at + 4L * index);
    }

    /** A copy of a {@code sbg_held}. */
    public static SboGameplay.HeldData held(MemorySegment held) {
        return one(held, sbg_held.BYTES, SboGameplayCodec::held);
    }

    private static SboGameplay.HeldData held(MemorySegment h, long at) {
        Map<String, SboGameplay.HeldPoint> points = new LinkedHashMap<>();
        for (var p : list(sbg_held.get_points(h), sbg_held.get_point_count(h), sbg_held_point.BYTES, (s, o) -> Map.entry(
                NativeApi.text(sbg_held_point.get_name(s, o)),
                new SboGameplay.HeldPoint(vector(s, o + sbg_held_point.position), vector(s, o + sbg_held_point.rotation))))) {
            points.put(p.getKey(), p.getValue());
        }
        return new SboGameplay.HeldData(NativeApi.text(sbg_held.get_socket(h)), vector(h, sbg_held.position), vector(h, sbg_held.rotation),
            sbg_held.get_scale(h), points);
    }

    private static SboGameplay.Vec3 vector(MemorySegment s, long at) {
        return new SboGameplay.Vec3(number(s, at, 0), number(s, at, 1), number(s, at, 2));
    }

    // ---- structs behind pointers --------------------------------------------------------------------

    private static <T> T one(MemorySegment pointer, long bytes, BiFunction<MemorySegment, Long, T> read) {
        return pointer.equals(MemorySegment.NULL) ? null : read.apply(pointer.reinterpret(bytes), 0L);
    }

    private static <T> List<T> list(MemorySegment pointer, int count, long bytes, BiFunction<MemorySegment, Long, T> read) {
        if (count == 0) return List.of();
        MemorySegment all = pointer.reinterpret(bytes * count);
        List<T> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(read.apply(all, bytes * i));
        return List.copyOf(out);
    }

    private static List<String> texts(MemorySegment pointer, int count) {
        return list(pointer, count, ValueLayout.ADDRESS.byteSize(), (s, o) -> NativeApi.text(s.get(ValueLayout.ADDRESS, o)));
    }
}
