package com.stonebreak.world.save.serialization;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenCubeStoreCheck;
import com.stonebreak.frozen.FrozenEntitySectionCodec;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.world.save.SaveFuzz;
import com.stonebreak.world.save.diagnostics.CubeBlobCheck;
import com.stonebreak.world.save.model.EntityData;
import com.stonebreak.abi.SavesAbi;
import com.openmason.engine.cenda.NativeApi;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The entities of a cube by libstonebreak against the Java before it (#480): the same bytes written, and the same read from any. */
class SavedEntitiesParityTest {

    private static final EntityType[] KEPT = {EntityType.BLOCK_DROP, EntityType.ITEM_DROP, EntityType.COW, EntityType.CHICKEN, EntityType.GOOSE, EntityType.SHEEP, EntityType.GOBLIN, EntityType.DINGHY, EntityType.BASS};

    private int read, failed;

    private static EntityData entity(SaveFuzz f) {
        EntityType type = f.any(KEPT);
        EntityData.Builder b = EntityData.builder().entityType(type).position(new Vector3d(f.real(), f.real(), f.real())).velocity(new Vector3f(f.single(), f.single(), f.single()))
            .rotation(new Vector3f(f.single(), f.single(), f.single())).health(f.single()).maxHealth(f.single()).age(f.single()).alive(!f.one(5));
        switch (type) {
            case BLOCK_DROP -> b.addCustomData("blockType", f.any(BlockType.values())).addCustomData("despawnTimer", f.single()).addCustomData("stackCount", f.whole());
            case ITEM_DROP -> {
                b.addCustomData("itemId", f.whole()).addCustomData("isBlockType", f.one(2)).addCustomData("itemCount", f.whole()).addCustomData("despawnTimer", f.single()).addCustomData("stackCount", f.whole());
                if (f.one(2)) b.addCustomData("itemState", f.any("water", f.text()));
            }
            case COW -> b.addCustomData("textureVariant", f.one(9) ? null : f.any("angus", f.text())).addCustomData("canBeMilked", f.one(2)).addCustomData("milkRegenTimer", f.single()).addCustomData("aiState", "IDLE");
            case CHICKEN, GOOSE -> b.addCustomData("aiState", f.any("IDLE", "WANDERING", f.text()));
            case SHEEP -> b.addCustomData("textureVariant", "default").addCustomData("aiState", "GRAZING");
            case GOBLIN -> b.addCustomData("loadout", f.any("dagger|hood", f.text()));
            default -> {
            }
        }
        return b.build();
    }

    private static List<EntityData> some(SaveFuzz f) {
        List<EntityData> all = new ArrayList<>();
        for (int n = 1 + f.below(4); n > 0; n--) all.add(entity(f));
        return all;
    }

    private void same(byte[] section) {
        String expected = SaveFuzz.outcome(() -> FrozenEntitySectionCodec.decode(section));
        String now = SaveFuzz.outcome(() -> EntitySectionCodec.decode(section));
        // Java had no words for a section that ends within a number
        assertEquals(expected.replace("FAILS null", "FAILS the section ends early"), now, () -> new String(section, StandardCharsets.UTF_8));
        if (expected.startsWith("FAILS")) failed++;
        else read++;
    }

    @Test
    void theSameBytesBothWays() {
        SaveFuzz f = new SaveFuzz(480);
        for (int i = 0; i < SaveFuzz.rounds(1000); i++) {
            List<EntityData> all = some(f);
            byte[] section = FrozenEntitySectionCodec.encode(all);
            assertEquals(new String(section, StandardCharsets.UTF_8), new String(EntitySectionCodec.encode(all), StandardCharsets.UTF_8));
            assertArrayEquals(section, EntitySectionCodec.encode(all));
            same(section);
        }
        assertTrue(read > 500, "read " + read + ", failed " + failed);
    }

    /** One record with its right length, so that what is broken is the record. */
    private static byte[] section(byte[] record) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(1);
        out.writeInt(record.length);
        out.write(record);
        return bytes.toByteArray();
    }

    @Test
    void damagedRecordsAndSectionsReadTheSame() throws IOException {
        SaveFuzz f = new SaveFuzz(481);
        for (int i = 0; i < SaveFuzz.rounds(6000); i++) {
            byte[] one = FrozenEntitySectionCodec.encode(List.of(entity(f)));
            same(section(f.damaged(Arrays.copyOfRange(one, 8, one.length))));
        }
        for (int i = 0; i < SaveFuzz.rounds(2000); i++) same(f.damaged(FrozenEntitySectionCodec.encode(some(f))));
        assertTrue(read > 1500 && failed > 1500, "read " + read + ", failed " + failed);
    }

    @Test
    void theBytesOfACubeAreCheckedTheSame() throws IOException {
        SaveFuzz f = new SaveFuzz(482);
        int fine = 0, broken = 0;
        for (int i = 0; i < SaveFuzz.rounds(3000); i++) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(0x53424331);
            int sections = f.below(4);
            out.writeShort(sections);
            for (int n = 0; n < sections; n++) {
                boolean entities = f.one(2);
                byte[] name = (entities ? "entities" : f.name()).getBytes(StandardCharsets.UTF_8), data = entities ? FrozenEntitySectionCodec.encode(List.of(entity(f))) : new byte[f.below(20)];
                out.writeShort(name.length);
                out.write(name);
                out.writeInt(data.length);
                out.write(data);
            }
            byte[] blob = f.one(3) ? bytes.toByteArray() : f.damaged(bytes.toByteArray());
            String expected = FrozenCubeStoreCheck.checkBlob(blob), now = CubeBlobCheck.of(blob);
            // in Java's own words: "null"
            assertEquals(expected == null ? null : SaveFuzz.reason(expected).replace("(null)", "()"), now == null ? null : now.replace("(it ends early)", "()").replace("(the section ends early)", "()"));
            if (expected == null) fine++;
            else broken++;
        }
        assertTrue(fine > 500 && broken > 500, fine + " fine, " + broken + " broken");
    }

    @Test
    void everyTypeHasItsNumber() {
        EntityType[] types = EntityType.values();
        for (EntityType type : types) assertEquals(type.name(), NativeApi.text(SavesAbi.sbg_entity_type_name(type.ordinal())));
        assertEquals(java.lang.foreign.MemorySegment.NULL, SavesAbi.sbg_entity_type_name(types.length), "a new type goes into entity_record.cpp too");
    }
}
