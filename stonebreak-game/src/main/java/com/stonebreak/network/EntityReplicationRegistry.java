package com.stonebreak.network;

import com.openmason.engine.replication.ReplicationSchema;
import com.openmason.engine.replication.ReplicationSchema.Field;
import com.openmason.engine.replication.ReplicationServer;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.chicken.Chicken;
import com.stonebreak.mobs.cow.Cow;
import com.stonebreak.mobs.entities.Arrow;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.CaltropCluster;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.items.Item;
import com.stonebreak.mobs.entities.FireBolt;
import com.stonebreak.mobs.entities.FishingBobber;
import com.stonebreak.mobs.entities.IllusionDecoy;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.AwarenessController;
import com.stonebreak.mobs.entities.ai.AwarenessController.AwarenessState;
import com.stonebreak.mobs.sbe.EntityAnimResolver;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goose.Goose;
import com.stonebreak.mobs.sheep.Sheep;
import com.stonebreak.network.packet.NetItemStack;
import com.stonebreak.world.World;
import org.joml.Vector3f;

/**
 * Single source of truth for WHAT each replicating entity type sends; the engine's
 * {@code com.openmason.engine.replication} owns how (interest, spawns, deltas, the wire).
 * {@link #SCHEMA} lists the fields and {@link #writeState} reads them off a server entity;
 * {@link #metadataFor} packs the type-specific spawn metadata; {@link #createShadow} builds the
 * client-side display shadow from it and {@link #applyText}/{@link #applyInteger} put the fields
 * on it. Adding an entity means one entry in {@code metadataFor} and {@code createShadow} plus
 * flipping {@link EntityType#replicates()}, nothing else. Any change here bumps
 * {@link ProtocolVersion}.
 *
 * <p>Shadows never run local physics/AI ({@code networkShadow=true} is applied by the
 * caller); constructor-args that only drive simulation (damage, durations) are passed as
 * zeros — only visually-relevant metadata replicates.
 *
 * <p>BOBBER and ILLUSION_DECOY are server entities since #341: their metadata names the
 * owning player, so the owner's client can find its own bobber (fishing line) and decoys
 * (ability bookkeeping) among the shadows.
 */
public final class EntityReplicationRegistry {

    /**
     * The animation/behaviour state ({@link EntityAnimResolver}): an SBE clip name, or what an entity
     * without behaviours shows (a bolt's impact, who sits in a dinghy). Resent with every absolute
     * pose, so a shadow that strayed by itself falls back into step.
     */
    static final int ANIM = 0;
    /** Living types only: the appearance variant (a sheep's {@code Sheared}). */
    public static final int VARIANT = 1;
    /**
     * Living types only: health fraction and active status effects ({@link #packStatus}), which class
     * mechanics read off the shadow (low-HP prey, the Quarry gauge, Flat-Footed crits; #371).
     */
    static final int STATUS = 2;
    /** Living types only: the stealth awareness state's ordinal (#321). A shadow never perceives anything itself. */
    static final int AWARENESS = 3;

    private static final AwarenessState[] AWARENESS_STATES = AwarenessState.values();

    /** Entity types go by their ordinal. */
    public static final ReplicationSchema SCHEMA = schema();

    private static ReplicationSchema schema() {
        ReplicationSchema.Builder schema = ReplicationSchema.builder();
        for (EntityType type : EntityType.values()) {
            if (!type.replicates()) {
                continue;
            }
            Field anim = Field.text("").resynced();
            // These name riders, oar strokes or a count: nearly every value is a new one.
            if (type != EntityType.DINGHY && type != EntityType.DIRE_VULTURE && type != EntityType.LIGHT_ORB) {
                anim = anim.ofFewValues();
            }
            if (type.isLiving()) {
                schema.type(type.ordinal(), anim, Field.text("Default").ofFewValues(),
                        Field.integer(packStatus(1f, 0)),
                        Field.integer(AwarenessState.UNAWARE.ordinal()).resynced());
            } else {
                schema.type(type.ordinal(), anim);
            }
        }
        return schema.build();
    }

    private EntityReplicationRegistry() {}

    /** Appends a server entity as it is now. */
    public static void writeState(Entity e, ReplicationServer.States out) {
        out.entity(e.getNetworkId(), e.getType().ordinal(), e.getX(), e.getY(), e.getZ(), e.getYaw())
                .text(EntityAnimResolver.sbeState(e));
        if (e.getType().isLiving()) {
            LivingEntity le = (LivingEntity) e;
            float max = le.getMaxHealth();
            AwarenessController awareness = le.getAwareness();
            out.text(le.getTextureVariant())
                    .integer(packStatus(max > 0f ? le.getHealth() / max : 0f, le.getStatusEffectBits()))
                    .integer((awareness != null ? awareness.getState() : AwarenessState.UNAWARE).ordinal());
        }
    }

    /** Puts a replicated text on a shadow. */
    public static void applyText(Entity shadow, int field, String value) {
        if (value.isBlank()) {
            return; // nothing to show: the entity has no state (any more)
        }
        if (field == ANIM) {
            shadow.applyNetworkState(value);
        } else if (field == VARIANT && shadow instanceof LivingEntity le) {
            le.setTextureVariant(value); // unknown ones fall back to the base model in the renderer
        }
    }

    /** Puts a replicated number on a shadow. */
    public static void applyInteger(Entity shadow, int field, long value) {
        if (!(shadow instanceof LivingEntity le)) {
            return;
        }
        if (field == STATUS) {
            le.applyNetworkStatus(healthFraction(value), statusBits(value));
        } else if (field == AWARENESS && le.getAwareness() != null) {
            boolean known = value >= 0 && value < AWARENESS_STATES.length;
            le.getAwareness().applyReplicatedState(known ? AWARENESS_STATES[(int) value] : AwarenessState.UNAWARE);
        }
    }

    // ── status: the health fraction in 1/65535 steps above the 32 effect bits ──

    private static final int HEALTH_STEPS = 0xFFFF;

    /**
     * Steps, so regeneration too small to see is not resent. The fraction is clamped to 0..1; NaN reads
     * as 0. {@code statusBits} are {@code StatusEffectBits}.
     */
    static long packStatus(float healthFraction, int statusBits) {
        long steps = healthFraction > 0f ? Math.round(Math.min(1f, healthFraction) * HEALTH_STEPS) : 0;
        return steps << 32 | statusBits & 0xFFFF_FFFFL;
    }

    static float healthFraction(long status) {
        return (status >>> 32 & HEALTH_STEPS) / (float) HEALTH_STEPS;
    }

    static int statusBits(long status) {
        return (int) status;
    }

    /** Spawn metadata for a server entity, "" when the type carries none. */
    public static String metadataFor(Entity e) {
        return switch (e.getType()) {
            case COW -> ((Cow) e).getTextureVariant();
            case SHEEP -> ((Sheep) e).getTextureVariant();
            case GOBLIN -> ((Goblin) e).getLoadout().encode();
            case BASS -> Float.toString(((com.stonebreak.mobs.bass.Bass) e).size().length());
            case BLOCK_DROP -> Integer.toString(((BlockDrop) e).getBlockType().getId());
            case ITEM_DROP -> {
                // The one stack codec (#342): id, the drop's live count and the stack's state.
                ItemDrop drop = (ItemDrop) e;
                yield NetItemStack.of(drop.getItemStack(), drop.getStackCount()).toMetadata();
            }
            // elements:radius:linger:interval:held(1|0):bursts(1|0):intensity:owner:cast — the shadow plays the elements'
            // FX over its area; the owner's client drains its mana while its held area is out.
            case RUNE_ZONE -> {
                com.stonebreak.mobs.entities.RuneZone zone = (com.stonebreak.mobs.entities.RuneZone) e;
                yield elements(zone.getElements()) + ":" + zone.getRadius() + ":" + zone.getLinger() + ":"
                        + zone.getPulseInterval() + ":" + (zone.isHeld() ? 1 : 0) + ":"
                        + (zone.burstsOnArrival() ? 1 : 0) + ":" + zone.getVisualIntensity() + ":"
                        + zone.getOwnerPlayerId() + ":" + zone.getCastId();
            }
            // elements:radius:intensity:lead(1|0) — the shadow's trail and the burst where it lands.
            case RUNE_BOLT -> {
                com.stonebreak.mobs.entities.RuneBolt bolt = (com.stonebreak.mobs.entities.RuneBolt) e;
                yield elements(bolt.getElements()) + ":" + bolt.getRadius() + ":" + bolt.getVisualIntensity() + ":"
                        + (bolt.leadsVolley() ? 1 : 0);
            }
            case BOBBER -> Integer.toString(e.getOwnerPlayerId());
            // owner:secondsLeft — the caster's client draws its own orb; everyone's clock starts where the server's is.
            case LIGHT_ORB -> e.getOwnerPlayerId() + ":" + ((com.stonebreak.mobs.entities.LightOrb) e).getSecondsLeft();
            case ILLUSION_DECOY -> {
                // owner:angle:heldItemId — the shadow shows the item held at the cast.
                IllusionDecoy decoy = (IllusionDecoy) e;
                Item held = decoy.getHeldItem();
                yield decoy.getOwnerPlayerId() + ":" + decoy.getAngle() + ":" + (held != null ? held.getId() : 0);
            }
            default -> "";
        };
    }

    /**
     * Client shadow for an inbound spawn, or null when the type has no factory (which the
     * caller reports loudly — a replicating type without a factory is a wiring bug).
     */
    public static Entity createShadow(EntityType type, World world, org.joml.Vector3dc pos, String metadata) {
        return switch (type) {
            case COW -> new Cow(world, pos, orDefault(metadata, "default"));
            case SHEEP -> new Sheep(world, pos, orDefault(metadata, "default"));
            case CHICKEN -> new Chicken(world, pos);
            case GOOSE -> new Goose(world, pos);
            case GOBLIN -> new Goblin(world, pos, GoblinLoadout.decode(metadata));
            case VESTIGE -> new com.stonebreak.mobs.vestige.Vestige(world, pos);
            case DIRE_VULTURE -> new com.stonebreak.mobs.vulture.DireVulture(world, pos);
            case DIRE_VULTURE_CHICK -> new com.stonebreak.mobs.vulture.VultureChick(world, pos);
            case BASS -> new com.stonebreak.mobs.bass.Bass(world, pos,
                    new com.stonebreak.mobs.bass.BassSize(parseFloat(metadata, com.stonebreak.mobs.bass.BassSize.MIN)));
            case BLOCK_DROP -> {
                BlockType bt = BlockType.getById(parseInt(metadata, 0));
                yield new BlockDrop(world, pos, bt != null ? bt : BlockType.AIR);
            }
            case ITEM_DROP -> {
                NetItemStack stack = NetItemStack.fromMetadata(metadata);
                yield new ItemDrop(world, pos, new NetItemStack(
                        stack.itemId(), Math.max(1, stack.count()), stack.state()).toItemStack());
            }
            // Projectiles: sim params are zeros — shadows skip update(), only visuals matter.
            case ARROW -> new Arrow(world, pos, new Vector3f(0, 0, 1));
            case FIRE_BOLT -> new FireBolt(world, pos, new Vector3f(0, 0, 1));
            case VESTIGE_ORB -> new com.stonebreak.mobs.vestige.WillOWispOrb(world, pos, new Vector3f(0, 0, 1));
            case RUNE_BOLT -> {
                String[] parts = metadata != null ? metadata.split(":") : new String[0];
                yield com.stonebreak.mobs.entities.RuneBolt.shadow(world, pos,
                        runeElements(parts.length > 0 ? parts[0] : null),
                        parts.length > 1 ? parseFloat(parts[1], 0f) : 0f,
                        parts.length > 2 ? parseFloat(parts[2], 1f) : 1f,
                        parts.length <= 3 || parseInt(parts[3], 1) == 1);
            }
            case CALTROP_CLUSTER -> new CaltropCluster(world, pos, Float.MAX_VALUE);
            case RUNE_ZONE -> {
                String[] parts = metadata != null ? metadata.split(":") : new String[0];
                // Shadows skip update(): it lives until the server despawns it.
                com.stonebreak.mobs.entities.RuneZone zone = com.stonebreak.mobs.entities.RuneZone.shadow(world, pos,
                        runeElements(parts.length > 0 ? parts[0] : null),
                        parts.length > 1 ? parseFloat(parts[1], 3f) : 3f,
                        parts.length > 2 ? parseFloat(parts[2], 0f) : 0f,
                        parts.length > 3 ? Math.max(0.05f, parseFloat(parts[3], 1f)) : 1f,
                        parts.length > 4 && parseInt(parts[4], 0) == 1,
                        parts.length > 5 && parseInt(parts[5], 0) == 1,
                        parts.length > 6 ? parseFloat(parts[6], 1f) : 1f);
                zone.setOwnerPlayerId(parts.length > 7 ? parseInt(parts[7], -1) : -1);
                zone.setCastId(parts.length > 8 ? parseInt(parts[8], 0) : 0);
                yield zone;
            }
            // Seats and oars arrive as the boat's visual state (ANIM), not metadata.
            case DINGHY -> new com.stonebreak.vehicles.Dinghy(world, pos, 0f);
            case BOBBER -> {
                FishingBobber bobber = new FishingBobber(world, pos, new Vector3f(0, 0, 1));
                bobber.setOwnerPlayerId(parseInt(metadata, -1));
                yield bobber;
            }
            case LIGHT_ORB -> {
                String[] parts = metadata != null ? metadata.split(":") : new String[0];
                yield com.stonebreak.mobs.entities.LightOrb.shadow(world, pos,
                        parts.length > 0 ? parseInt(parts[0], -1) : -1,
                        parts.length > 1 ? parseFloat(parts[1],
                                com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_SECONDS)
                                : com.stonebreak.player.PlayerConstants.RUNE_LIGHT_ORB_SECONDS);
            }
            case ILLUSION_DECOY -> {
                // No mirror source: the server moves the decoy, the shadow follows the network.
                String[] parts = metadata != null ? metadata.split(":", 3) : new String[0];
                IllusionDecoy decoy = new IllusionDecoy(world, pos, null,
                        parts.length > 1 ? parseFloat(parts[1], 0f) : 0f);
                decoy.setOwnerPlayerId(parts.length > 0 ? parseInt(parts[0], -1) : -1);
                if (parts.length > 2) {
                    decoy.setHeldItem(new NetItemStack(parseInt(parts[2], 0), 1).item());
                }
                yield decoy;
            }
            default -> null;
        };
    }

    private static String orDefault(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s;
    }

    /** Rune elements as their ordinals, e.g. {@code 0,2}. */
    private static String elements(java.util.List<com.stonebreak.player.combat.magic.runes.RuneType> elements) {
        return elements.stream().map(t -> Integer.toString(t.ordinal()))
                .collect(java.util.stream.Collectors.joining(","));
    }

    /** The rune elements of a spawn's metadata ({@link #elements}); Fire when there is none it knows. */
    private static java.util.List<com.stonebreak.player.combat.magic.runes.RuneType> runeElements(String s) {
        java.util.List<com.stonebreak.player.combat.magic.runes.RuneType> found = new java.util.ArrayList<>();
        for (String part : s == null ? new String[0] : s.split(",")) {
            com.stonebreak.player.combat.magic.runes.RuneType t =
                    com.stonebreak.player.combat.magic.runes.RuneType.byOrdinal(parseInt(part, -1));
            if (t != null && t.isElement()) found.add(t);
        }
        return found.isEmpty() ? java.util.List.of(com.stonebreak.player.combat.magic.runes.RuneType.FIRE) : found;
    }

    private static int parseInt(String s, int fallback) {
        if (s == null) return fallback;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static float parseFloat(String s, float fallback) {
        if (s == null) return fallback;
        try {
            return Float.parseFloat(s.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
