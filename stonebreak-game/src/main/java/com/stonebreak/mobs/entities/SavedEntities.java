package com.stonebreak.mobs.entities;

import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.SavesAbi.sbg_saved_entity;
import com.stonebreak.abi.SavesAbi.sbg_saved_text;
import com.stonebreak.abi.SavesAbi.sbg_saved_value;
import com.stonebreak.abi.Scratch;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.chicken.Chicken;
import com.stonebreak.mobs.cow.Cow;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goose.Goose;
import com.stonebreak.mobs.sheep.Sheep;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

/**
 * What each kind of entity keeps in its save beside the values all of them have, and how one is made again from that. Everything else of a save, and
 * the values themselves, are libstonebreak's. What a kind keeps is also listed there ({@code entity_record.cpp}): it says what must not be missing.
 */
final class SavedEntities {

    private static final Logger LOGGER = LoggerFactory.getLogger(SavedEntities.class);

    private SavedEntities() {
    }

    /** False for one that is not saved. */
    static boolean keep(Entity entity, MemorySegment to) {
        if (!entity.isPersistent()) return false;
        try (Scratch s = Scratch.open()) {
            Kept kept = new Kept(s, to);
            switch (entity) {
                case Cow cow -> kept.text("textureVariant", cow.getTextureVariant()).flag("canBeMilked", cow.isCanBeMilked())
                    .real("milkRegenTimer", cow.getMilkRegenTimer()).text("aiState", stateOf(cow));
                case Sheep sheep -> kept.text("textureVariant", sheep.getTextureVariant()).text("aiState", stateOf(sheep));
                case Chicken chicken -> kept.text("aiState", stateOf(chicken));
                case Goose goose -> kept.text("aiState", stateOf(goose));
                case Goblin goblin -> kept.text("loadout", goblin.getLoadout().encode()); // in the middle of a blow it would only repeat half of it
                default -> {
                    LOGGER.warn("Nothing says how a {} is saved", entity.getType());
                    return false;
                }
            }
            return true;
        }
    }

    private static String stateOf(LivingEntity mob) {
        return mob.getAI() != null ? mob.getAI().getCurrentState().name() : "IDLE";
    }

    /** The one that was saved, whose values are set afterwards; null when it does not come back. */
    static Entity make(MemorySegment saved, World world) {
        EntityType type = null;
        try {
            MemorySegment from = saved.reinterpret(sbg_saved_entity.BYTES);
            type = EntityType.values()[sbg_saved_entity.get_type(from)];
            Values kept = new Values(from);
            Vector3d at = new Vector3d(sbg_saved_entity.get_position(from, 0), sbg_saved_entity.get_position(from, 1), sbg_saved_entity.get_position(from, 2));
            return switch (type) {
                case BLOCK_DROP -> new BlockDrop(world, at, BlockType.valueOf(kept.text("blockType")));
                case ITEM_DROP -> itemDrop(kept, at, world);
                case COW -> {
                    Cow cow = new Cow(world, at, kept.text("textureVariant"));
                    cow.setCanBeMilked(kept.flag("canBeMilked"));
                    cow.setMilkRegenTimer(kept.real("milkRegenTimer"));
                    yield doing(cow, kept);
                }
                case CHICKEN -> doing(new Chicken(world, at), kept);
                case GOOSE -> new Goose(world, at);
                case SHEEP -> doing(new Sheep(world, at, kept.text("textureVariant")), kept);
                case GOBLIN -> new Goblin(world, at, GoblinLoadout.decode(kept.text("loadout")));
                case DINGHY -> new Dinghy(world, at, 0f); // it knows itself how it comes back
                default -> {
                    LOGGER.warn("Nothing says how a saved {} comes back", type);
                    yield null;
                }
            };
        } catch (RuntimeException e) {
            LOGGER.error("A saved {} could not be made again", type, e);
            return null;
        }
    }

    private static Entity itemDrop(Values kept, Vector3d at, World world) {
        int id = kept.whole("itemId"), count = kept.whole("itemCount");
        ItemStack stack;
        if (kept.flag("isBlockType")) {
            BlockType block = BlockType.getById(id);
            stack = block == null ? null : new ItemStack(block, count);
        } else {
            ItemType item = ItemType.getById(id);
            stack = item == null ? null : new ItemStack(item, count, kept.text("itemState"));
        }
        if (stack == null) {
            LOGGER.warn("A saved drop is of item {}, which there is not", id);
            return null;
        }
        return new ItemDrop(world, at, stack);
    }

    /** Goes on with what it was doing. A state nobody knows any more leaves it at what a new one does. */
    private static LivingEntity doing(LivingEntity mob, Values kept) {
        String state = kept.text("aiState");
        if (state == null || mob.getAI() == null) return mob;
        try {
            mob.getAI().setState(MobBehaviorState.valueOf(state));
        } catch (IllegalArgumentException ignored) {
            // as said above
        }
        return mob;
    }

    private record Kept(Scratch s, MemorySegment to) {
        Kept text(String name, String value) {
            LivingAbi.sbg_kept_text(to, s.of(name), s.of(value));
            return this;
        }

        Kept whole(String name, int value) {
            LivingAbi.sbg_kept_whole(to, s.of(name), value);
            return this;
        }

        Kept real(String name, float value) {
            LivingAbi.sbg_kept_real(to, s.of(name), value);
            return this;
        }

        Kept flag(String name, boolean value) {
            LivingAbi.sbg_kept_flag(to, s.of(name), value ? 1 : 0);
            return this;
        }
    }

    /** What is not there is 0, false or null. */
    private record Values(MemorySegment row, int count) {
        Values(MemorySegment entity) {
            this(sbg_saved_entity.get_values(entity).reinterpret(sbg_saved_value.BYTES * sbg_saved_entity.get_value_count(entity)),
                sbg_saved_entity.get_value_count(entity));
        }

        private long find(String name) {
            for (int i = 0; i < count; i++) {
                long at = sbg_saved_value.BYTES * i;
                if (name.equals(string(sbg_saved_value.slice_name(row, at)))) return at;
            }
            return -1;
        }

        private static String string(MemorySegment text) {
            MemorySegment data = sbg_saved_text.get_data(text);
            long size = sbg_saved_text.get_size(text);
            return size == 0 ? "" : new String(data.reinterpret(size).toArray(java.lang.foreign.ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
        }

        String text(String name) {
            long at = find(name);
            return at < 0 || sbg_saved_value.get_kind(row, at) == SavesAbi.SBG_VALUE_NONE ? null : string(sbg_saved_value.slice_text(row, at));
        }

        int whole(String name) {
            long at = find(name);
            return at < 0 ? 0 : sbg_saved_value.get_whole(row, at);
        }

        float real(String name) {
            long at = find(name);
            return at < 0 ? 0f : sbg_saved_value.get_real(row, at);
        }

        boolean flag(String name) {
            return whole(name) != 0;
        }
    }
}
