package com.stonebreak.blocks.cactus;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.PlayerAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.world.World;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Cactus contact rules shared by the player's contact handler
 * ({@code player/combat/CactusContactDamage}) and the mob pulse system
 * ({@code CactusContactSystem}): the eighth-heart damage step, the 0.5 s pulse
 * interval, and the AABB-overlap probe that detects a body touching spiky cells.
 *
 * <p>The probe exists because cacti are solid: collision keeps a body flush against
 * the cell boundary rather than inside it, so "walked against" is an adjacent-cell
 * contact — there is no block-touch callback to hook (mirrors how the ICE-vs-SNOW
 * renderer rule re-probes neighbours).
 */
public final class CactusContactRules {

    /** One contact pulse every 0.5 s while a body stays in contact. */
    public static final float PULSE_INTERVAL = PlayerAbi.SBG_CACTUS_SECONDS;
    /** Eighth heart = 0.25 hearts; hearts are 2.0 HP each ({@code PlayerConstants.HEALTH_PER_HEART}). */
    public static final float DAMAGE_PER_PULSE = PlayerAbi.SBG_CACTUS_DAMAGE;

    private CactusContactRules() {}

    /**
     * True when any cactus cell overlaps the world-space box or is right beside it: a cactus is solid, so a body that walked against one ends where
     * it begins.
     */
    public static boolean touchesCactus(World world,
                                        double minX, double minY, double minZ,
                                        double maxX, double maxY, double maxZ) {
        try (Scratch s = Scratch.open()) {
            MemorySegment box = s.bytes(48);
            double[] sides = {minX, minY, minZ, maxX, maxY, maxZ};
            MemorySegment.copy(sides, 0, box, ValueLayout.JAVA_DOUBLE, 0, 6);
            return WorldCells.of(world).lend(cells -> GameLibrary.check(PlayerAbi.sbg_touches_cactus(GameContent.handle(), cells, box))) != 0;
        }
    }
}
