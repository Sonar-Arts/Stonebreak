package com.stonebreak.rendering.gameWorld.shadow;

import com.openmason.engine.rendering.lighting.MasonLights;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.world.World;

import java.util.Set;
import java.util.TreeSet;

/** The torch shadows' plan, up to the draws: what a test without GL can ask for. */
public final class TorchPlans {
    private TorchPlans() {}

    public static MasonLights.PointShadows plan(TorchShadowRenderer renderer, World world, Player player,
                                                AnimatedBlockRenderer animated) {
        return renderer.plan(world, player, animated, 0f);
    }

    /** The casters some face draws, after the exclusions; once per plan. */
    public static Set<Integer> wanted(ShadowCasters casters) {
        Set<Integer> wanted = new TreeSet<>();
        for (int caster = casters.pass().wanted(); caster >= 0; caster = casters.pass().wanted()) wanted.add(caster);
        return wanted;
    }
}
