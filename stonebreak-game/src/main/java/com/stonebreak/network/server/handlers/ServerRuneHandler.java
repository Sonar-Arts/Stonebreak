package com.stonebreak.network.server.handlers;

import com.stonebreak.util.SimClock;
import static com.stonebreak.player.PlayerConstants.ARCANIST_SAME_SCHOOL_MIN_DAMAGE_MULTIPLIER;

import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.RuneSpellRunner;
import com.stonebreak.mobs.entities.ai.perception.Loudness;
import com.stonebreak.mobs.entities.ai.perception.NoiseBus;
import com.stonebreak.mobs.entities.runes.RuneHold;
import com.stonebreak.network.packet.entity.RuneCastC2S;
import com.stonebreak.network.packet.entity.RuneHoldC2S;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.network.server.combat.CombatRules;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellStep;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Server-side runic spells (spell slots; cantrips are {@code ProjectileSpawnC2S} kinds). The client sends the spelling
 * and where it leaves from; the server compiles it with the stats it knows and runs every step
 * ({@link RuneSpellRunner}). Server thread only.
 */
public final class ServerRuneHandler {

    /** A spell starts near its caster. */
    private static final double MAX_CAST_DIST_SQ = 8.0 * 8.0;
    /** How loud a cast is at the caster (as rune bolts are). */
    private static final float CAST_LOUDNESS = 6f;

    public void handleCast(ServerPlayer sp, RuneCastC2S pkt, ServerWorldContext ctx) {
        EntityManager em = ctx.entityManager();
        if (em == null || !sp.isLiveInWorld() || !CombatRules.mayCastRunes(sp.serverStats())) return;
        Vector3d at = new Vector3d(pkt.x(), pkt.y(), pkt.z());
        Vector3f dir = new Vector3f(pkt.dx(), pkt.dy(), pkt.dz());
        if (!at.isFinite() || !dir.isFinite() || dir.lengthSquared() < 1e-6f || !Float.isFinite(pkt.damageMult())
                || at.distanceSquared(sp.x(), sp.y(), sp.z()) > MAX_CAST_DIST_SQ
                || SpellPattern.validate(pkt.runes()) != null) {
            return;
        }
        long now = SimClock.nanoTime();
        RuneHold hold = sp.runeHold();
        // The next volley or sweep of the spell being held, or a cast of its own.
        RuneCast cast = hold.holding(pkt.castId(), now) && repeats(hold.cast()) ? hold.cast() : null;
        if (cast != null ? !sp.combat().tryRuneRepeat(now) : !sp.combat().tryRuneCast(now)) return;
        if (ServerEntityHandler.countOwned(em, sp.playerId(), com.stonebreak.mobs.entities.EntityType.RUNE_BOLT)
                >= CombatRules.MAX_LIVE_RUNE_BOLTS
                || ServerEntityHandler.countOwned(em, sp.playerId(), com.stonebreak.mobs.entities.EntityType.RUNE_ZONE)
                >= CombatRules.MAX_LIVE_RUNE_ZONES) {
            return;
        }
        if (cast == null) {
            SpellCast mods = new SpellCast(1f,
                    Math.clamp(pkt.damageMult(), ARCANIST_SAME_SCHOOL_MIN_DAMAGE_MULTIPLIER, 1f), pkt.overloaded(), 0);
            // Compiled by the server, then bounded: it cannot see the caster's mana, runes or Resonance.
            cast = CombatRules.boundRuneCast(
                    RuneCast.of(pkt.castId(), new SpellPattern(pkt.runes()), mods, sp.serverStats().getIntelligence()));
            if (cast.plan().held()) hold.begin(cast, now);
        } else {
            hold.report(pkt.castId(), true, now);
        }
        RuneSpellRunner.cast(ctx.world(), em, cast, caster(sp, ctx), at, dir.normalize());
        NoiseBus.emitIn(ctx.world(), new Vector3d(sp.x(), sp.y(), sp.z()), sp.quieted(CAST_LOUDNESS));
    }

    public void handleHold(ServerPlayer sp, RuneHoldC2S pkt, ServerWorldContext ctx) {
        RuneCast letGo = sp.runeHold().report(pkt.castId(), pkt.holding(), SimClock.nanoTime());
        if (letGo != null && letGo.plan().first().form() == SpellStep.Form.STREAM && ctx.entityManager() != null
                && sp.isLiveInWorld()) {
            RuneSpellRunner.afterStream(ctx.world(), ctx.entityManager(), letGo, caster(sp, ctx));
        }
    }

    /** Whether {@code cast} is cast again and again while held: an area is put down once. */
    private static boolean repeats(RuneCast cast) {
        return cast.plan().first().held() && !cast.plan().first().heldArea();
    }

    private static RuneSpellRunner.Caster caster(ServerPlayer sp, ServerWorldContext ctx) {
        return new RuneSpellRunner.Caster(sp.playerId(), ServerEntityHandler.casterView(sp, ctx), sp.runeHold());
    }
}
