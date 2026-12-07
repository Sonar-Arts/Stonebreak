package com.stonebreak.player.combat.arcanist;

import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.combat.magic.AbilitySpell;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellCost;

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
    /** The Gust cantrip (Wind) winds up in the left hand before it flies ({@link PlayerGesture#CAST_GUST}). */
    private final WindupLauncher gustLauncher;

    public ArcanistAbilityController() {
        this(NetworkRuneLauncher.INSTANCE);
    }

    public ArcanistAbilityController(RuneSpellLauncher launcher) {
        this.launcher = launcher;
        this.gustLauncher = new WindupLauncher(launcher, PlayerGesture.CAST_GUST);
    }

    public void update(float deltaTime, Player player) {
        cooldown.tick(deltaTime);
        gustLauncher.tick(deltaTime, player);
    }

    /** The arm gesture the caster's body plays now (a cast's wind-up), {@link PlayerGesture#NONE} when none. */
    public PlayerGesture gesture() {
        return gustLauncher.gesture();
    }

    /** Casts spell slot {@code slot}; false when it cannot be cast (and then nothing is spent). */
    public boolean tryCastSlot(Player player, int slot) {
        if (slot < 0 || slot >= player.getRunePouch().slotCount()) return false;
        return castSpell(player, new RuneSlotSpell(player.getRunePouch(), slot, cooldown, launcher));
    }

    /**
     * Casts the chosen cantrip: mana only, never runes, so it works with every slot empty. Shares
     * the slots' cooldown and feeds Resonance like any spell. False when it cannot be cast.
     */
    public boolean tryCastCantrip(Player player) {
        RuneType element = player.getRunePouch().cantrip();
        return castSpell(player, new CantripSpell(element, cooldown,
                element == RuneType.WIND ? gustLauncher : launcher));
    }

    /** Clears Resonance and the cast cooldown (world reload). Runes are saved state and stay. */
    public void reset() {
        resonance.reset();
        cooldown.reset();
        gustLauncher.reset();
    }

    /**
     * The single cast path: preview Resonance modifiers, pay the INT-discounted mana cost, execute,
     * then commit the cast to Resonance. Mana is refunded when activation fails after payment.
     */
    private boolean castSpell(Player player, AbilitySpell spell) {
        // A spell still gathering in the hand holds every other cast until it has flown.
        if (!canCastRunes(player.getCharacterStats()) || spell.isActive() || gustLauncher.winding()) return false;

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
