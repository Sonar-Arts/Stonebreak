package com.stonebreak.player.combat.magic.runes;

import com.stonebreak.player.combat.magic.MagicSchool;

/**
 * Every rune the game knows. The seven elements are the Rules of Runes set (plus Blight); each is
 * also a Resonance pseudo-school. Modifiers shape the element's effect and repeat linearly. A new
 * rune is a new constant (plus, for an element, an effect in the effect registry).
 *
 * <p>Saved by {@link #name()} (a renamed rune keeps its old name as an alias in {@link #byName}),
 * sent over the network by {@link #ordinal()}. The elements stay first and contiguous, because the
 * Runes screen indexes its tiles and cantrip rows by ordinal; inserting or reordering constants
 * changes the wire, so it needs a protocol bump.</p>
 */
public enum RuneType {
    FIRE("Fire", RuneFamily.ELEMENT, 5f, MagicSchool.FIRE, 0xFFE8572A, "Fi"),
    WATER("Water", RuneFamily.ELEMENT, 5f, MagicSchool.WATER, 0xFF3C8DE0, "Wa"),
    ELECTRICITY("Electricity", RuneFamily.ELEMENT, 5f, MagicSchool.ELECTRICITY, 0xFFE8D23A, "El"),
    WIND("Wind", RuneFamily.ELEMENT, 5f, MagicSchool.WIND, 0xFF9AD9B4, "Wi"),
    KINETIC("Kinetic", RuneFamily.ELEMENT, 5f, MagicSchool.KINETIC, 0xFFB07AD8, "Ki"),
    LUMINOSITY("Luminosity", RuneFamily.ELEMENT, 5f, MagicSchool.LUMINOSITY, 0xFFFFF4C8, "Lu"),
    BLIGHT("Blight", RuneFamily.ELEMENT, 5f, MagicSchool.BLIGHT, 0xFF8FA83A, "Bl"),

    PROJECTILE("Projectile", RuneFamily.MODIFIER, 3f, null, 0xFFB8B8B8, "Pr"),
    RADIUS("Radius", RuneFamily.MODIFIER, 3f, null, 0xFFB8B8B8, "Ra"),
    DURATION("Duration", RuneFamily.MODIFIER, 3f, null, 0xFFB8B8B8, "Du"),
    POWER("Power", RuneFamily.MODIFIER, 4f, null, 0xFFB8B8B8, "Po");

    private final String displayName;
    private final RuneFamily family;
    private final float manaCost;
    private final MagicSchool school;
    private final int color;
    private final String glyph;

    RuneType(String displayName, RuneFamily family, float manaCost, MagicSchool school, int color, String glyph) {
        this.displayName = displayName;
        this.family = family;
        this.manaCost = manaCost;
        this.school = school;
        this.color = color;
        this.glyph = glyph;
    }

    public String displayName() { return displayName; }

    public RuneFamily family() { return family; }

    public boolean isElement() { return family == RuneFamily.ELEMENT; }

    /** Mana this rune adds to a spelling's base cost. */
    public float manaCost() { return manaCost; }

    /** The Resonance pseudo-school of an element; null for a modifier. */
    public MagicSchool school() { return school; }

    /** ARGB tint for UI tiles and spell visuals. */
    public int color() { return color; }

    /** Short label drawn on the rune's tile. */
    public String glyph() { return glyph; }

    /**
     * The rune with this saved name, or null when unknown (a rune since removed). Old saves name
     * Kinetic by its former name, Momentum.
     */
    public static RuneType byName(String name) {
        if (name == null) return null;
        if (name.equals("MOMENTUM")) return KINETIC;
        for (RuneType t : values()) {
            if (t.name().equals(name)) return t;
        }
        return null;
    }

    /** The rune with this network index, or null when out of range. */
    public static RuneType byOrdinal(int ordinal) {
        RuneType[] all = values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
    }
}
