package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.Figures;

import java.lang.foreign.MemorySegment;
import java.util.List;

/**
 * The wearable cosmetics and the sockets they hang on, shared by every host that wears them — the
 * player's look options and goblin loadouts draw on this one catalog.
 *
 * <p>One asset fits every host because each host's socket carries the fit (position, rotation,
 * scale): a host only needs a socket with the right name.
 */
public final class Clothing {

    /** Top of the head: hats and bandanas. */
    public static final String HAT_SOCKET = "Hatzone";
    /** Side of the head, at the ear. */
    public static final String EARRING_SOCKET = "Earring";

    public static final String PIRATE_HAT = "/sbe/Clothing/SB_PirateHat.sbe";
    /** One bandana model; its colours are the asset's appearance variants. */
    public static final String BANDANA = "/sbe/Clothing/SB_Bandana.sbe";
    public static final String GOLD_EARRING = "/sbe/Clothing/SB_GoldEarring.sbe";

    /** Variant names authored in {@link #BANDANA}. */
    public static final List<String> BANDANA_COLORS = List.of("Red", "Blue", "Green", "Black");

    private Clothing() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** The attach point an attachable model may author (OMO attachment point of this name): where it is worn. */
    public static final String MOUNT_POINT = "mount";

    /**
     * Puts {@code resourcePath}'s {@code variant} on {@code socket} as mount {@code mountName}, replacing whatever
     * that mount held. A null path just clears it, and so does an asset that fails to load — a missing hat must
     * never leave the previous one on. The model is worn by its own {@link #MOUNT_POINT} when it authors one, else
     * by its origin.
     */
    public static void wear(BodyMounts mounts, String mountName, String socket, String resourcePath, String variant) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(FiguresAbi.sbg_worn_wear(mounts.handle(), Figures.content(), s.of(mountName), s.of(socket), s.of(resourcePath), s.of(variant)));
        }
    }

    /**
     * Puts the skinned garment {@code resourcePath} ({@code variant}) on as garment {@code name}, hiding the body's
     * vertex groups {@code hides} while worn; replaces whatever garment {@code name} was. A null path just takes it
     * off, and so does an asset that fails to load (never leave the previous one on).
     */
    public static void wearGarment(BodyMounts mounts, String name, String resourcePath, String variant,
                                   java.util.Set<String> hides) {
        try (Scratch s = Scratch.open()) {
            java.util.Set<String> groups = hides == null ? java.util.Set.of() : hides;
            GameLibrary.check(FiguresAbi.sbg_worn_dress(mounts.handle(), Figures.content(), s.of(name), s.of(resourcePath), s.of(variant),
                BodyMounts.texts(s, groups), groups.size()));
        }
    }

    /** {@code wear} with the mount named after its socket (one item per socket: goblin loadouts). */
    public static void wear(BodyMounts mounts, String socket, String resourcePath, String variant) {
        wear(mounts, socket, socket, resourcePath, variant);
    }

    /** The model's own {@link #MOUNT_POINT} (rest model space), or null = its origin. */
    public static org.joml.Matrix4f mountPoint(EntityAsset asset, String variant) {
        try (Scratch s = Scratch.open()) {
            MemorySegment at = s.bytes(64);
            return GameLibrary.check(FiguresAbi.sbg_figure_mount_point(Figures.of(asset), s.of(variant), at)) == 0 ? null
                : NativeMatrices.read(at, 0, new org.joml.Matrix4f());
        }
    }
}
