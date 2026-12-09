package com.stonebreak.player.combat.magic;

/**
 * Categorises spells by the nature of the magic used. Schools drive the Arcanist's
 * Resonance passive (stacks build by varying schools across casts) and will be
 * referenced by future spellcasting classes (Illusionist, Bard, ...).
 *
 * <p>The last seven are pseudo-schools, one per rune element: a runic spell belongs to the
 * school of its element rune, so Resonance reads the element of whatever is cast
 * ({@link com.stonebreak.player.combat.magic.runes.RuneType#school()}).</p>
 */
public enum MagicSchool {
    ARCANA("Arcana", "Raw magical force, direct damage and amplification"),
    CONJURATION("Conjuration", "Zone creation, summoning, terrain effects"),
    ILLUSION("Illusion", "Perception manipulation, misdirection, deception"),
    ENCHANTMENT("Enchantment", "Mind and will influence, crowd control"),
    TRANSMUTATION("Transmutation", "Property alteration, buffs and debuffs"),
    DIVINATION("Divination", "Prediction, information, weakness exposure"),

    // Rune elements as pseudo-schools.
    FIRE("Fire", "Rune element: burns"),
    WATER("Water", "Rune element: drenches and slows"),
    ELECTRICITY("Electricity", "Rune element: shocks"),
    WIND("Wind", "Rune element: gusts"),
    KINETIC("Kinetic", "Rune element: force in motion"),
    LUMINOSITY("Luminosity", "Rune element: light"),
    BLIGHT("Blight", "Rune element: rot and decay");

    private final String displayName;
    private final String description;

    MagicSchool(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String getDisplayName() { return displayName; }

    public String getDescription() { return description; }
}
