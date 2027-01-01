package com.stonebreak.world.save.serialization;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.SavesAbi.sbg_saved_entities;
import com.stonebreak.abi.SavesAbi.sbg_saved_entity;
import com.stonebreak.abi.SavesAbi.sbg_saved_value;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.world.save.model.EntityData;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.stonebreak.world.save.serialization.SavedMemory.text;

/**
 * The entities a cube keeps, as the bytes of its section {@link #SECTION} (see {@code world/chunk/Cube}). The format is libstonebreak's
 * ({@code stonebreak/saves.h}); this only moves the values.
 */
public final class EntitySectionCodec {

    /** Name of the cube blob section holding the cube's persistent entities. */
    public static final String SECTION = "entities";

    private EntitySectionCodec() {
    }

    /** The section bytes for {@code entities}; null for none (= remove the section). */
    public static byte[] encode(List<EntityData> entities) {
        if (entities == null || entities.isEmpty()) return null;
        try (Scratch s = Scratch.open()) {
            MemorySegment row = SavedMemory.struct(s, sbg_saved_entity.BYTES * entities.size());
            for (int i = 0; i < entities.size(); i++) write(s, row.asSlice(sbg_saved_entity.BYTES * i, sbg_saved_entity.BYTES), entities.get(i));
            return SavedMemory.result(s, (out, cap) -> SavesAbi.sbg_saved_entities_text(row, entities.size(), out, cap));
        }
    }

    /**
     * The entities of a section; null/empty bytes = no entities.
     *
     * @throws IOException for a damaged one. Callers log and drop it - never let one bad cube stop a world from loading
     */
    public static List<EntityData> decode(byte[] section) throws IOException {
        if (section == null || section.length == 0) return List.of();
        try (Scratch s = Scratch.open()) {
            MemorySegment bytes = SavedMemory.bytes(s, section);
            List<EntityData> entities = SavedMemory.read(() -> SavesAbi.sbg_saved_entities_read(GameContent.handle(), bytes, section.length),
                sbg_saved_entities.BYTES, EntitySectionCodec::all, SavesAbi::sbg_saved_entities_drop);
            if (entities == null) throw new IOException(GameLibrary.error());
            return entities;
        }
    }

    private static void write(Scratch s, MemorySegment to, EntityData e) {
        sbg_saved_entity.set_type(to, e.getEntityType().ordinal());
        sbg_saved_entity.set_alive(to, e.isAlive() ? 1 : 0);
        Vector3d position = e.getPosition();
        Vector3f velocity = e.getVelocity(), rotation = e.getRotation();
        for (int i = 0; i < 3; i++) {
            sbg_saved_entity.set_position(to, i, position.get(i));
            sbg_saved_entity.set_velocity(to, i, velocity.get(i));
            sbg_saved_entity.set_rotation(to, i, rotation.get(i));
        }
        sbg_saved_entity.set_health(to, e.getHealth());
        sbg_saved_entity.set_most_health(to, e.getMaxHealth());
        sbg_saved_entity.set_age(to, e.getAge());
        Map<String, Object> values = e.getCustomData();
        MemorySegment row = SavedMemory.struct(s, sbg_saved_value.BYTES * values.size());
        long at = 0;
        for (Map.Entry<String, Object> value : values.entrySet()) {
            text(s, sbg_saved_value.slice_name(row, at), value.getKey());
            write(s, row.asSlice(at, sbg_saved_value.BYTES), value.getValue());
            at += sbg_saved_value.BYTES;
        }
        sbg_saved_entity.set_values(to, row);
        sbg_saved_entity.set_value_count(to, values.size());
        text(s, sbg_saved_entity.slice_blobs(to, 0), e.getScriptData());
    }

    private static void write(Scratch s, MemorySegment to, Object value) {
        switch (value) {
            case null -> sbg_saved_value.set_kind(to, SavesAbi.SBG_VALUE_NONE);
            case BlockType block -> {
                sbg_saved_value.set_kind(to, SavesAbi.SBG_VALUE_BLOCK);
                text(s, sbg_saved_value.slice_text(to, 0), block.name());
            }
            case String text -> {
                sbg_saved_value.set_kind(to, SavesAbi.SBG_VALUE_TEXT);
                text(s, sbg_saved_value.slice_text(to, 0), text);
            }
            case Boolean flag -> {
                sbg_saved_value.set_kind(to, SavesAbi.SBG_VALUE_FLAG);
                sbg_saved_value.set_whole(to, flag ? 1 : 0);
            }
            case Integer whole -> {
                sbg_saved_value.set_kind(to, SavesAbi.SBG_VALUE_WHOLE);
                sbg_saved_value.set_whole(to, whole);
            }
            case Float real -> {
                sbg_saved_value.set_kind(to, SavesAbi.SBG_VALUE_REAL);
                sbg_saved_value.set_real(to, real);
            }
            default -> throw new IllegalArgumentException("An entity cannot keep a " + value.getClass().getName());
        }
    }

    private static List<EntityData> all(MemorySegment entities) {
        int count = sbg_saved_entities.get_count(entities);
        MemorySegment row = SavedMemory.row(sbg_saved_entities.get_all(entities), count, sbg_saved_entity.BYTES);
        List<EntityData> all = new ArrayList<>(count);
        for (int i = 0; i < count; i++) all.add(read(row.asSlice(sbg_saved_entity.BYTES * i, sbg_saved_entity.BYTES)));
        return all;
    }

    private static EntityData read(MemorySegment e) {
        int count = sbg_saved_entity.get_value_count(e);
        MemorySegment row = SavedMemory.row(sbg_saved_entity.get_values(e), count, sbg_saved_value.BYTES);
        Map<String, Object> values = new HashMap<>();
        for (int i = 0; i < count; i++) {
            MemorySegment value = row.asSlice(sbg_saved_value.BYTES * i, sbg_saved_value.BYTES);
            values.put(text(sbg_saved_value.slice_name(value, 0)), switch (sbg_saved_value.get_kind(value)) {
                case SavesAbi.SBG_VALUE_BLOCK -> BlockType.valueOf(text(sbg_saved_value.slice_text(value, 0)));
                case SavesAbi.SBG_VALUE_TEXT -> text(sbg_saved_value.slice_text(value, 0));
                case SavesAbi.SBG_VALUE_FLAG -> sbg_saved_value.get_whole(value) != 0;
                case SavesAbi.SBG_VALUE_WHOLE -> sbg_saved_value.get_whole(value);
                case SavesAbi.SBG_VALUE_REAL -> sbg_saved_value.get_real(value);
                default -> null;
            });
        }
        return EntityData.builder()
            .entityType(EntityType.values()[sbg_saved_entity.get_type(e)])
            .position(new Vector3d(sbg_saved_entity.get_position(e, 0), sbg_saved_entity.get_position(e, 1), sbg_saved_entity.get_position(e, 2)))
            .velocity(new Vector3f(sbg_saved_entity.get_velocity(e, 0), sbg_saved_entity.get_velocity(e, 1), sbg_saved_entity.get_velocity(e, 2)))
            .rotation(new Vector3f(sbg_saved_entity.get_rotation(e, 0), sbg_saved_entity.get_rotation(e, 1), sbg_saved_entity.get_rotation(e, 2)))
            .health(sbg_saved_entity.get_health(e))
            .maxHealth(sbg_saved_entity.get_most_health(e))
            .age(sbg_saved_entity.get_age(e))
            .alive(sbg_saved_entity.get_alive(e) != 0)
            .customData(values)
            .scriptData(text(sbg_saved_entity.slice_blobs(e, 0)))
            .build();
    }
}
