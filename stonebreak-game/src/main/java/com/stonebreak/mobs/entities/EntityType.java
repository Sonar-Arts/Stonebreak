package com.stonebreak.mobs.entities;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_entity_type;
import com.stonebreak.items.weapon.DamageType;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * Every kind of entity there is. What each is like is libstonebreak's table ({@code sbg_entity_type}, {@code src/game/living/types.cpp}), whose order
 * this has: a type goes over the wire by it, so new ones come at the end, in both.
 */
public enum EntityType {
    COW, SHEEP, CHICKEN, GOOSE, GOBLIN, VESTIGE,
    BLOCK_DROP, ITEM_DROP,
    /** Another player, drawn as the player character. */
    REMOTE_PLAYER,
    /** An Illusionist's image of a player. */
    ILLUSION_DECOY,
    FIRE_BOLT, ARROW,
    /** An Arcanist's runic spell on its way. */
    RUNE_BOLT,
    /** A Vestige's blue fire, a fire bolt in other colours. */
    VESTIGE_ORB,
    /** Where a runic spell takes hold of an area. */
    RUNE_ZONE,
    CALTROP_CLUSTER, BOBBER,
    /** A rowing boat ({@code vehicles.Dinghy}). */
    DINGHY,
    /** The Glint cantrip's light, which follows its caster. */
    LIGHT_ORB,
    DIRE_VULTURE, DIRE_VULTURE_CHICK, BASS;

    /** Those with a page in the Glossary, which {@code /spawn} can call. */
    public static final EntityType[] GLOSSARY_TYPES = Arrays.stream(values()).filter(t -> t.glossary).toArray(EntityType[]::new);

    /** The one of {@link #GLOSSARY_TYPES} with this name, its own (COW) or the one shown (Cow), in upper or lower case; null for none. */
    public static EntityType findGlossaryMob(String name) {
        if (name == null || name.isEmpty()) return null;
        for (EntityType type : GLOSSARY_TYPES) {
            if (type.name().equalsIgnoreCase(name) || type.displayName.equalsIgnoreCase(name)) return type;
        }
        return null;
    }

    private final String displayName, sbeObjectId, armorType, resistances, weaknessDescription;
    private final float maxHealth, moveSpeed, height, width, length, legHeight;
    private final boolean living, replicated, glossary;
    private final float[] taken = new float[LivingAbi.SBG_DAMAGE_TYPES];
    private final EntityAttributes attributes;
    private final LivingEntity.DamageSource weakness;
    private final String[] textureVariants, specialAbilities;

    EntityType() {
        MemorySegment at = LivingAbi.sbg_entity_type_get(ordinal());
        if (at.address() == 0) throw new IllegalStateException(GameLibrary.error());
        MemorySegment t = at.reinterpret(sbg_entity_type.BYTES);
        String id = NativeApi.text(sbg_entity_type.get_id(t));
        if (!name().equals(id)) throw new IllegalStateException("libstonebreak has " + id + " where " + name() + " is here");
        displayName = NativeApi.text(sbg_entity_type.get_name(t));
        sbeObjectId = NativeApi.text(sbg_entity_type.get_model(t));
        armorType = NativeApi.text(sbg_entity_type.get_armor_text(t));
        resistances = NativeApi.text(sbg_entity_type.get_resistance_text(t));
        weaknessDescription = NativeApi.text(sbg_entity_type.get_weakness_text(t));
        maxHealth = sbg_entity_type.get_max_health(t);
        moveSpeed = sbg_entity_type.get_move_speed(t);
        height = sbg_entity_type.get_height(t);
        width = sbg_entity_type.get_width(t);
        length = sbg_entity_type.get_length(t);
        legHeight = sbg_entity_type.get_leg_height(t);
        living = sbg_entity_type.get_living(t) != 0;
        replicated = sbg_entity_type.get_replicated(t) != 0;
        glossary = sbg_entity_type.get_glossary(t) != 0;
        for (int i = 0; i < taken.length; i++) taken[i] = sbg_entity_type.get_taken(t, i);
        attributes = sbg_entity_type.get_has_attributes(t) == 0 ? null : new EntityAttributes(sbg_entity_type.get_strength(t),
            sbg_entity_type.get_dexterity(t), sbg_entity_type.get_constitution(t), sbg_entity_type.get_intelligence(t), sbg_entity_type.get_wisdom(t),
            sbg_entity_type.get_charisma(t));
        int weak = sbg_entity_type.get_weakness(t);
        weakness = weak == GameAbi.SBG_NONE ? null : LivingEntity.DamageSource.values()[weak];
        textureVariants = texts(sbg_entity_type.get_looks(t), sbg_entity_type.get_look_count(t));
        specialAbilities = texts(sbg_entity_type.get_abilities(t), sbg_entity_type.get_ability_count(t));
    }

    private static String[] texts(MemorySegment row, int count) {
        String[] out = new String[count];
        if (count == 0) return out;
        MemorySegment all = row.reinterpret(8L * count);
        for (int i = 0; i < count; i++) out[i] = NativeApi.text(all.getAtIndex(ValueLayout.ADDRESS, i));
        return out;
    }

    public String getDisplayName() { return displayName; }
    public float getMaxHealth() { return maxHealth; }
    public float getMoveSpeed() { return moveSpeed; }
    public float getHeight() { return height; }
    public float getWidth() { return width; }
    public float getLength() { return length; }
    /** From the ground to the bottom of its body. */
    public float getLegHeight() { return legHeight; }

    /**
     * How its movement comes from an animation graph, or null for one posed by clips named after what it does. Its model has to carry a character that
     * names a graph ({@link com.stonebreak.mobs.sbe.MobAnimationSet}). Goblins walk and run as players do, and their own clips play over that.
     */
    public com.stonebreak.mobs.sbe.MobGraphSpec graphAnimation() {
        return this != GOBLIN ? null : new com.stonebreak.mobs.sbe.MobGraphSpec(com.stonebreak.player.PlayerCharacter.ASSET_ID,
            com.stonebreak.mobs.goblin.Goblin.WANDER_SPEED, com.stonebreak.mobs.goblin.Goblin.CHASE_SPEED);
    }

    /** Clients are shown those a server has. What is sent of each is in {@code EntityReplicationRegistry}. Players are sent another way. */
    public boolean replicates() { return replicated; }

    /** A creature, or a figure of one. */
    public boolean isLiving() { return living; }

    /** The id of its model ({@code stonebreak:cow}), or null. */
    public String getSbeObjectId() { return sbeObjectId; }

    /** What a Ranger's study of it says; for show. */
    public String getArmorType() { return armorType; }
    public String getResistances() { return resistances; }

    /** What a hit of {@code type} is multiplied by: it resists below 1 and is weak above. */
    public float resistance(DamageType type) { return taken[type.ordinal()]; }

    /** Null for what is no creature. */
    public EntityAttributes getAttributes() { return attributes; }

    /** For the Glossary; null without one. */
    public LivingEntity.DamageSource getWeakness() { return weakness; }
    public String getWeaknessDescription() { return weaknessDescription; }
    public String[] getTextureVariants() { return textureVariants; }
    public String[] getSpecialAbilities() { return specialAbilities; }
}
