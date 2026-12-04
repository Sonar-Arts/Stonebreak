package com.stonebreak.mobs.goblin.camp;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.goblin.GoblinLoadout;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Reads the camp data older saves kept inside the fire's state string ({@code ;camp=<base64>}):
 * the roster's loadouts, the chest, the repair wait, the pouch and (version 2) the world tick it
 * stood at. Read-only: a camp loaded this way is saved from then on as a {@link CampRecord} in its
 * cube's {@link CampSectionCodec#SECTION}, and its fire's state string drops the data.
 *
 * <p>Text lines in base64url: {@code m <loadout>}, {@code c x y z}, {@code r <seconds>},
 * {@code t <tick>} (version 2), {@code s <item> <count>}. Old goblins have no spot and no wounds:
 * they come back at the fire, unhurt.
 */
public final class LegacyCampCodec {

    private LegacyCampCodec() {
    }

    /** The text of a legacy camp, as {@link #decode} reads it (tests and tools build old saves with it). */
    static String wrap(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * A camp at {@code fire} with every member waiting to be brought back, owing the time since its
     * stamp; an unreadable one is empty.
     */
    public static GoblinCamp decode(BlockPos fire, String data) {
        GoblinCamp camp = new GoblinCamp(fire);
        String text;
        try {
            text = new String(Base64.getUrlDecoder().decode(data), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return camp;
        }
        for (String line : text.split("\n")) {
            if (line.startsWith("m ")) {
                camp.addWaiting(GoblinLoadout.decode(line.substring(2)));
            } else if (line.startsWith("c ")) {
                String[] p = line.substring(2).split(" ");
                try {
                    camp.setChest(new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])));
                } catch (RuntimeException ignored) {
                    // no chest: the camp builds a new one
                }
            } else if (line.startsWith("r ")) {
                try {
                    camp.setRepairWait(Float.parseFloat(line.substring(2).trim()));
                } catch (NumberFormatException ignored) {
                    // no wait: the camp may build straight away
                }
            } else if (line.startsWith("t ")) {
                try {
                    camp.setOfflineSince(Long.parseLong(line.substring(2).trim()));
                } catch (NumberFormatException ignored) {
                    // no stamp: the camp owes no time
                }
            } else if (line.startsWith("s ")) {
                String[] parts = line.substring(2).split(" ");
                try {
                    ItemStack stack = new ItemStack(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
                    if (!stack.isEmpty()) {
                        camp.pouch().add(stack);
                    }
                } catch (RuntimeException ignored) {
                    // a damaged line loses that stack, not the camp
                }
            }
        }
        return camp;
    }
}
