package com.stonebreak.mobs.entities.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_ELECTRIC_CHAIN_FALLOFF;
import static com.stonebreak.player.PlayerConstants.RUNE_ELECTRIC_CHAIN_MAX_JUMPS;
import static com.stonebreak.player.PlayerConstants.RUNE_ELECTRIC_CHAIN_RANGE;

import com.stonebreak.core.Game;
import com.stonebreak.items.weapon.CombatRolls;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ProjectileDamage;
import com.stonebreak.mobs.entities.RuneStrike;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.world.ServerMutationSinks;
import com.stonebreak.world.World;
import org.joml.Vector3d;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Electricity running through water: from a soaked creature it hit, to the nearest other soaked one in reach, and on
 * from there, weaker with every jump and never to the same creature twice. A jump carries the damage only, none of the
 * spell's other elements.
 */
final class ElectricChain {

    private ElectricChain() {
    }

    /** Chains on from {@code first}, just hit by dice averaging {@code damage}; nothing when it is not soaked. */
    static void from(LivingEntity first, float damage, RuneHit hit) {
        if (!first.hasStatusEffect(StatusEffectType.SOAKED)) return;
        List<LivingEntity> creatures = hit.creatures();
        Set<LivingEntity> visited = new HashSet<>();
        visited.add(first);
        LivingEntity at = first;
        for (int jump = 0; jump < RUNE_ELECTRIC_CHAIN_MAX_JUMPS; jump++) {
            LivingEntity next = nearestSoaked(at, creatures, visited);
            if (next == null) return;
            visited.add(next);
            damage *= RUNE_ELECTRIC_CHAIN_FALLOFF;
            float healthBefore = next.getHealth();
            ProjectileDamage.deal(hit.world(), hit.creditPlayerId(), next, CombatRolls.spell(next.random(), damage, 0),
                    LivingEntity.DamageSource.ARCANE, LivingEntity.CHAIN_JUMP);
            // A jump onto a creature still invulnerable from the last one runs on, but shows nothing: a spell striking
            // a crowd starts a chain from everyone in it.
            if (next.getHealth() < healthBefore) showArc(hit.world(), at, next);
            at = next;
        }
    }

    private static LivingEntity nearestSoaked(LivingEntity at, List<LivingEntity> creatures, Set<LivingEntity> visited) {
        LivingEntity nearest = null;
        double best = RUNE_ELECTRIC_CHAIN_RANGE;
        for (LivingEntity le : creatures) {
            if (visited.contains(le) || !RuneStrike.strikes(le) || !le.hasStatusEffect(StatusEffectType.SOAKED)) continue;
            double distance = le.getPosition().distance(at.getPosition());
            if (distance <= best) {
                best = distance;
                nearest = le;
            }
        }
        return nearest;
    }

    /**
     * Draws the jump: here in the world this client renders, else through the server world's sink to the players near
     * it ({@code RuneArcS2C}), as {@link com.stonebreak.audio.EntitySounds#emit} routes a voice.
     */
    private static void showArc(World world, LivingEntity from, LivingEntity to) {
        Vector3d a = middle(from), b = middle(to);
        if (world == Game.getWorld()) {
            RuneSpellFx.arc(a, b);
            return;
        }
        ServerMutationSinks sinks = world.serverSinks();
        ServerMutationSinks.RuneArcSink sink = sinks != null ? sinks.runeArcs() : null;
        if (sink != null) sink.onServerRuneArc(a, b);
    }

    private static Vector3d middle(LivingEntity le) {
        return new Vector3d(le.getPosition()).add(0, le.getHeight() * 0.5, 0);
    }
}
