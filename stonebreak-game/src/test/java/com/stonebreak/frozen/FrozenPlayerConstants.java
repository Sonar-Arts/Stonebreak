package com.stonebreak.frozen;

import com.stonebreak.gameplay.DamageDice;

/**
 * Shared constants for the Player subsystem. Centralized to avoid duplication across
 * the master controller and its delegated subsystems.
 */
public final class FrozenPlayerConstants {
    private FrozenPlayerConstants() {}

    public static final float PLAYER_HEIGHT = 1.8f;
    public static final float PLAYER_WIDTH = 0.6f;

    public static final float MOVE_SPEED = 20.0f;
    public static final float SWIM_SPEED = 13.0f;
    public static final float JUMP_FORCE = 8.5f;
    public static final float GRAVITY = 35.0f;
    public static final float WATER_GRAVITY = 4.0f;
    public static final float WATER_BUOYANCY = 25.0f;
    public static final float WATER_JUMP_BOOST = 5.0f;
    public static final float CURRENT_RESISTANCE_THRESHOLD = 3.0f; // flow magnitude at which swim control bottoms out
    public static final float MIN_SWIM_CONTROL_AUTHORITY = 0.35f;  // floor on swim-speed control against strong currents
    public static final float WATER_HORIZONTAL_DRAG = 6.5f;         // higher than ground(5.0)/air(2.5) friction — water resistance without feeling sluggish
    public static final float WATER_VERTICAL_DRAG = 1.6f;           // vertical damping in water, applied regardless of direction
    public static final float WATER_SWIM_DOWN_ACCEL = 20.0f;        // shift-held downward swim acceleration
    public static final float WATER_IDLE_BUOYANCY_DRIFT_SPEED = 0.8f; // passive upward drift cap when no vertical input held
    public static final float WATER_IDLE_BUOYANCY_ACCEL = 3.0f;     // how fast idle drift ramps up to the cap
    public static final float WATER_SURFACE_BOB_FRACTION = 0.3f;    // apply treading-water bob once this shallow or less submerged
    public static final float WATER_SURFACE_BOB_SPEED = 2.2f;
    public static final float WATER_SURFACE_BOB_AMPLITUDE = 0.35f;
    public static final float UNDERWATER_AUDIO_DUCK_GAIN = 0.35f; // muffling multiplier while eyes are submerged
    public static final float UNDERWATER_AUDIO_LOWPASS_HZ = 1200f; // world sound muffled through water (music/UI untouched)
    public static final float WATER_RIPPLE_SPAWN_INTERVAL = 0.35f;
    public static final float WATER_RIPPLE_SPEED_THRESHOLD = 0.5f; // blocks/sec horizontal, gates periodic surface ripples

    public static final float RAY_CAST_DISTANCE = 5.0f;
    public static final float ATTACK_ANIMATION_DURATION = 0.25f;

    public static final float HEALTH_PER_HEART = 2.0f;
    public static final int MAX_HEARTS = 10;
    public static final float MAX_HEALTH = MAX_HEARTS * HEALTH_PER_HEART;

    public static final float SPRINT_MULTIPLIER       = 1.5f;

    public static final float HEALTH_PER_CON_POINT     = 2f;   // CON 10 → 20 HP
    public static final float STAMINA_PER_DEX_POINT    = 10f;  // DEX 10 → 100 stamina
    public static final float STAMINA_DRAIN_RATE       = 10f;  // per sec while sprinting
    public static final float STAMINA_REGEN_RATE       = 15f;  // per sec while not sprinting
    public static final float MANA_PER_WIS_POINT       = 5f;   // WIS 10 → 50 mana
    public static final float MANA_REGEN_PER_WIS_POINT = 0.2f; // WIS 10 → 2/sec regen

    public static final float SPAWN_PROTECTION_DURATION = 2.0f;

    public static final float WATER_EXIT_ANTI_FLOAT_DURATION = 0.5f;
    public static final float NORMAL_JUMP_GRACE_PERIOD = 0.2f;
    public static final float DOUBLE_TAP_WINDOW = 0.3f;

    public static final float FLY_SPEED = MOVE_SPEED * 2.5f;
    public static final float FLY_VERTICAL_SPEED = 15.0f;

    public static final float SPAWN_X = 0.0f;
    public static final float SPAWN_Y = 100.0f;
    public static final float SPAWN_Z = 0.0f;

    // The camera / reach / sight eye height is the player character's metric (PlayerCharacter.eyeHeight, #456),
    // not a fraction of the collision box.

    // ── Universal: Dodge ──────────────────────────────────────────────────────
    public static final float DODGE_DASH_DISTANCE          = 3f;    // blocks
    public static final float DODGE_SPEED                  = 24f;   // blocks/sec — 3-block dash finishes within the i-frame window
    public static final float DODGE_INVINCIBILITY_TIME     = 0.25f; // seconds
    public static final float DODGE_COOLDOWN               = 1.5f;  // seconds
    public static final float DODGE_STEALTH_NOISE_DURATION = 0.5f;  // seconds
    public static final float DODGE_STAMINA_COST           = 15f;   // stamina spent per dash

    // ── Universal: Stealth ────────────────────────────────────────────────────
    // Detection (enemy side) is per mob type: see mobs.entities.ai.perception.PerceptionProfile.

    // Stealth timing / movement
    public static final float STEALTH_ENTRY_DELAY       = 1.0f;  // seconds before fully stealthed
    public static final float STEALTH_REENTRY_DELAY     = 4.0f;  // base; Rogue overrides via class config
    public static final float STEALTH_MOVEMENT_MULT     = 0.6f;  // base; Rogue overrides via class config

    // Flat-footed + crit
    public static final float FLAT_FOOTED_DURATION      = 3.0f;  // base; Rogue overrides via class config
    public static final float FLAT_FOOTED_CRIT_BONUS    = 0.45f; // base; Rogue overrides to 1.0 via class config

    // Bleed (reuses StatusEffectType.BLEED; DOT interval fixed at 1.0s in StatusEffect)
    public static final float STEALTH_BLEED_DAMAGE_PER_TICK = 3f;   // magnitude = damage per second
    public static final float STEALTH_BLEED_DURATION        = 5.0f; // seconds

    // Cripple (reuses StatusEffectType.CRIPPLE)
    public static final float STEALTH_CRIPPLE_SLOW_PERCENT  = 0.45f; // fractional move-speed reduction
    public static final float STEALTH_CRIPPLE_DURATION      = 4.0f;  // seconds

    // ── Berserker: Rage resource ──────────────────────────────────────────────
    public static final float RAGE_MAX             = 100f;
    public static final float RAGE_T1_THRESHOLD    = 33f;
    public static final float RAGE_T2_THRESHOLD    = 66f;
    public static final float RAGE_T3_THRESHOLD    = 100f;

    public static final float RAGE_GAIN_PER_HIT_DEALT    = 6f;
    public static final float RAGE_GAIN_PER_HIT_RECEIVED = 9f;
    public static final float RAGE_COMBAT_TIMEOUT        = 4f;   // seconds of no combat before decay starts
    public static final float RAGE_DECAY_PER_SECOND      = 18f;

    public static final float RAGE_T1_DAMAGE_BONUS       = 0.20f; // +20% melee damage at T1+
    public static final float RAGE_T2_ATTACK_SPEED_BONUS = 0.30f; // +30% swing speed at T2+
    public static final float RAGE_T3_LIFESTEAL_PCT      = 0.25f; // heal for 25% of melee damage dealt at T3

    // ── Berserker: Rampage ability ────────────────────────────────────────────
    public static final float RAMPAGE_BASE_RANGE            = 5f;
    public static final float RAMPAGE_T1_RANGE              = 9f;
    public static final float RAMPAGE_SPEED                 = 14f;
    public static final DamageDice RAMPAGE_DICE              = DamageDice.parse("2d4+1");
    public static final float RAMPAGE_HIT_RADIUS            = 1.2f;
    public static final float RAMPAGE_TRAIL_WAYPOINT_GAP    = 0.75f; // distance between trail zones
    public static final float RAMPAGE_TRAIL_TICK_DAMAGE     = 2f;    // burning DOT per second
    public static final float RAMPAGE_TRAIL_DURATION        = 4f;
    public static final float RAMPAGE_KNOCKBACK_HORIZONTAL  = 9f;
    public static final float RAMPAGE_KNOCKBACK_VERTICAL    = 4f;
    public static final float RAMPAGE_STAGGER_DURATION      = 1.2f;
    public static final float RAMPAGE_MAX_CLEAVE_HALF_WIDTH = 6f;
    public static final float RAMPAGE_COOLDOWN              = 6f;

    // ── Berserker: Skull Crusher ability ──────────────────────────────────────
    public static final float SKULLCRUSHER_WINDUP_DURATION       = 1.1f;
    public static final DamageDice SKULLCRUSHER_DICE              = DamageDice.parse("4d6");
    public static final float SKULLCRUSHER_RANGE                 = 5f;
    public static final float SKULLCRUSHER_SHOCKWAVE_RADIUS      = 4f;
    public static final DamageDice SKULLCRUSHER_SHOCKWAVE_DICE    = DamageDice.parse("2d4");
    public static final float SKULLCRUSHER_STUN_DURATION         = 1.5f;
    public static final float SKULLCRUSHER_CRATER_RADIUS         = 4.5f;
    public static final float SKULLCRUSHER_CRATER_DURATION       = 6f;
    public static final float SKULLCRUSHER_ARMOR_BREAK_MAGNITUDE = 0.35f; // +35% damage taken
    public static final float SKULLCRUSHER_ARMOR_BREAK_DURATION  = 3f;
    public static final float SKULLCRUSHER_COOLDOWN              = 8f;

    // ── Ranger: Quarry / Study resource ───────────────────────────────────────
    public static final int   RANGER_STUDY_MAX_STACKS         = 3;
    public static final float RANGER_STUDY_DECAY_TIMEOUT      = 6f;   // sec without hitting Quarry before decay
    public static final float RANGER_STUDY_DECAY_INTERVAL     = 3f;   // one stack lost per interval after timeout
    public static final float RANGER_MARKED_PREY_VISION_RANGE = 48f;  // through-terrain marker range
    public static final float RANGER_PREY_LOW_HP_FRACTION     = 0.30f;
    public static final float RANGER_PREY_SPEED_BONUS         = 0.30f; // +30% move speed toward low-HP Marked Prey
    public static final float RANGER_PREY_SPEED_TOWARD_DOT    = 0.5f;  // move dir · prey bearing ≥ this counts as "toward"

    // ── Ranger: Snare ability ─────────────────────────────────────────────────
    public static final float RANGER_SNARE_PLACE_RANGE       = 12f;
    public static final float RANGER_SNARE_ARM_TIME          = 1.0f;
    public static final float RANGER_SNARE_RADIUS            = 1.5f;
    public static final float RANGER_SNARE_ROOT_DURATION     = 2.0f;
    public static final float RANGER_SNARE_ROOT_EXTENSION    = 1.5f;  // extra root vs an already-studied Quarry
    public static final int   RANGER_SNARE_STACKS_ON_TRIGGER = 2;
    public static final float RANGER_SNARE_COOLDOWN          = 5f;
    public static final float RANGER_EXPOSED_DURATION        = 4f;
    public static final float RANGER_EXPOSED_MAGNITUDE       = 0.25f; // +25% damage taken from all sources

    // ── Ranger: Culling Shot ability ──────────────────────────────────────────
    public static final float RANGER_CULLING_CHANNEL_TIME    = 0.9f;
    public static final float RANGER_CULLING_RANGE           = 40f;
    public static final DamageDice RANGER_CULLING_DICE      = DamageDice.parse("3d6");
    public static final float RANGER_CULLING_WEAKPOINT_BONUS = 6f;
    public static final float RANGER_CULLING_COOLDOWN        = 7f;
    public static final float RANGER_BLEED_DURATION          = 5f;
    public static final float RANGER_BLEED_DPS               = 2f;
    public static final float RANGER_CRIPPLE_DURATION        = 3f;
    public static final float RANGER_CRIPPLE_MAGNITUDE       = 0.6f;  // 60% move-speed reduction
    public static final float RANGER_DASH_DISTANCE           = 6f;
    public static final float RANGER_DASH_SPEED              = 18f;

    // ── Arcanist: Resonance resource ──────────────────────────────────────────
    public static final int   ARCANIST_RESONANCE_MAX_STACKS               = 4;
    public static final float ARCANIST_SAME_SCHOOL_COST_REDUCTION_PER_CAST = 0.08f; // 8% cheaper per consecutive same-school cast
    public static final float ARCANIST_SAME_SCHOOL_MAX_COST_REDUCTION      = 0.35f; // cap at 35% cost reduction
    public static final float ARCANIST_SAME_SCHOOL_DAMAGE_PENALTY_PER_CAST = 0.10f; // 10% weaker per consecutive same-school cast
    public static final float ARCANIST_SAME_SCHOOL_MIN_DAMAGE_MULTIPLIER   = 0.50f; // floor at 50% damage
    public static final float ARCANIST_INT_DURATION_SCALING                = 0.015f; // duration scaling per INT point
    public static final float SPELLMARKED_BONUS_DAMAGE_MULT                = 0.35f; // +35% damage on the consuming arcane hit

    // ── Arcanist: Runes (Rules of Runes + Runic Spelling; all placeholders) ──
    // Rest levers: levelling levers, read through RuneAllowance so talents can raise them.
    public static final int   RUNE_DAILY_BATCH_SIZE       = 10;   // fresh runes generated per rest
    public static final int   RUNE_STABILIZE_RATE_BASE    = 2;    // conversions into the permanent pool per rest
    public static final int   RUNE_STABLE_CAPACITY_BASE   = 10;   // ceiling on stabilized runes held
    public static final int   RUNE_SPELL_SLOTS            = 4;
    // Costs: mana paid = max(floor, sum of rune costs × (1 − discount × (INT − 10))).
    public static final float RUNE_INT_DISCOUNT_PER_POINT = 0.02f; // uncapped by design; only the floor bounds it
    public static final float RUNE_MANA_FLOOR             = 2f;
    public static final float RUNE_PATTERN_EDIT_MANA_COST = 10f;  // recrafting a slot's spelling
    public static final int   RUNE_CRAFT_SPOT_RADIUS      = 4;    // blocks to a workbench/campfire to edit spellings
    public static final float RUNE_CAST_COOLDOWN          = 0.5f; // shared by every slot
    // Effects: every modifier copy adds the same increment (linear repeats).
    public static final float RUNE_BASE_DAMAGE             = 13f;  // average of its dice: 2d12 (DamageDice.near)
    public static final float RUNE_POWER_PER_COPY          = 0.5f; // +50% damage per Power rune: 1d12
    // What a creature's 1d20 + DEX modifier must reach to halve an area hit, plus the caster's INT modifier.
    public static final int   RUNE_SAVE_DC                 = 10;
    public static final float RUNE_PROJECTILE_RANGE_PER_COPY = 20f;
    public static final float RUNE_PROJECTILE_SPEED        = 28f;
    public static final float RUNE_RADIUS_PER_COPY         = 2f;
    public static final float RUNE_SELF_BURST_RADIUS       = 2.5f; // a spell without Projectile bursts around the caster
    public static final float RUNE_DURATION_PER_COPY       = 3f;   // seconds of lingering zone per Duration rune
    public static final float RUNE_ZONE_PULSE_INTERVAL     = 1f;
    public static final float RUNE_ZONE_PULSE_FRACTION     = 0.35f; // each zone pulse deals this share of the hit
    public static final float RUNE_ZONE_MIN_RADIUS         = 2f;
    public static final float RUNE_OVERLOAD_DAMAGE_MULT    = 1.5f;
    public static final float RUNE_OVERLOAD_RADIUS_MULT    = 1.4f;
    // Rune order (SpellGrammar): what a modifier does depends on where it stands around the shape runes.
    public static final float RUNE_RANGE_PER_DURATION      = 20f;  // Duration after Projectile: blocks of extra flight
    public static final float RUNE_MULTI_BOLT_DAMAGE       = 0.75f; // each bolt's share when Projectile repeats
    public static final float RUNE_MULTI_BOLT_SPREAD       = 5f;   // degrees between bolts flying side by side
    public static final int   RUNE_MAX_BOLTS               = 16;   // sanity bound on one volley
    public static final int   RUNE_RING_BOLTS              = 8;    // Radius then Projectile: bolts in every direction
    public static final int   RUNE_RING_BOLTS_PER_COPY     = 4;    // ...per extra Radius (or Projectile) rune
    public static final int   RUNE_MAX_RING_BOLTS          = 32;   // sanity bound on one ring
    public static final float RUNE_RING_BOLT_DAMAGE        = 0.5f; // each ring bolt's share of the hit
    public static final float RUNE_RING_RANGE              = 12f;
    public static final int   RUNE_PIERCE_PER_POWER        = 3;    // Power after Projectile: enemies a bolt punches through
    public static final float RUNE_KNOCKBACK_PER_POWER     = 5f;   // Power after Radius: push away from the centre (Kinetic: toward it)
    public static final float RUNE_WIND_PUSH               = 5f;   // a full-strength Wind hit's push
    public static final float RUNE_PUSH_LIFT               = 0.5f; // upward share of any rune push
    // Held spells (Duration before the shape): drain mana and last while the cast key is down.
    public static final float RUNE_HELD_MANA_FRACTION      = 0.6f; // of the spelling's base cost, per second
    public static final float RUNE_HELD_DAMAGE             = 0.5f; // each repeated volley's share of the hit
    public static final float RUNE_HELD_BOLT_INTERVAL      = 0.5f; // seconds between volleys; each Duration copy divides it
    public static final float RUNE_HELD_RING_INTERVAL      = 1f;
    public static final float RUNE_HELD_MIN_INTERVAL       = 0.1f;
    public static final float RUNE_STREAM_DAMAGE           = 0.35f; // each sweep's share of the hit: 1d8, a little over a cantrip's
    public static final float RUNE_STREAM_TICK             = 0.2f;
    public static final float RUNE_STREAM_RANGE            = 6f;   // streams of elements with no cone cantrip
    public static final float RUNE_STREAM_HALF_ANGLE       = 18f;  // degrees off the aim
    public static final float RUNE_HELD_MIN_SECONDS        = 1f;   // a held area lasts this long even when let go early
    public static final float RUNE_HOLD_REPORT_INTERVAL    = 0.25f; // how often the caster reports the key still down
    public static final float RUNE_HOLD_TIMEOUT            = 1f;   // silence after which the server lets a held spell go
    public static final float RUNE_ZONE_CRAWL_SPEED        = 2f;   // blocks per second a held area is steered at
    public static final float RUNE_ZONE_SINK_SPEED         = 6f;   // ...and sinks at while nothing is under it
    // Cantrips: rune-free, mana-only element bolts (weak and cheap).
    public static final float RUNE_CANTRIP_DAMAGE          = 4.5f; // average of its die: 1d8
    public static final float RUNE_CANTRIP_SWEEP_DAMAGE    = 3.5f; // ...of each sweep of a channelled one (Ember, Splash): 1d6
    public static final float RUNE_CANTRIP_MANA_COST       = 4f;   // before the INT discount
    public static final float RUNE_CANTRIP_RANGE           = 16f;
    /** The Kinetic cantrip (Surge) buffs its caster instead of firing: Speed for this long, seconds. */
    public static final float RUNE_KINETIC_SPEED_SECONDS   = 20f;
    /** ...moving this much faster (a fraction: 0.4 = 40%, on top of sprinting). */
    public static final float RUNE_KINETIC_SPEED_BONUS     = 0.4f;
    // The Luminosity cantrip (Glint) summons an orb of light that floats by its caster's head (the top right of the
    // first-person view), trailing their movement. A recast while it shines refreshes its time; a projectile or a
    // melee blow from anyone else puts it out.
    public static final float RUNE_LIGHT_ORB_SECONDS          = 30f;
    /** The orb dims over its last this-many seconds. */
    public static final float RUNE_LIGHT_ORB_FADE_SECONDS     = 5f;
    /** The orb brightens from nothing to full over this long after it leaves the fingertip. */
    public static final float RUNE_LIGHT_ORB_BRIGHTEN_SECONDS = 1.5f;
    // The Fire cantrip (Ember) is a held flamethrower: the cast (press) pays the cantrip's cost and winds up; the
    // flame then burns while the cast key is held, draining mana, sweeping a short cone every tick.
    public static final float RUNE_EMBER_FLAME_MANA_PER_SECOND = 8f;    // before the INT discount; ~6 s from 50 mana
    public static final float RUNE_EMBER_FLAME_TICK            = 0.2f;  // seconds between sweeps (one server spawn each)
    public static final float RUNE_EMBER_FLAME_RANGE           = 6f;    // blocks from the palm
    public static final float RUNE_EMBER_FLAME_HALF_ANGLE      = 15f;   // degrees off the aim
    public static final float RUNE_EMBER_FLAME_MIN_SECONDS     = 0.4f;  // a tap still throws this much flame
    // The Water cantrip (Splash) is a held spray, channelled as the flame is: the hand snatches the rune out of the
    // air, then sprays a shorter, wider, weaker cone for as long as the cast key is held; every soaked creature is
    // slowed. The numbers match the drawn spray (SB_Rune_Water_Spray.sbfx): retune both together.
    public static final float RUNE_SPLASH_SPRAY_MANA_PER_SECOND = 8f;   // before the INT discount
    public static final float RUNE_SPLASH_SPRAY_TICK            = 0.2f; // seconds between sweeps (one server spawn each)
    public static final float RUNE_SPLASH_SPRAY_RANGE           = 4f;   // blocks from the palm
    public static final float RUNE_SPLASH_SPRAY_HALF_ANGLE      = 32f;  // degrees off the aim
    public static final float RUNE_SPLASH_SPRAY_MIN_SECONDS     = 0.4f; // a tap still throws this much spray
    // Element effects, on top of the hit's arcane damage. Fire burns and stops rot.
    public static final float RUNE_FIRE_BURN_DURATION      = 3f;
    public static final float RUNE_FIRE_BURN_DPS_FRACTION  = 0.25f; // burn damage per second, as a share of the hit
    /** While a creature burns it cannot be blighted (a burn clears the rot already on it either way). */
    public static final boolean RUNE_BURNING_BLOCKS_ROT    = true;
    // Blight rots: longer and weaker per second than a burn (0.9 of the hit over 6 s vs Fire's 0.75 over 3 s).
    public static final float RUNE_BLIGHT_ROT_DURATION     = 6f;
    public static final float RUNE_BLIGHT_ROT_DPS_FRACTION = 0.15f; // rot damage per second, as a share of the hit
    public static final float RUNE_WATER_SLOW_DURATION     = 2.5f;
    public static final float RUNE_WATER_SLOW_MAGNITUDE    = 0.5f;  // 50% move-speed reduction
    public static final float RUNE_WATER_SOAK_DURATION     = 6f;    // soaked: Electricity jumps between soaked creatures
    // Rain soaks too: a creature dries this long after it leaves the rain, and a bare drizzle does not wet it.
    public static final float RAIN_SOAK_DURATION           = 6f;
    public static final float RAIN_SOAK_MIN_RATE           = 0.05f; // precipitation, 0..1
    // Electricity jumps from a soaked creature it hits to the nearest other soaked one, and on from there.
    public static final float RUNE_ELECTRIC_CHAIN_RANGE    = 6f;    // blocks one jump reaches
    public static final int   RUNE_ELECTRIC_CHAIN_MAX_JUMPS = 4;
    public static final float RUNE_ELECTRIC_CHAIN_FALLOFF  = 0.75f; // each jump's damage, as a share of the one before
    public static final float RUNE_LUMINOSITY_REVEAL_DURATION = 8f; // outlined through terrain, and cannot hide
    // Kinetic hits harder the further it has come: its damage goes from the near to the far multiplier over the range.
    public static final float RUNE_KINETIC_NEAR_MULT       = 0.5f;
    public static final float RUNE_KINETIC_FAR_MULT        = 1.5f;
    // Power after Projectile: a Kinetic bolt knocks what it pierces along its path, this much per creature it can pierce.
    public static final float RUNE_KINETIC_PUSH_PER_PIERCE = 1.5f;

    // ── Illusionist: Doubt passive ────────────────────────────────────────────
    public static final int   ILLUSIONIST_DOUBT_MAX_STACKS         = 3;
    public static final float ILLUSIONIST_DOUBT_DECAY_TIMEOUT      = 6f;    // sec without illusory contact before decay starts
    public static final float ILLUSIONIST_DOUBT_DECAY_INTERVAL     = 3f;    // one stack lost per interval after timeout
    public static final float ILLUSIONIST_SHAKEN_ATTACK_DELAY      = 0.15f; // sec hesitation added per Doubt stack
    public static final float ILLUSIONIST_SHAKEN_DURATION          = 2.0f;  // duration of SHAKEN refresh on stack change

    // ── Illusionist: Mirrored Deceit ability ──────────────────────────────────
    public static final float ILLUSIONIST_DECOY_DURATION           = 5.0f;  // sec decoys live
    public static final float ILLUSIONIST_DECOY_HIT_SLOW_DURATION  = 1.0f;
    public static final float ILLUSIONIST_DECOY_HIT_SLOW_MAG       = 0.5f;  // 50% speed reduction
    public static final float ILLUSIONIST_DECOY_REVEAL_DURATION    = 8.0f;  // sec mark persists after decoy hit
    public static final float ILLUSIONIST_MIRRORED_DECEIT_COOLDOWN = 12f;

    // ── Illusionist: Fracture ability ─────────────────────────────────────────
    public static final float ILLUSIONIST_FRACTURE_RANGE               = 32f;  // max range to detect Doubt-stacked enemies
    public static final float ILLUSIONIST_FRACTURE_STUN_BASE           = 0.5f; // sec stun at 1 stack
    public static final float ILLUSIONIST_FRACTURE_STUN_PER_STACK      = 0.4f; // added per stack above 1
    public static final float ILLUSIONIST_FRACTURE_BEWILDERED_DURATION = 3.0f; // friendly-fire/panic duration at 3 stacks
    public static final float ILLUSIONIST_FRACTURE_CONTAGION_RADIUS    = 6f;   // spread 1 Doubt to bystanders at Bewildered
    public static final float ILLUSIONIST_FRACTURE_COOLDOWN            = 14f;

    // ── Rogue: Momentum passive ───────────────────────────────────────────────
    // Stacks gained on dodge (and, later, parry); consumed in full when a crit lands,
    // amplifying that crit by the tier multiplier and applying a tier debuff (see
    // STEALTH_BLEED_* / STEALTH_CRIPPLE_* above, which Momentum reuses).
    public static final int   MOMENTUM_MAX_STACKS    = 3;
    public static final float MOMENTUM_T1_MULTIPLIER = 1.3f;
    public static final float MOMENTUM_T2_MULTIPLIER = 1.6f; // + BLEED on target
    public static final float MOMENTUM_T3_MULTIPLIER = 2.0f; // + CRIPPLE on target

    // ── Rogue: Shadow Step ability ────────────────────────────────────────────
    public static final float SHADOW_STEP_RANGE    = 12f; // blocks to a valid unaware target
    public static final float SHADOW_STEP_COOLDOWN = 18f;

    // ── Rogue: Caltrop Scatter ability ────────────────────────────────────────
    public static final int   CALTROP_CLUSTER_COUNT  = 5;
    public static final float CALTROP_CONE_ANGLE_DEG = 75f;  // full cone width
    public static final float CALTROP_CONE_RANGE     = 7f;   // blocks
    public static final float CALTROP_DURATION       = 75f;  // seconds before an untriggered cluster expires
    public static final float CALTROP_COOLDOWN       = 14f;
    public static final float CALTROP_CONTACT_RADIUS = 0.6f; // blocks — contact distance that trips a cluster

    // ── Class talent trees ────────────────────────────────────────────────────
    /** Ranks needed in lower tiers (core abilities + all paths) to open tier I..IV. */
    public static final int[] CLASS_TREE_TIER_GATES    = {0, 5, 15, 30};
    public static final int   TALENT_MAX_RANK_PASSIVE  = 8;
    public static final int   TALENT_MAX_RANK_ABILITY  = 10; // path ability nodes (core abilities take no ranks)
    public static final int   TALENT_MAX_RANK_MODIFIER = 5;
    public static final int   TALENT_MAX_RANK_CAPSTONE = 1;
    public static final int   MULTICLASS_PENALTY       = 1;  // extra CP per rank per class beyond the 2nd

    // ── Weapon training ───────────────────────────────────────────────────────
    public static final int   WTP_CLASS_RANKS_PER_POINT = 5;
    public static final int   WTP_MAX_PER_CLASS         = Integer.MAX_VALUE;
    public static final int   WTP_STARTING_GRANT        = 1;
}
