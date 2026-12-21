package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.AbilitySpell;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellCost;
import com.stonebreak.player.combat.magic.runes.SpellGrammar;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellStep;
import java.util.EnumMap;
import java.util.Map;

/**
 * Owns the Arcanist's runic spellcasting: the spell slots of the player's
 * {@link com.stonebreak.player.combat.magic.runes.RunePouch}, cast one key each, the rune-free
 * cantrip, and the Resonance
 * passive that reads each cast's element. Mirrors the controller-per-concern pattern used by
 * {@link com.stonebreak.player.combat.berserker.BerserkerAbilityController} and
 * {@link com.stonebreak.player.combat.ranger.RangerAbilityController}.
 *
 * <p>Every cast goes through the single {@link #castSpell} path, so Resonance tracking (element
 * changes, Overloaded discharge, same-element echo) can never be bypassed, and a blocked cast never
 * advances Resonance, burns mana or spends runes.</p>
 */
public class ArcanistAbilityController {

    public static final String CLASS_ID = "arcanist";
    /** The Arcanist's one core ability: casting runic spells. Granted by a rank in any Arcanist path. */
    public static final String RUNIC_SPELLING_KEY = CLASS_ID + ":0";

    private final ResonanceTracker resonance = new ResonanceTracker();
    private final CastCooldown cooldown = new CastCooldown(PlayerConstants.RUNE_CAST_COOLDOWN);
    private final RuneSpellLauncher launcher;
    /** The spell slot held down, if its spell has something to hold. */
    private final HeldCast held;
    private int lastCastId;
    /**
     * The cantrips cast with a left-hand gesture, by element: Gust (Wind) winds up before it flies
     * ({@link PlayerGesture#CAST_GUST}); Surge (Kinetic) conjures runes and closes the fist on them for a Speed buff
     * ({@link PlayerGesture#CAST_KINETIC}); Rot (Blight) strains its grip around the rot and lets it go
     * ({@link PlayerGesture#CAST_ROT}); Spark (Electricity) snaps and fires off the tip of a finger gun
     * ({@link PlayerGesture#CAST_SPARK}); Ember (Fire) condenses its rune and throws a flame that burns while the cast
     * key is held ({@link PlayerGesture#CAST_EMBER}, {@link ConeChannel}); Splash (Water) snatches its rune out of the
     * air and sprays a cone of water from the open hand while the cast key is held ({@link PlayerGesture#CAST_SPLASH});
     * Glint (Luminosity) circles a fingertip while its rune climbs the arm, then points an orb of light up to the top
     * right of the view ({@link PlayerGesture#CAST_LIGHT}, {@link LightOrbLauncher}). Any other cantrip launches on the
     * press.
     */
    private final Map<RuneType, GestureLauncher> windups = new EnumMap<>(RuneType.class);

    public ArcanistAbilityController() {
        this(NetworkRuneLauncher.INSTANCE);
    }

    public ArcanistAbilityController(RuneSpellLauncher launcher) {
        this.launcher = launcher;
        this.held = new HeldCast(launcher);
        windups.put(RuneType.WIND, new WindupLauncher(launcher, PlayerGesture.CAST_GUST));
        windups.put(RuneType.KINETIC, new WindupLauncher(new SpeedBuffLauncher(), PlayerGesture.CAST_KINETIC));
        windups.put(RuneType.BLIGHT, new WindupLauncher(launcher, PlayerGesture.CAST_ROT));
        windups.put(RuneType.ELECTRICITY, new WindupLauncher(launcher, PlayerGesture.CAST_SPARK));
        windups.put(RuneType.FIRE, new ConeChannel(launcher, RuneCone.FLAME, PlayerGesture.CAST_EMBER,
                PlayerGesture.CAST_EMBER_HOLD));
        windups.put(RuneType.WATER, new ConeChannel(launcher, RuneCone.SPRAY, PlayerGesture.CAST_SPLASH,
                PlayerGesture.CAST_SPLASH_HOLD));
        windups.put(RuneType.LUMINOSITY, new WindupLauncher(new LightOrbLauncher(), PlayerGesture.CAST_LIGHT));
    }

    public void update(float deltaTime, Player player) {
        cooldown.tick(deltaTime);
        for (GestureLauncher w : windups.values()) w.tick(deltaTime, player);
        held.tick(deltaTime, player);
    }

    /** The arm gesture the caster's body plays now (a cast's wind-up), {@link PlayerGesture#NONE} when none. */
    public PlayerGesture gesture() {
        for (GestureLauncher w : windups.values()) {
            PlayerGesture g = w.gesture();
            if (g != PlayerGesture.NONE) return g;
        }
        return held.gesture();
    }

    /** Casts spell slot {@code slot}; false when it cannot be cast (and then nothing is spent). */
    public boolean tryCastSlot(Player player, int slot) {
        if (slot < 0 || slot >= player.getRunePouch().slotCount()) return false;
        SpellPattern pattern = player.getRunePouch().slot(slot).pattern();
        // Held in talons: only a spell that is all area goes off (an empty slot does nothing anyway).
        if (pattern != null && !SpellGrammar.isAreaSpell(pattern) && player.getConstrained().refuses(player)) {
            return false;
        }
        // A stream needs the arm: a gesture still playing holds it.
        if (pattern != null && anyGestureBusy()
                && SpellGrammar.parse(pattern).get(0).form() == SpellStep.Form.STREAM) {
            return false;
        }
        return castSpell(player, new RuneSlotSpell(player.getRunePouch(), slot, cooldown, launcher, held,
                ++lastCastId));
    }

    /**
     * Casts the chosen cantrip: mana only, never runes, so it works with every slot empty. Shares
     * the slots' cooldown and feeds Resonance like any spell. False when it cannot be cast.
     */
    public boolean tryCastCantrip(Player player) {
        if (player.getConstrained().refuses(player)) return false;
        RuneType element = player.getRunePouch().cantrip();
        GestureLauncher windup = windups.get(element);
        // One arm, one gesture: another gesture still playing (its follow-through or rest) holds this one
        if (windup != null && anyGestureBusy()) return false;
        return castSpell(player, new CantripSpell(element, cooldown, windup != null ? windup : launcher));
    }

    /**
     * Whether the cantrip's cast key is held down this frame: a channelled cantrip (Ember's flame, Splash's spray) lasts
     * while it is.
     * Call every frame (false outside gameplay).
     */
    public void setCantripHeld(boolean held) {
        for (GestureLauncher w : windups.values()) w.setHeld(held);
    }

    /**
     * Whether spell slot {@code slot}'s cast key is held down this frame: a spell with a held step lasts while it is.
     * Call every frame for every slot (false outside gameplay).
     */
    public void setSlotHeld(int slot, boolean down) {
        held.setHeld(slot, down);
    }

    /** Lets every held key go (a menu or the chat took the keyboard). */
    public void releaseHeldKeys() {
        setCantripHeld(false);
        for (int i = 0; i < PlayerConstants.RUNE_SPELL_SLOTS; i++) setSlotHeld(i, false);
    }

    /** Breaks off whatever is being cast: a gesture throws nothing more, a held spell is let go. */
    public void interrupt(Player player) {
        for (GestureLauncher w : windups.values()) w.reset();
        held.interrupt(player);
    }

    /** Clears Resonance and the cast cooldown (world reload). Runes are saved state and stay. */
    public void reset() {
        resonance.reset();
        cooldown.reset();
        held.reset();
        for (GestureLauncher w : windups.values()) w.reset();
    }

    /** True while a spell is gathering in the hand (cast but not yet launched). */
    private boolean anyWinding() {
        for (GestureLauncher w : windups.values()) if (w.winding()) return true;
        return false;
    }

    /** True while any gesture plays or rests after playing. */
    private boolean anyGestureBusy() {
        for (GestureLauncher w : windups.values()) if (w.busy()) return true;
        return false;
    }

    /**
     * The single cast path: preview Resonance modifiers, pay the INT-discounted mana cost, execute,
     * then commit the cast to Resonance. Mana is refunded when activation fails after payment.
     */
    private boolean castSpell(Player player, AbilitySpell spell) {
        // A spell still gathering in the hand, or held, makes every other cast wait.
        if (!canCastRunes(player.getCharacterStats()) || spell.isActive() || anyWinding()
                || held.active()) {
            return false;
        }

        SpellCast cast = resonance.preview(spell.getMagicSchool());
        float cost = SpellCost.manaPaid(spell.getBaseManaCost(),
                player.getCharacterStats().getIntelligence(), cast.manaCostMult());
        if (!player.getManaController().trySpend(cost)) return false;
        if (!spell.tryActivate(player, cast)) {
            player.getManaController().refund(cost);
            return false;
        }
        resonance.commitCast(spell.getMagicSchool());
        return true;
    }

    /** An Arcanist as primary class (even before a first rank) or as any multiclass. */
    public static boolean isArcanist(CharacterStats stats) {
        return stats != null && (CLASS_ID.equals(stats.getSelectedClassId()) || stats.hasClass(CLASS_ID));
    }

    /**
     * May cast runic spells: exactly the server's spawn rule (primary class Arcanist and the ability
     * unlocked), so the server never refuses a cast whose runes were already spent.
     */
    public static boolean canCastRunes(CharacterStats stats) {
        return stats != null && CLASS_ID.equals(stats.getSelectedClassId()) && stats.hasAbility(RUNIC_SPELLING_KEY);
    }

    public ResonanceTracker getResonance() { return resonance; }

    public CastCooldown getCooldown() { return cooldown; }
}
