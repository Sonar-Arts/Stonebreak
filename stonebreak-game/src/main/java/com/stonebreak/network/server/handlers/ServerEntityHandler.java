package com.stonebreak.network.server.handlers;

import com.openmason.engine.replication.ReplicationPacket;
import com.openmason.engine.replication.ReplicationServer;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityAttributes;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.entities.RuneConeSweep;
import com.stonebreak.mobs.entities.ai.perception.Loudness;
import com.stonebreak.mobs.entities.ai.perception.NoiseBus;
import com.stonebreak.mobs.entities.status.StatusEffectBits;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.mobs.sheep.Sheep;
import com.stonebreak.network.EntityReplicationRegistry;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.player.KillCreditS2C;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.network.server.combat.CombatRules;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Replicates non-player entities (cows, chickens, drops) to clients through the engine's
 * {@link ReplicationServer}, and applies what players do to them. Assigns network ids, tells the
 * engine of spawns and despawns (driven by the EntityManager listener wired in the lifecycle
 * phase) and pushes every entity's state once a tick; what each type sends is
 * {@link EntityReplicationRegistry}.
 *
 * <p><b>Per-player interest:</b> each player only receives entities within their own view
 * distance (Chebyshev chunk radius — the same shape chunk streaming uses). An entity is spawned
 * on a client when it enters the player's interest and despawned when it leaves (with a small exit
 * hysteresis so a mob loitering on the boundary doesn't flap); updates go only to interested
 * players. This is what makes entities "despawn" for far-away players and appear per-player
 * instead of being globally revealed to whoever was online when they spawned.
 *
 * <p>The client-side shadow creation + interpolation lives in the client world view, not
 * here.
 */
public final class ServerEntityHandler {

    private static final ReplicationServer.Settings SETTINGS = new ReplicationServer.Settings(
            com.stonebreak.world.operations.WorldConfiguration.CHUNK_SIZE,
            2,       // leave at view+2 chunks (mirrors the chunk-forget radius), enter at the view distance itself
            40,      // ticks: an absolute pose at least every 2 s bounds drift from lost deltas
            10,      // ticks: and at most this long after a dropped move
            0.005f,  // blocks
            0.5f);   // degrees

    /** Tolerant shear-range gate — the client raycast owns the precise targeting. */
    private static final float MAX_SHEAR_RANGE_SQ = 8f * 8f;
    /** Per-player shear rate limit, to contain buggy/hostile EntityShearC2S spam. */
    private static final long SHEAR_RATE_LIMIT_NANOS = 500_000_000L;

    private final AtomicInteger nextNetworkId = new AtomicInteger(1);
    /** The replicated entities by network id. */
    private final Map<Integer, Entity> byNetworkId = new ConcurrentHashMap<>();
    /** The session each player id is served by now. */
    private final Map<Integer, ServerPlayer> sessions = new ConcurrentHashMap<>();
    /** Its calls come in sequences that must not mix: every use holds this object's monitor. */
    private final ReplicationServer replication = new ReplicationServer(EntityReplicationRegistry.SCHEMA, SETTINGS);

    /** Hands the engine's packets to the players' connections. */
    private final class Outbound implements ReplicationServer.Host {
        private final Set<Integer> reached = new HashSet<>();

        @Override
        public String spawnData(int networkId) {
            Entity e = byNetworkId.get(networkId);
            return e != null ? EntityReplicationRegistry.metadataFor(e) : "";
        }

        @Override
        public boolean send(int playerId, ReplicationPacket packet, boolean droppable) {
            ServerPlayer sp = sessions.get(playerId);
            reached.add(playerId);
            return sp == null || sp.send(packet, droppable);
        }
    }

    /** Reset, then snapshot existing entities so they're tracked + replicable. */
    public synchronized void onSessionStart(ServerWorldContext ctx) {
        nextNetworkId.set(1);
        clearTracking();
        EntityManager em = ctx.entityManager();
        if (em != null) {
            for (Entity e : em.getAllEntities()) {
                if (isReplicable(e)) {
                    track(e);
                }
            }
        }
    }

    public synchronized void onSessionEnd() {
        clearTracking();
    }

    private void clearTracking() {
        replication.clear();
        byNetworkId.clear();
        sessions.clear();
    }

    /** EntityManager listener hook: a new entity was added to the authoritative world. */
    public synchronized void onEntitySpawned(Entity e, ServerWorldContext ctx) {
        if (!isReplicable(e)) {
            return;
        }
        updateViewers(ctx);
        track(e);
        int sentTo = flush();
        // Drops are rare enough to trace individually — this line is the server half of the
        // drop-replication diagnosis (pairs with the client's "Drop shadow" line).
        if (e.getType() == EntityType.BLOCK_DROP || e.getType() == EntityType.ITEM_DROP) {
            System.out.printf("[SERVER-ENTITY] %s spawn netId=%d at (%.1f, %.1f, %.1f) sent to %d interested player(s)%n",
                e.getType(), e.getNetworkId(), e.getX(), e.getY(), e.getZ(), sentTo);
        }
    }

    /** EntityManager listener hook: an entity was removed from the authoritative world. */
    public synchronized void onEntityDespawned(Entity e, ServerWorldContext ctx) {
        if (e instanceof com.stonebreak.vehicles.Rideable r && r.isCaptor()) {
            e.setAlive(false); // out of the world (despawned, unloaded): it holds nobody any more
        }
        if (byNetworkId.remove(e.getNetworkId()) != null) {
            replication.untrack(e.getNetworkId());
            flush();
        }
    }

    /**
     * Fresh interest set for a (re)joining player (their client world starts empty), then
     * send what's already in range.
     */
    public synchronized void onPeerJoined(ServerPlayer sp, ServerWorldContext ctx) {
        updateViewer(sp, ctx);
        replication.resetViewer(sp.playerId());
        flush();
    }

    /**
     * EntityResyncC2S: the client's mirror diverged. Everything this player is interested in is
     * spawned again (shadows that are right stay as they are) and shadows of anything else go.
     */
    public synchronized void onPeerResync(ServerPlayer sp, ServerWorldContext ctx) {
        updateViewer(sp, ctx);
        replication.resendTo(sp.playerId());
        flush();
    }

    /** The authoritative entity with {@code networkId}, or null. */
    public Entity entity(int networkId) {
        return byNetworkId.get(networkId);
    }

    /** Drop a disconnected player's interest bookkeeping. */
    public synchronized void onPeerLeft(ServerPlayer sp) {
        sessions.remove(sp.playerId());
        replication.removeViewer(sp.playerId());
    }

    public synchronized void tick(ServerWorldContext ctx) {
        updateViewers(ctx);
        ReplicationServer.States states = replication.states();
        for (Entity e : byNetworkId.values()) {
            if (e.isAlive()) {
                EntityReplicationRegistry.writeState(e, states);
            }
        }
        replication.tick();
        flush();
    }

    private void track(Entity e) {
        if (e.getNetworkId() < 0) {
            e.setNetworkId(nextNetworkId.getAndIncrement());
        }
        Entity previous = byNetworkId.put(e.getNetworkId(), e);
        if (previous != null && previous != e) {
            replication.untrack(e.getNetworkId());
        }
        EntityReplicationRegistry.writeState(e, replication.states());
        replication.track();
    }

    private void updateViewers(ServerWorldContext ctx) {
        for (ServerPlayer sp : ctx.players()) {
            updateViewer(sp, ctx);
        }
    }

    /**
     * Where a player's interest is anchored: their last reported position, or the world spawn until
     * the first PlayerStateC2S lands (a just-joined player is standing at the spawn).
     */
    private void updateViewer(ServerPlayer sp, ServerWorldContext ctx) {
        boolean reported = sp.lastStateNs() != 0L;
        sessions.put(sp.playerId(), sp);
        replication.viewer(sp.playerId(), reported ? sp.x() : ctx.spawn().x, reported ? sp.z() : ctx.spawn().z,
                sp.handshakeDone() ? sp.viewDistanceChunks() : -1);
    }

    /** Sends everything due now; how many players that reached. */
    private int flush() {
        Outbound out = new Outbound();
        replication.flush(out);
        return out.reached.size();
    }

    private static boolean isReplicable(Entity e) {
        // The instanceof guard keeps player-shaped display entities off the entity channel;
        // the server-spawned illusion decoy (#341) is the one RemotePlayer subclass that rides it.
        return e != null && (!(e instanceof RemotePlayer) || e instanceof com.stonebreak.mobs.entities.IllusionDecoy)
                && e.getType().replicates();
    }

    /**
     * C2S: a player claims to have damaged entity {@code targetNetworkId}. Validates the
     * claim against the server's own state by its {@code HitKind} ({@link CombatRules}):
     * <ul>
     *   <li>MELEE — the target's box within reach of the player's server-known position,
     *       the swing cooldown, a cap from the server-known held weapon; always PLAYER damage.</li>
     *   <li>ABILITY — the player's class has an ability-hit profile with an unlocked ability,
     *       the profile's range, damage cap and hit budget; PLAYER or ARCANE damage.</li>
     * </ul>
     * Projectile hits are simulated here and never claimed. Then applies the damage on the
     * authoritative entity and answers the attacker with the applied result
     * ({@code KillCreditS2C}). Death flows through the normal listener chain (EntityManager
     * removal → replicated despawn + drops).
     */
    public void handleEntityDamage(ServerPlayer sp, EntityDamageC2S pkt, ServerWorldContext ctx) {
        Entity e = entity(pkt.targetNetworkId());
        if (e instanceof com.stonebreak.mobs.entities.LightOrb orb) {
            hitLightOrb(sp, orb, pkt);
            return;
        }
        if (!(e instanceof LivingEntity le) || !le.isAlive()) {
            return; // unknown id (despawn raced the hit) or already dead — drop silently
        }
        if (le instanceof RemotePlayer) {
            return; // decoys take no hits (#374); a hit on a player is a PlayerDamageC2S (#343)
        }
        if (!sp.isLiveInWorld()) {
            return; // no reported position to measure from, or dead
        }
        float amount = pkt.amount();
        if (!(amount > 0f) || !Float.isFinite(amount)) { // also rejects NaN
            return;
        }
        HitKind kind = HitKind.fromWire(pkt.hitKind());
        LivingEntity.DamageSource source = decodeSource(pkt.sourceOrdinal());
        long now = System.nanoTime();
        float cap;
        if (kind == HitKind.MELEE) {
            if (!CombatRules.withinMeleeReach(sp.x(), sp.y(), sp.z(), le.getBoundingBox())
                    || !sp.combat().tryMelee(now)) {
                return;
            }
            cap = CombatRules.maxMeleeDamage(sp.inventory().heldItemId(),
                    sp.serverStats().getSelectedClassId(), pkt.crit());
            source = LivingEntity.DamageSource.PLAYER;
        } else if (kind == HitKind.ABILITY) {
            CombatRules.AbilityHitProfile profile =
                    CombatRules.abilityProfile(sp.serverStats().getSelectedClassId());
            if (profile == null || !profile.unlockedFor(sp.serverStats())
                    || distanceSq(sp, le) > profile.maxRange() * profile.maxRange()
                    || !sp.combat().tryAbilityHit(profile, now)) {
                return;
            }
            cap = profile.maxDamage(pkt.crit());
            if (source != LivingEntity.DamageSource.ARCANE) {
                source = LivingEntity.DamageSource.PLAYER;
            }
        } else {
            return; // PROJECTILE (server-simulated, never claimed) or an unknown kind
        }
        amount = Math.min(amount, cap);
        DamageType type = decodeType(pkt.typeOrdinal(), source);

        // Never credit through the local-player path (on the server thread that would be
        // the HOST's player object regardless of attacker). Credit routes back to the
        // actual attacker via KillCreditS2C — uniform for host (Local channel) and remotes.
        // The weapon is what the server says this player holds, not a client claim — a client
        // naming a fresh id per swing would otherwise dodge every invulnerability window.
        int weaponId = kind == HitKind.MELEE ? sp.inventory().heldItemId() : LivingEntity.NO_WEAPON;
        float healthBefore = le.getHealth();
        boolean caughtUnaware = le.getAwareness() != null && le.getAwareness().caughtUnaware();
        sp.recordHit(pkt.targetNetworkId(), now);
        DamageRoll roll = new DamageRoll(amount, pkt.crit());
        le.damage(roll, source, type, weaponId, new Vector3d(sp.x(), sp.y(), sp.z()), false);
        float dealt = healthBefore - Math.max(0f, le.getHealth());
        if (dealt > 0f) {
            // The blow is heard (#321) — unless it killed a victim that never saw it coming: then
            // the only sound is the body falling (Loudness.STEALTH_KILL, posted by the death).
            if (le.isAlive() || !caughtUnaware) {
                NoiseBus.emitIn(le.getWorld(), le.getPosition(), sp.quieted(Loudness.MELEE_ATTACK));
            }
            sendKillCredit(sp, le, dealt, !le.isAlive(), source, kind, roll);
            if (kind == HitKind.MELEE) {
                ServerHealthHandler.applyLifesteal(sp, dealt);
            }
        }
    }

    /**
     * A melee blow at a Glint orb of light puts it out: within the player's reach of the server's orb, on the swing
     * cooldown, and never the player's own orb (the caster cannot snuff their own light by a stray swing).
     */
    private static void hitLightOrb(ServerPlayer sp, com.stonebreak.mobs.entities.LightOrb orb, EntityDamageC2S pkt) {
        if (!orb.isAlive() || orb.isShattered() || !sp.isLiveInWorld()
                || HitKind.fromWire(pkt.hitKind()) != HitKind.MELEE
                || orb.getOwnerPlayerId() == sp.playerId()
                || !CombatRules.withinMeleeReach(sp.x(), sp.y(), sp.z(), orb.getBoundingBox())
                || !sp.combat().tryMelee(System.nanoTime())) {
            return;
        }
        orb.shatter();
        NoiseBus.emitIn(orb.getWorld(), orb.getPosition(), sp.quieted(Loudness.MELEE_ATTACK));
    }

    /**
     * C2S: one of the player's abilities put a status effect on a replicated entity (#339).
     * Applied to the REAL entity — where it ticks, expires and acts on the AI — only when
     * the effect may come from a client at all, the player's class may apply it, the target
     * is within the effect's range of the player's server-known position, and the player's
     * status budget allows; duration and magnitude are clamped to the effect's legal maximum.
     * The result replicates to every interested client with the entity's status field.
     */
    public void handleEntityStatusEffect(ServerPlayer sp,
                                         com.stonebreak.network.packet.entity.EntityStatusEffectC2S pkt) {
        Entity e = entity(pkt.targetNetworkId());
        if (!(e instanceof LivingEntity le) || !le.isAlive() || !sp.isLiveInWorld()
                || le instanceof RemotePlayer) { // no PvP effects either (#374)
            return;
        }
        StatusEffectType type = StatusEffectBits.fromWireId(pkt.effectId());
        CombatRules.StatusIntentRule rule = CombatRules.statusRule(type);
        if (rule == null || !rule.allowsClass(sp.serverStats().getSelectedClassId())) {
            return;
        }
        float duration = pkt.duration();
        float magnitude = pkt.magnitude();
        if (!(duration > 0f) || !Float.isFinite(duration) || !Float.isFinite(magnitude)) {
            return;
        }
        if (distanceSq(sp, le) > rule.maxRange() * rule.maxRange()
                || !sp.combat().tryStatusIntent(System.nanoTime())) {
            return;
        }
        le.applyStatusEffect(type, Math.min(duration, rule.maxDuration()),
                clamp(magnitude, 0f, rule.maxMagnitude()));
    }

    private static float distanceSq(ServerPlayer sp, Entity e) {
        Vector3d p = e.getPosition();
        double dx = p.x - sp.x();
        double dy = p.y - sp.y();
        double dz = p.z - sp.z();
        return (float) Math.min(Float.MAX_VALUE, dx * dx + dy * dy + dz * dz);
    }

    /**
     * An ability's knockback on an entity this player just hit (EntityKnockbackC2S). Only right
     * after an accepted hit from them on that target — knockback never lands on its own — with
     * the forces clamped to the strongest ability's.
     */
    public void handleEntityKnockback(ServerPlayer sp, com.stonebreak.network.packet.entity.EntityKnockbackC2S pkt) {
        Entity e = entity(pkt.targetNetworkId());
        if (!(e instanceof LivingEntity le) || !le.isAlive()) {
            return;
        }
        if (!sp.hitRecently(pkt.targetNetworkId(), System.nanoTime(), KNOCKBACK_AFTER_HIT_NANOS)) {
            return;
        }
        float dx = pkt.dirX();
        float dz = pkt.dirZ();
        float len = (float) Math.sqrt(dx * dx + dz * dz);
        if (!(len > 1e-4f) || !Float.isFinite(pkt.horizontal()) || !Float.isFinite(pkt.vertical())) {
            return;
        }
        float horizontal = Math.max(0f, Math.min(MAX_KNOCKBACK_HORIZONTAL, pkt.horizontal()));
        float vertical = Math.max(0f, Math.min(MAX_KNOCKBACK_VERTICAL, pkt.vertical()));
        le.applyKnockback(new Vector3f(dx / len, 0f, dz / len), horizontal, vertical);
    }

    /** A knockback intent must follow this player's accepted hit on the target within this window. */
    private static final long KNOCKBACK_AFTER_HIT_NANOS = 500_000_000L;
    /** Strongest ability knockback (Rampage T3); a client asking for more is clamped. */
    private static final float MAX_KNOCKBACK_HORIZONTAL =
            com.stonebreak.player.PlayerConstants.RAMPAGE_KNOCKBACK_HORIZONTAL;
    private static final float MAX_KNOCKBACK_VERTICAL =
            com.stonebreak.player.PlayerConstants.RAMPAGE_KNOCKBACK_VERTICAL;

    /**
     * Authoritative shear application. Validates species/range, the held item (derived
     * by the server from the player's selected hotbar slot and inventory replica) and a
     * per-player rate limit, then shears
     * the real sheep; the variant change replicates to interested players via
     * the entity replication on the next tick.
     *
     * <p>Every rejection echoes the sheep's real variant back to the requesting player:
     * the client predicted a sheared swap before sending, and the echo rolls that back so
     * an edge-of-reach shear while moving can't render a sheared sheep forever. See
     * {@code SheepShearing.tryShear}.
     */
    public void handleEntityShear(ServerPlayer sp, com.stonebreak.network.packet.entity.EntityShearC2S pkt,
                                  ServerWorldContext ctx) {
        Entity e = entity(pkt.targetNetworkId());
        if (!(e instanceof Sheep sheep) || !sheep.isAlive()) {
            return; // unknown id (despawn raced the click) — the despawn shadow removal corrects the client
        }
        long now = System.nanoTime();
        if (now - sp.lastShearNanos() < SHEAR_RATE_LIMIT_NANOS) {
            // Echo the real variant even here: tryShear short-circuits on isSheared(), so
            // the client never retries a throttled click — without the echo a predicted
            // swap on a throttled second sheep would render sheared forever.
            echoVariant(sp, pkt.targetNetworkId());
            return; // rate-limited
        }
        sp.markShearRequest(now);
        // Server-side shears requirement: the held item is derived from the server's own
        // inventory replica via HotbarSelectC2S (issue #334) — it cannot be forged.
        if (sp.inventory().heldItemId() != com.stonebreak.items.ItemType.SHEARS.getId()) {
            echoVariant(sp, pkt.targetNetworkId());
            return;
        }
        Vector3d p = e.getPosition();
        float dx = (float) (p.x - sp.x());
        float dy = (float) (p.y - sp.y());
        float dz = (float) (p.z - sp.z());
        if (dx * dx + dy * dy + dz * dz > MAX_SHEAR_RANGE_SQ) {
            // Range gate measures against the last reported position — an edge-of-reach
            // shear while moving lands here. Echo the real variant so the client reverts
            // its predicted swap instead of rendering a sheared sheep forever.
            echoVariant(sp, pkt.targetNetworkId());
            return;
        }
        if (sheep.isSheared()) {
            echoVariant(sp, pkt.targetNetworkId()); // idempotent echo
            return;
        }
        sheep.shear();
    }

    /** Tells {@code sp} how entity {@code networkId} really looks: undoes a shearing it predicted. */
    synchronized void echoVariant(ServerPlayer sp, int networkId) {
        if (entity(networkId) instanceof LivingEntity) {
            replication.resendField(sp.playerId(), networkId, EntityReplicationRegistry.VARIANT);
            flush();
        }
    }

    /**
     * Server-side kill credit from an OWNED hit or projectile (see {@code ProjectileDamage}):
     * grants the victim's XP reward to the player's SERVER-owned progression (issue #334 —
     * level/xp can only come from server-granted kills) and forwards the stat credit to
     * the client. The packet's {@code xpReward} is display-only; the client mirror is
     * corrected by the ProgressS2C echo on level-up.
     *
     * <p>Every way a player hurts a mob ends here, so this is also where the mob learns who it was
     * ({@link LivingEntity#onHurtByPlayer}).
     */
    public void sendKillCredit(ServerPlayer sp, LivingEntity victim, float dealt, boolean killed,
                               LivingEntity.DamageSource source, HitKind kind, DamageRoll roll) {
        // Carries the target's network id, source and kind: the attacker's damage number,
        // hurt sound, Rage/lifesteal (melee) and Quarry (arrows) run off this result (#371/#374).
        KillCreditS2C credit = KillCreditS2C.forHit(victim, dealt, killed, source, kind, roll);
        if (credit.xpReward() > 0) {
            sp.serverStats().addXp(credit.xpReward());
            sp.sendProgression();
        }
        sp.send(credit, false);
        if (sp.isMobTargetable() && !sp.spectator() && sp.gameMode() != CREATIVE) {
            victim.onHurtByPlayer(sp.playerId());
        }
    }

    /** {@link ServerPlayer#gameMode()} of a creative player. */
    private static final int CREATIVE = 1;

    /** Spawn position must be near the claiming player (zones cast at range get more slack). */
    private static final float MAX_PROJECTILE_SPAWN_DIST_SQ = 8f * 8f;
    private static final float MAX_ZONE_SPAWN_DIST_SQ = 32f * 32f;
    /** Per-kind clamps on client-supplied sim params (hostile-client containment). */
    private static final float MAX_PARAM_DAMAGE = 100f;
    /**
     * Sanity bound on how far one cantrip bolt may claim to fly (spell slots are compiled by the server: RuneCastC2S).
     * Its damage is held to the cantrip formula ({@link CombatRules#maxCantripDamage}).
     */
    private static final float MAX_RUNE_RANGE = 32f;

    /** A rune spawn's element (param 0, a RuneType ordinal), or null when it is not an element. */
    private static com.stonebreak.player.combat.magic.runes.RuneType runeElement(float[] params) {
        if (params.length == 0) return null;
        com.stonebreak.player.combat.magic.runes.RuneType t =
            com.stonebreak.player.combat.magic.runes.RuneType.byOrdinal((int) params[0]);
        return t != null && t.isElement() ? t : null;
    }
    private static final float MAX_ARROW_SPEED = 60f;

    /**
     * C2S: a player launches a projectile / places an ability entity. Validates and spawns
     * the AUTHORITATIVE entity on the server EntityManager — the entity-add listener
     * replicates it to everyone (originator included; there is no client-local spawn).
     */
    public void handleProjectileSpawn(ServerPlayer sp, com.stonebreak.network.packet.entity.ProjectileSpawnC2S pkt,
                                      ServerWorldContext ctx) {
        EntityManager em = ctx.entityManager();
        if (em == null) {
            return;
        }
        if (!Double.isFinite(pkt.x()) || !Double.isFinite(pkt.y()) || !Double.isFinite(pkt.z())
            || !Float.isFinite(pkt.vx()) || !Float.isFinite(pkt.vy()) || !Float.isFinite(pkt.vz())) {
            return;
        }
        for (float p : pkt.params()) {
            if (!Float.isFinite(p)) {
                return;
            }
        }
        // The client already took an arrow out of its mirror: every refusal of an arrow
        // syncs the sender so the mirror gets it back.
        boolean arrow = pkt.kind() == com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_ARROW;
        CombatRules.ProjectileRule rule = CombatRules.projectileRule(pkt.kind());
        if (rule == null || !sp.isLiveInWorld()) {
            // Unknown kind, or no reported position yet (never skip the position check) / dead.
            refuseSpawn(sp, arrow);
            return;
        }
        double dx = pkt.x() - sp.x();
        double dy = pkt.y() - sp.y();
        double dz = pkt.z() - sp.z();
        double distSq = dx * dx + dy * dy + dz * dz;
        boolean zoneKind = pkt.kind() == com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_CALTROP;
        if (distSq > (zoneKind ? MAX_ZONE_SPAWN_DIST_SQ : MAX_PROJECTILE_SPAWN_DIST_SQ)) {
            refuseSpawn(sp, arrow);
            return;
        }
        // Held item / class + unlocked ability, live cap per owner, then the spawn budget
        // (mirrors the client cooldown) — #339.
        if (!rule.allows(sp.inventory().heldItemId(), sp.serverStats())
                || (rule.liveType() != null && countOwned(em, sp.playerId(), rule.liveType()) >= rule.maxLive())
                || !sp.combat().tryProjectile(pkt.kind(), rule, System.nanoTime())) {
            refuseSpawn(sp, arrow);
            return;
        }
        Vector3d pos = new Vector3d(pkt.x(), pkt.y(), pkt.z());
        Vector3f v = new Vector3f(pkt.vx(), pkt.vy(), pkt.vz());
        float[] params = pkt.params();
        Entity spawned = switch (pkt.kind()) {
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_ARROW -> {
                if (v.lengthSquared() < 1e-6f) {
                    yield null;
                }
                // An arrow costs one ARROW from the server-owned inventory (issue #334);
                // a refusal spawns nothing and syncs the sender.
                if (!sp.inventory().debit(com.stonebreak.items.ItemType.ARROW.getId(), 1)) {
                    sp.send(sp.inventorySync(), false);
                    yield null;
                }
                if (v.length() > MAX_ARROW_SPEED) {
                    v.normalize(MAX_ARROW_SPEED);
                }
                yield em.spawnArrow(pos, v);
            }
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_FIRE_BOLT -> {
                if (v.lengthSquared() < 1e-6f) {
                    yield null;
                }
                yield em.spawnFireBolt(pos, v.normalize());
            }
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_RUNE_BOLT -> {
                com.stonebreak.player.combat.magic.runes.RuneType element = runeElement(params);
                if (v.lengthSquared() < 1e-6f || params.length < 3 || element == null) {
                    yield null;
                }
                yield em.spawnRuneBolt(pos, v.normalize(), com.stonebreak.player.combat.magic.runes.RuneEffect.bolt(
                    element, clamp(params[1], 0f, CombatRules.maxCantripDamage(element)),
                    clamp(params[2], 0f, MAX_RUNE_RANGE), intModifier(sp)));
            }
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_RUNE_CONE -> {
                // Strikes at once; spawns nothing (so no credit routing below: the sweep credits the caster itself).
                com.stonebreak.player.combat.magic.runes.RuneCone cone = params.length < 2 ? null
                    : com.stonebreak.player.combat.magic.runes.RuneCone.of(
                        com.stonebreak.player.combat.magic.runes.RuneType.byOrdinal((int) params[1]));
                // Only a cantrip's cone (Ember, Splash), at most the cantrip's sweep: the stream
                // cones of spell slots come compiled by the server through RuneCastC2S.
                float maxSweep = CombatRules.maxConeSweepDamage(cone);
                if (maxSweep > 0f && v.lengthSquared() > 1e-6f) {
                    RuneConeSweep.sweep(ctx.world(), em, sp.playerId(), cone, pos,
                        v.normalize(), clamp(params[0], 0f, maxSweep), intModifier(sp));
                    NoiseBus.emitIn(ctx.world(), new Vector3d(sp.x(), sp.y(), sp.z()),
                        sp.quieted(launchLoudness(pkt.kind())));
                }
                yield null;
            }
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_LIGHT_ORB -> {
                // One orb per caster: a recast while it shines refreshes it (nothing new is spawned).
                com.stonebreak.mobs.entities.LightOrb shining = em.lightOrbOf(sp.playerId());
                if (shining != null) {
                    shining.refresh();
                    yield null;
                }
                yield em.spawnLightOrb(pos, casterView(sp, ctx));
            }
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_CALTROP -> {
                if (params.length < 1) {
                    yield null;
                }
                yield em.spawnCaltropCluster(pos,
                    clamp(params[0], 1f, com.stonebreak.player.PlayerConstants.CALTROP_DURATION));
            }
            default -> null;
        };
        if (spawned != null) {
            // Route hit/kill credit for this projectile back to the launching player.
            spawned.setOwnerPlayerId(sp.playerId());
            NoiseBus.emitIn(ctx.world(), new Vector3d(sp.x(), sp.y(), sp.z()), sp.quieted(launchLoudness(pkt.kind())));
        }
    }

    /**
     * What a player's orb of light and held rune areas follow on the server: the player's reported eye and look, while
     * the player is still this world's (not left, not dead).
     */
    static com.stonebreak.mobs.entities.LightOrb.Anchor casterView(ServerPlayer sp, ServerWorldContext ctx) {
        return (eye, look) -> {
            if (ctx.player(sp.playerId()) != sp || sp.isDead()) {
                return false;
            }
            eye.set(sp.x(), sp.y() + com.stonebreak.player.PlayerCharacter.get().eyeHeight(), sp.z());
            look.set(com.stonebreak.mobs.entities.runes.LightOrbFollow.look(sp.yaw(), sp.pitch()));
            return true;
        };
    }

    /**
     * How loud loosing each projectile is at the shooter (#321). Spells vary; caltrops are
     * scattered without a sound, so they never give a Rogue away.
     */
    private static float launchLoudness(byte kind) {
        return switch (kind) {
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_ARROW -> Loudness.RANGED_ATTACK;
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_FIRE_BOLT -> 6f;
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_RUNE_BOLT -> 5f;
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_RUNE_CONE -> 6f;
            case com.stonebreak.network.packet.entity.ProjectileSpawnC2S.KIND_LIGHT_ORB -> 3f;
            default -> 0f; // caltrops, and any kind without a voice yet
        };
    }

    /** What the caster's INT adds to a cantrip's roll, from the server's own stats. */
    private static int intModifier(ServerPlayer sp) {
        return EntityAttributes.getModifier(sp.serverStats().getIntelligence());
    }

    private static void refuseSpawn(ServerPlayer sp, boolean arrow) {
        if (arrow) {
            sp.send(sp.inventorySync(), false);
        }
    }

    /** Live entities of {@code type} launched by {@code playerId} — queued spawns included (a caltrop fan lands in one tick). */
    static int countOwned(EntityManager em, int playerId, EntityType type) {
        int n = 0;
        for (Entity e : em.getAllEntitiesIncludingPending()) {
            if (e.getType() == type && e.getOwnerPlayerId() == playerId && e.isAlive()) {
                n++;
            }
        }
        return n;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Damage type from the wire; out of range falls back to the source's default type. */
    private static DamageType decodeType(byte ordinal, LivingEntity.DamageSource source) {
        DamageType[] values = DamageType.values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : source.defaultDamageType();
    }

    private static LivingEntity.DamageSource decodeSource(byte ordinal) {
        LivingEntity.DamageSource[] values = LivingEntity.DamageSource.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return LivingEntity.DamageSource.UNKNOWN;
        }
        LivingEntity.DamageSource source = values[ordinal];
        return switch (source) { // allow-list of client-originated sources
            case PLAYER, ARROW, FIRE, ARCANE -> source; // ARCANE keeps its type (#339)
            default -> LivingEntity.DamageSource.UNKNOWN;
        };
    }
}
