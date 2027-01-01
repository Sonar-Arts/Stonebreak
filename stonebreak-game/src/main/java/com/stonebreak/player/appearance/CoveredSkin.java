package com.stonebreak.player.appearance;

import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.Scratch;

import java.lang.foreign.MemorySegment;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The vertex-group naming rule for skin a garment covers (OpenMason #172): a body model marks the skin under garment
 * {@code g} with the vertex group {@code covered_<g>}; wearing {@code g} hides every triangle wholly inside that group
 * (the engine's mask plan: no gap opens at the garment's edge, and two garments hide the union). A worn cosmetic names
 * the garments it covers ({@code covers} in {@code cosmetics.json}); its body hides their groups in every pass through
 * {@code BodyMounts.hiddenGroups()}, so skin never pokes through a worn garment and shows again when it comes off.
 * A model without such groups ignores them. GL-free.
 */
public final class CoveredSkin {

    /** Prefix of a covered-skin vertex group. */
    public static final String PREFIX = "covered_";

    private CoveredSkin() {
    }

    /** The group a garment covers: {@code covered_<garment>} (lower case, as authored). Null / blank = null. */
    public static String groupFor(String garment) {
        try (Scratch s = Scratch.open()) {
            MemorySegment name = s.of(garment);
            return s.text((out, cap) -> FiguresAbi.sbg_covered_group(name, out, cap));
        }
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
