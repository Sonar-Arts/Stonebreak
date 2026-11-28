package com.stonebreak.player.appearance;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The vertex-group naming rule for skin a garment covers (OpenMason #172): a body model marks the skin under garment
 * {@code g} with the vertex group {@code covered_<g>}; wearing {@code g} hides every triangle wholly inside that group
 * (the engine's mask plan: no gap opens at the garment's edge, and two garments hide the union). This is the hook the
 * player rebuild (#462) wires to equipped items: {@code Player.coverSkin(garments)} /
 * {@code RemotePlayer.coverSkin(garments)} -> the body's {@code PlayerBodyAnimator.setHiddenGroups}. A model without
 * such groups ignores them. GL-free.
 */
public final class CoveredSkin {

    /** Prefix of a covered-skin vertex group. */
    public static final String PREFIX = "covered_";

    /**
     * The garments every player body always wears (the rebuilt player's outfit, #462): their covered skin is hidden on
     * every body by default, so skin never pokes through them in any pose (user 2026-11-28: "in third person, back
     * clips with back of the player's jacket" - the punch's forward shoulders pushed the shoulder-blade skin 25 mm
     * through the jacket's back; Blender's HideCovered modifier had always hidden it).
     */
    public static final java.util.List<String> BASE_OUTFIT = java.util.List.of("jacket", "undershirt", "trousers");

    private CoveredSkin() {
    }

    /** The group a garment covers: {@code covered_<garment>} (lower case, as authored). Null / blank = null. */
    public static String groupFor(String garment) {
        if (garment == null || garment.isBlank()) return null;
        return PREFIX + garment.trim().toLowerCase(Locale.ROOT);
    }

    /** The groups a body hides wearing the base outfit plus {@code garments} (null = the base outfit alone). */
    public static Set<String> wornGroups(Collection<String> garments) {
        Set<String> out = groupsFor(BASE_OUTFIT);
        out.addAll(groupsFor(garments));
        return out;
    }

    /** The groups the given garments cover, in order, without duplicates (null = none). */
    public static Set<String> groupsFor(Collection<String> garments) {
        Set<String> out = new LinkedHashSet<>();
        if (garments != null) {
            for (String g : garments) {
                String group = groupFor(g);
                if (group != null) out.add(group);
            }
        }
        return out;
    }
}
