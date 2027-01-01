package com.stonebreak.frozen.living;

import com.stonebreak.items.weapon.DamageType;

import com.stonebreak.mobs.entities.EntityAttributes;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** {@code EntityType} as it was in Java (#481). Never edit. */
public enum FrozenEntityType {
    // Living creatures (adjusted to match new model proportions)
    // Parameters: displayName, EntityAttributes(STR,DEX,CON,INT,WIS,CHA), height, width, length, legHeight, sbeObjectId,
    //              weakness, weaknessDescription, textureVariants, specialAbilities,
    //              resistances (damage multiplier per DamageType; absent = 1.0, <1 resists, >1 weak)
    COW("Cow",
        new EntityAttributes(8, 4, 5, 2, 3, 4),
        0.4f, 1.1f, 1.3f, 0.62f, "stonebreak:cow",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.BLEED,
        "Thick hide resists blows, but bleeds heavily once cut.",
        new String[]{"Default", "Angus", "Highland"},
        new String[0],
        Map.of(DamageType.BLUNT, 0.75f, DamageType.SLASHING, 1.25f)),
    SHEEP("Sheep",
        new EntityAttributes(5, 6, 4, 2, 3, 6),
        0.55f, 0.875f, 1.075f, 0.55f, "stonebreak:Sheep",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.FIRE,
        "Dry wool catches fire instantly.",
        new String[]{"Default", "Sheared"},
        new String[0],
        Map.of(DamageType.BLUNT, 0.75f, DamageType.FIRE, 1.5f)),
    // legHeight is 0: the SB_Chicken.sbe model's origin sits at the feet, so the
    // entity position (placed at groundSurface + legHeight) must rest on the
    // ground itself. height covers the body+head bulk for collision.
    CHICKEN("Chicken",
        new EntityAttributes(1, 10, 2, 1, 2, 3),
        0.7f, 0.45f, 0.6f, 0.0f, "stonebreak:chicken",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.ARROW,
        "A small, fragile frame: one clean arrow does it.",
        new String[]{"Default"},
        new String[0],
        Map.of(DamageType.PIERCING, 1.25f)),
    // legHeight is 0 for the same reason as the chicken: the SB_Goose.sbe origin
    // sits at the feet, so the entity rests directly on the ground surface.
    // No appearance variants and no one-shot clips (the flying clip loops).
    GOOSE("Goose",
        new EntityAttributes(2, 9, 3, 1, 4, 5),
        0.6f, 0.5f, 0.8f, 0.0f, "stonebreak:goose",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.ARROW,
        "Quick and flighty, but an arrow brings it down mid-honk.",
        new String[]{"Default"},
        new String[0],
        Map.of(DamageType.PIERCING, 1.25f)),
    // Hostile. Height/width are the in-game size: Goblin rescales the ~2.25-block
    // authored model (feet at its origin, so legHeight 0) by Goblin.MODEL_SCALE.
    // Looks vary by loadout (weapon + socket cosmetics), not by texture variant.
    GOBLIN("Goblin",
        new EntityAttributes(9, 12, 6, 6, 5, 4),
        1.35f, 0.6f, 0.5f, 0.0f, "stonebreak:goblin",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.FIRE,
        "Scrawny and quick; its rags go up like kindling.",
        new String[]{"Default"},
        new String[]{"Dagger", "Bow", "Patty Smacker"},
        Map.of(DamageType.FIRE, 1.25f)),
    // Hostile, the Shade's night stalker. Vestige rescales the ~2.36-block authored model (feet at
    // its origin, facing -Z) by Vestige.MODEL_SCALE and hovers it; it has no legs to stand on.
    VESTIGE("Vestige",
        new EntityAttributes(8, 12, 7, 10, 12, 3),
        2.0f, 0.7f, 0.5f, 0.0f, "stonebreak:vestige",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.ARCANE,
        "Held together by spite and fog; raw magic unravels it.",
        new String[]{"Default"},
        new String[]{"Peek-a-boo", "Veil", "Woosh", "Smokescreen", "Will-o'-wisp", "Scratch"},
        Map.of(DamageType.FIRE, 0.5f, DamageType.ARCANE, 1.25f)),

    // Drop entities (small, physics-based items)
    BLOCK_DROP("Block Drop", 1.0f, 0.0f, 0.25f, 0.25f, 0.25f, 0.0f, false, null),
    ITEM_DROP("Item Drop", 1.0f, 0.0f, 0.25f, 0.25f, 0.25f, 0.0f, false, null),

    // Remote (multiplayer) player; rendered via the SB_Player.sbe asset.
    // The collision box is the player's gameplay box (PlayerConstants), no separate legs (legHeight=0);
    // the asset is the player character (#456).
    REMOTE_PLAYER("Remote Player", 20.0f, 0.0f, com.stonebreak.player.PlayerConstants.PLAYER_HEIGHT,
        com.stonebreak.player.PlayerConstants.PLAYER_WIDTH, com.stonebreak.player.PlayerConstants.PLAYER_WIDTH, 0.0f,
        true, com.stonebreak.player.PlayerCharacter.ASSET_ID,
        "Varies", "Varies"),

    // Illusionist Mirrored Deceit decoy; player-shaped, 1 HP so any hit kills it.
    // Same dimensions as REMOTE_PLAYER and rendered through the same cylinder path.
    ILLUSION_DECOY("Illusion Decoy", 1.0f, 0.0f, com.stonebreak.player.PlayerConstants.PLAYER_HEIGHT,
        com.stonebreak.player.PlayerConstants.PLAYER_WIDTH, com.stonebreak.player.PlayerConstants.PLAYER_WIDTH, 0.0f,
        true, null),

    // Projectile entities
    FIRE_BOLT("Fire Bolt", 1.0f, 0.0f, 0.3f, 0.3f, 0.3f, 0.0f, false, null),
    ARROW("Arrow", 1.0f, 0.0f, 0.1f, 0.05f, 0.5f, 0.0f, false, null),
    // An Arcanist runic spell in flight (Projectile runes). Takes the slot Null Spike had: types go by ordinal.
    RUNE_BOLT("Rune Bolt", 1.0f, 0.0f, 0.25f, 0.25f, 0.25f, 0.0f, false, null),
    // The Vestige's homing blue fireball; a FireBolt in a different palette.
    VESTIGE_ORB("Will-o'-wisp", 1.0f, 0.0f, 0.3f, 0.3f, 0.3f, 0.0f, false, null),

    // Where an Arcanist runic spell lands as an area (burst, blast or lingering zone). Leyline Breach's old slot.
    RUNE_ZONE("Rune Zone", 1.0f, 0.0f, 0.4f, 0.4f, 0.4f, 0.0f, false, null),

    // Ground hazard (Rogue's Caltrop Scatter)
    CALTROP_CLUSTER("Caltrop Cluster", 1.0f, 0.0f, 0.25f, 0.25f, 0.25f, 0.0f, false, null),

    // Fishing bobber
    BOBBER("Bobber", 1.0f, 0.0f, 0.2f, 0.2f, 0.2f, 0.0f, false, "stonebreak:Bobber"),

    // Rowing boat (vehicles.Dinghy), the source of its hit count (maxHealth) and of the square
    // hull footprint DinghyPhysics collides with — hit tests use the oriented hull instead.
    DINGHY("Dinghy", 3.0f, 0.0f, 0.5f, 1.4f, 1.4f, 0.0f, false, "stonebreak:dinghy"),

    // The Arcanist's Glint cantrip: a summoned orb of light floating by its caster's head (drawn by its FX alone).
    LIGHT_ORB("Light Orb", 1.0f, 0.0f, 0.4f, 0.4f, 0.4f, 0.0f, false, null),

    // Hostile, the stony peaks' hunter (mobs.vulture). STR sets the save its grab is dodged with
    // (VultureTuning.GRAB_SAVE_DC). The box is the body: the 5.5-block wings are not hit or collided with.
    DIRE_VULTURE("Dire Vulture",
        new EntityAttributes(16, 14, 20, 4, 14, 6),
        1.4f, 1.0f, 1.6f, 0.0f, "stonebreak:dire_vulture",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.ARROW,
        "Hollow bones and a wide spread of wing: hard to miss once it commits to the dive.",
        new String[]{"Default"},
        new String[]{"Swoop", "Snatch"},
        Map.of(DamageType.PIERCING, 1.25f)),
    // Goblin-sized, never leaves the nest it hatched in, pecks whatever is in there with it.
    DIRE_VULTURE_CHICK("Dire Vulture Chick",
        new EntityAttributes(6, 6, 5, 2, 8, 4),
        1.35f, 0.7f, 0.7f, 0.0f, "stonebreak:dire_vulture_chick",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.FIRE,
        "All fluff and appetite; the down burns like tinder.",
        new String[]{"Default"},
        new String[]{"Peck"},
        Map.of(DamageType.FIRE, 1.5f)),

    // Life for the lakes and rivers (mobs.bass). These are the attributes of a middling fish and the box of the
    // model as authored, one block long; each bass scales its health and body to a size of its own (BassSize).
    BASS("Bass",
        new EntityAttributes(2, 16, 2, 1, 7, 2),
        0.47f, 0.5f, 0.5f, 0.0f, "stonebreak:bass",
        com.stonebreak.mobs.entities.LivingEntity.DamageSource.ARROW,
        "Quick as a blink in the water, but a well placed arrow goes clean through it.",
        new String[]{"Default"},
        new String[]{"Schooling", "Bolt"},
        Map.of(DamageType.PIERCING, 1.25f, DamageType.FIRE, 0.5f)),

    // Add new types here, at the end: a type goes over the wire by its ordinal.
    ;

    /** FrozenEntity types that appear as cards in the Glossary screen. */
    public static final FrozenEntityType[] GLOSSARY_TYPES = {COW, SHEEP, CHICKEN, GOOSE, GOBLIN, VESTIGE,
        DIRE_VULTURE, DIRE_VULTURE_CHICK, BASS};

    /**
     * The spawnable mob ({@link #GLOSSARY_TYPES}) named by enum name (COW) or display name
     * (cow), case-insensitively — the {@code /spawn} vocabulary on client and server. Null for
     * unknown or non-living names.
     */
    public static FrozenEntityType findGlossaryMob(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        for (FrozenEntityType type : GLOSSARY_TYPES) {
            if (type.name().equalsIgnoreCase(name) || type.getDisplayName().equalsIgnoreCase(name)) {
                return type;
            }
        }
        return null;
    }

    private final String displayName;
    private final float maxHealth;      // literal for non-living; unused when attributes != null
    private final float moveSpeed;      // literal for non-living; unused when attributes != null
    private final float height;
    private final float width;
    private final float length;
    private final float legHeight; // Height from ground to bottom of body (leg length)
    private final boolean isLiving;
    private final String sbeObjectId; // SBE asset object id, or null if not SBE-driven
    private final String armorType;   // Quarry reveal descriptor (display-only)
    private final String resistances; // Quarry reveal descriptor
    private final Map<DamageType, Float> resistanceMultipliers;

    // FrozenEntity attributes (null for non-living types using legacy literal constructor)
    private final EntityAttributes attributes;

    // Glossary data (only populated for living creatures)
    private final com.stonebreak.mobs.entities.LivingEntity.DamageSource weakness;
    private final String weaknessDescription;
    private final String[] textureVariants;
    private final String[] specialAbilities;

    /**
     * Creates a new entity type with default armor/resistance descriptors.
     */
    FrozenEntityType(String displayName, float maxHealth, float moveSpeed,
               float height, float width, float length, float legHeight, boolean isLiving,
               String sbeObjectId) {
        this(displayName, maxHealth, moveSpeed, height, width, length, legHeight, isLiving,
            sbeObjectId, "Unarmored", "None");
    }

    /**
     * Creates a non-living entity type (block drops, projectiles, etc.) with literal
     * maxHealth/moveSpeed and default armor/resistance descriptors.
     */
    FrozenEntityType(String displayName, float maxHealth, float moveSpeed,
               float height, float width, float length, float legHeight, boolean isLiving,
               String sbeObjectId, String armorType, String resistances) {
        this.displayName = displayName;
        this.maxHealth = maxHealth;
        this.moveSpeed = moveSpeed;
        this.height = height;
        this.width = width;
        this.length = length;
        this.legHeight = legHeight;
        this.isLiving = isLiving;
        this.sbeObjectId = sbeObjectId;
        this.armorType = armorType;
        this.resistances = resistances;
        this.resistanceMultipliers = Map.of();
        this.attributes = null;
        this.weakness = null;
        this.weaknessDescription = null;
        this.textureVariants = new String[0];
        this.specialAbilities = new String[0];
    }

    /**
     * Creates a living-creature entity type driven by {@link EntityAttributes} plus
     * glossary metadata (weakness, variants, abilities).
     */
    FrozenEntityType(String displayName,
               EntityAttributes attributes,
               float height, float width, float length, float legHeight,
               String sbeObjectId,
               com.stonebreak.mobs.entities.LivingEntity.DamageSource weakness,
               String weaknessDescription,
               String[] textureVariants,
               String[] specialAbilities,
               Map<DamageType, Float> resistanceMultipliers) {
        this.displayName = displayName;
        this.maxHealth = attributes.deriveMaxHealth();
        this.moveSpeed = attributes.deriveMoveSpeed();
        this.height = height;
        this.width = width;
        this.length = length;
        this.legHeight = legHeight;
        this.isLiving = true;
        this.sbeObjectId = sbeObjectId;
        this.armorType = "Unarmored";
        this.resistanceMultipliers = new EnumMap<>(DamageType.class);
        this.resistanceMultipliers.putAll(resistanceMultipliers);
        this.resistances = describe(this.resistanceMultipliers);
        this.attributes = attributes;
        this.weakness = weakness;
        this.weaknessDescription = weaknessDescription;
        this.textureVariants = textureVariants;
        this.specialAbilities = specialAbilities;
    }

    /**
     * Gets the display name for this entity type.
     */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * Gets the maximum health for this entity type.
     * For living creatures, derived from {@link EntityAttributes#deriveMaxHealth()}.
     */
    public float getMaxHealth() {
        return maxHealth;
    }

    /**
     * Gets the movement speed for this entity type.
     * For living creatures, derived from {@link EntityAttributes#deriveMoveSpeed()}.
     */
    public float getMoveSpeed() {
        return moveSpeed;
    }

    /**
     * Gets the height of this entity type.
     */
    public float getHeight() {
        return height;
    }

    /**
     * Gets the width of this entity type.
     */
    public float getWidth() {
        return width;
    }

    /**
     * Gets the length of this entity type.
     */
    public float getLength() {
        return length;
    }

    /**
     * Gets the leg height (distance from ground to bottom of body) for this entity type.
     */
    public float getLegHeight() {
        return legHeight;
    }

    /**
     * How this type rides an animation graph (#460), or null for one posed by named clips from its behaviour state.
     * A type with a spec is graph-animated when its SBE carries a character naming an {@code animGraph}
     * ({@link com.stonebreak.mobs.sbe.MobAnimationSet}). Goblins walk and run on the player's locomotion clips,
     * retargeted; their own clips play as montages (attacks).
     */
    public com.stonebreak.mobs.sbe.MobGraphSpec graphAnimation() {
        return switch (this) {
            case GOBLIN -> new com.stonebreak.mobs.sbe.MobGraphSpec(com.stonebreak.player.PlayerCharacter.ASSET_ID,
                    com.stonebreak.mobs.goblin.Goblin.WANDER_SPEED, com.stonebreak.mobs.goblin.Goblin.CHASE_SPEED);
            default -> null;
        };
    }

    /**
     * True when server-side entities of this type replicate to clients as network shadows.
     * The single source of truth for replication scope — {@code EntityReplicationRegistry}
     * holds the matching metadata + shadow factories. BOBBER and ILLUSION_DECOY are server
     * entities too since #341 (spawned by the server's fishing / decoy handlers). Excluded:
     * <ul>
     *   <li>REMOTE_PLAYER — players ride the dedicated PlayerState channel</li>
     * </ul>
     */
    public boolean replicates() {
        return switch (this) {
            case COW, SHEEP, CHICKEN, GOOSE, GOBLIN, VESTIGE, BLOCK_DROP, ITEM_DROP,
                 ARROW, FIRE_BOLT, VESTIGE_ORB, RUNE_BOLT, RUNE_ZONE,
                 CALTROP_CLUSTER, BOBBER, ILLUSION_DECOY, DINGHY, LIGHT_ORB,
                 DIRE_VULTURE, DIRE_VULTURE_CHICK, BASS -> true;
            case REMOTE_PLAYER -> false;
        };
    }

    /** {@link #descriptor()} flag: the type is a living creature. */
    public static final int TYPE_FLAG_LIVING = 1;

    /**
     * This type as the engine's entity model sees it (OpenMason #114): body size, leg height and SBE
     * model id. Every model faces -Z (the model standard, {@code ModelFacing}), so no type carries a
     * facing correction. {@link FrozenEntityManager} defines every type in its native world
     * with it; the engine id of a type is its {@link #ordinal()}.
     */
    public com.openmason.engine.entity.EntityTypeDesc descriptor() {
        return new com.openmason.engine.entity.EntityTypeDesc(width, height, length, legHeight,
                isLiving ? TYPE_FLAG_LIVING : 0, sbeObjectId);
    }

    /**
     * Checks if this entity type represents a living creature.
     */
    public boolean isLiving() {
        return isLiving;
    }

    /**
     * The SBE asset object id this entity renders from (e.g. {@code stonebreak:cow}),
     * or {@code null} if the entity is not SBE-driven.
     */
    public String getSbeObjectId() {
        return sbeObjectId;
    }

    /**
     * Gets the armor type descriptor revealed by the Ranger's Quarry study (display-only).
     */
    public String getArmorType() {
        return armorType;
    }

    /**
     * Gets the resistance descriptor revealed by the Ranger's Quarry study, e.g.
     * {@code "Blunt x0.75, Slashing x1.25"}.
     */
    public String getResistances() {
        return resistances;
    }

    /** Damage multiplier for hits of {@code type}: below 1 resists, above 1 is a weakness. */
    public float resistance(DamageType type) {
        return resistanceMultipliers.getOrDefault(type, 1.0f);
    }

    private static String describe(Map<DamageType, Float> multipliers) {
        if (multipliers.isEmpty()) return "None";
        return multipliers.entrySet().stream()
            .map(e -> String.format(Locale.ROOT, "%s x%.2f", e.getKey().getDisplayName(), e.getValue()))
            .collect(Collectors.joining(", "));
    }

    /**
     * Gets the six-attribute allocation for this entity type.
     * Returns null for non-living types.
     */
    public EntityAttributes getAttributes() {
        return attributes;
    }

    /**
     * Gets the elemental weakness for this entity type (display-only, glossary).
     */
    public com.stonebreak.mobs.entities.LivingEntity.DamageSource getWeakness() {
        return weakness;
    }

    /**
     * Gets the human-readable weakness description (display-only, glossary).
     */
    public String getWeaknessDescription() {
        return weaknessDescription;
    }

    /**
     * Gets the texture variant names available for this entity type.
     */
    public String[] getTextureVariants() {
        return textureVariants;
    }

    /**
     * Gets the special ability names for this entity type (empty array if none).
     */
    public String[] getSpecialAbilities() {
        return specialAbilities;
    }
}
