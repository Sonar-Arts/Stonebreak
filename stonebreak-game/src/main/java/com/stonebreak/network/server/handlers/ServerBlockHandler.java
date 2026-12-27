package com.stonebreak.network.server.handlers;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.ToolMiningRules;
import com.stonebreak.mobs.entities.ai.perception.Loudness;
import com.stonebreak.mobs.entities.ai.perception.NoiseBus;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.MultiBlockChangeS2C;
import com.stonebreak.network.packet.world.SoundEventS2C;
import com.stonebreak.network.server.ServerInventory;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerSounds;
import com.stonebreak.network.server.ServerWorldContext;
import com.openmason.engine.format.sound.SoundData;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Authoritative block-edit handler — successor of the old {@code BlockSynchronizer} HOST
 * path. Validates inbound client edits (world bounds, known block id, reach distance from
 * the sender's cached position), applies accepted edits to the authoritative world via the
 * <b>non-broadcasting</b> {@code setBlockAt(..., false)} path, spawns drops for breaks, and
 * batches outgoing changes per tick into {@link BlockChangeS2C} / {@link MultiBlockChangeS2C}.
 *
 * <p>Drops spawned for a break enter the world's {@code EntityManager}; their network
 * broadcast is handled by {@link ServerEntityHandler} via the entity-add listener — there is
 * no separate drop broadcast here.
 */
public final class ServerBlockHandler {

    /** Feet to the block's centre; {@link ServerVehicleHandler} places boats within it too. */
    static final float MAX_REACH = 8.0f;
    private static final float MAX_REACH_SQ = MAX_REACH * MAX_REACH;
    /** Between mining "hit" sounds for other players — {@code BlockBreaker}'s own cadence. */
    static final long MINING_HIT_INTERVAL_NS = 250_000_000L;

    private final ServerChunkHandler chunkHandler;

    /** Outbound edits buffered this tick, grouped by section key {@code (sx, sy, sz)}.
     *  Insertion-ordered so wire order matches edit order. */
    private final Map<SectionKey, SectionBatch> pendingByTick = new LinkedHashMap<>();

    /** Ticks an accepted edit may wait for its server cube to load before being reverted (the stream
     *  generates/loads around the player's center; a cube under generation can take a few seconds). */
    static final int RETRY_TTL_TICKS = 100; // 5 s at 20 Hz

    /** 64-bit coordinates of a 16³ section (block coordinates {@code >> 4}); never a packed key. */
    private record SectionKey(long sx, long sy, long sz) {}

    /** Validated edits whose target chunk wasn't loaded server-side yet: the chunk load has
     *  been kicked off and the edit retries each tick until it applies or its TTL expires
     *  (then the originator gets a corrective revert). Without this, an edit racing the
     *  server's chunk load was silently dropped while the originator kept it locally —
     *  a permanent one-block divergence. */
    private final java.util.ArrayDeque<PendingEdit> retryQueue = new java.util.ArrayDeque<>();

    private static final class PendingEdit {
        final ServerPlayer sp;
        final BlockChangeC2S change;
        /** What the placement took when it was validated — refunded exactly on expiry. */
        final PlacementDebit debit;
        /** When the edit arrived — a break waiting for its chunk is timed from this (#333). */
        final long receivedNs;
        /** The break timing already passed (a deferred break that then met an unloaded chunk). */
        final boolean timed;
        int ticksLeft = RETRY_TTL_TICKS;
        PendingEdit(ServerPlayer sp, BlockChangeC2S change, PlacementDebit debit, long receivedNs,
                    boolean timed) {
            this.sp = sp;
            this.change = change;
            this.debit = debit;
            this.receivedNs = receivedNs;
            this.timed = timed;
        }
    }

    /**
     * Slack a break finish may arrive before the server's own clock says the block broke
     * (issue #333): frame quantisation and network jitter between the start and the finish.
     * A finish earlier than this waits instead of being refused.
     */
    static final long BREAK_TOLERANCE_NS = 100_000_000L;
    /** Breaks one player may have waiting at once; more early finishes than this are refused. */
    static final int MAX_DEFERRED_BREAKS = 4;

    /** A break whose finish arrived before the block would really have broken: it applies at
     *  {@code dueNs}, exactly as if it had arrived then. */
    private record DeferredBreak(ServerPlayer sp, BlockChangeC2S change, long dueNs) {}

    /** Breaks waiting for their due time, in arrival order. */
    private final java.util.ArrayDeque<DeferredBreak> deferredBreaks = new java.util.ArrayDeque<>();

    /** How {@link #timeBreak} decided. */
    private enum BreakTiming { GO, WAIT, REFUSE }

    /** Snow-layer changes buffered this tick, per section — flushed as {@code BlockMetaS2C}. */
    private final Map<SectionKey, SectionBatch> pendingSnowByTick = new LinkedHashMap<>();

    /** Water flow-level changes buffered this tick, per section — flushed as
     *  {@code BlockMetaS2C} (KIND_WATER_LEVEL) AFTER the block batches, so a cell's
     *  same-tick WATER block change lands before its level meta. */
    private final Map<SectionKey, SectionBatch> pendingWaterByTick = new LinkedHashMap<>();

    /** Cells whose block state must be echoed behind this tick's block batches, so a state
     *  packet can never overtake — and be wiped by — its own block change (a client's
     *  {@code Chunk.setBlock} drops the cell's state on a type change). The state is read
     *  from the world at flush time: a later same-tick change wins, a broken block sends
     *  nothing. Insertion-ordered; a cell queued twice is echoed once. */
    private final java.util.Set<com.openmason.engine.util.BlockPos> pendingStateEchoes =
            new java.util.LinkedHashSet<>();

    public ServerBlockHandler(ServerChunkHandler chunkHandler) {
        this.chunkHandler = chunkHandler;
    }

    public void onSessionEnd() {
        pendingByTick.clear();
        pendingSnowByTick.clear();
        pendingWaterByTick.clear();
        pendingStateEchoes.clear();
        retryQueue.clear();
        deferredBreaks.clear();
    }

    // ─── Inbound (client edit) ───────────────────────────────────────────────────

    public void handleBlockChange(ServerPlayer sp, BlockChangeC2S c, ServerWorldContext ctx) {
        handleBlockChange(sp, c, ctx, System.nanoTime());
    }

    /** As {@link #handleBlockChange(ServerPlayer, BlockChangeC2S, ServerWorldContext)}, with
     *  the time the packet arrived ({@code Envelope.receivedNanos}) for break timing. */
    public void handleBlockChange(ServerPlayer sp, BlockChangeC2S c, ServerWorldContext ctx, long receivedNs) {
        World world = ctx.world();
        if (world == null) {
            return;
        }
        if (!validateClientEdit(sp, c)) {
            sendRevert(sp, c.x(), c.y(), c.z(), ctx);
            return;
        }
        HalfEdit halfEdit = HalfEdit.parse(c.placementState());
        if (halfEdit != null) {
            handleHalfEdit(sp, c, halfEdit, world, ctx, receivedNs);
            return;
        }
        BlockType incoming = BlockType.getById(c.blockTypeId() & 0xFFFF);
        // The server's OWN cell decides what was there (issues #333, #370): drops, container
        // cleanup and the scoop all read it. An unloaded chunk reads AIR here, which never
        // conflicts; such an edit waits in the retry queue and is checked again once loaded.
        BlockType serverPrev = world.getBlockAt(c.x(), c.y(), c.z());
        boolean loaded = chunkLoaded(world, c.x(), c.y(), c.z());
        if (loaded && conflictsWithServerCell(world, c, incoming, serverPrev)) {
            // Someone else changed the cell first: nothing is taken, the placer sees the real
            // block, and the sync undoes whatever their mirror spent on the edit.
            sendRevert(sp, c.x(), c.y(), c.z(), ctx);
            syncInventory(sp);
            return;
        }
        if (loaded) {
            BreakTiming timing = timeBreak(sp, c, incoming, serverPrev, receivedNs, ctx);
            if (timing == BreakTiming.REFUSE) {
                sendRevert(sp, c.x(), c.y(), c.z(), ctx);
                return;
            }
            if (timing == BreakTiming.WAIT) {
                return; // applies when due (tick → drainDeferredBreaks)
            }
        }
        // Placement debits the server-owned inventory (issue #334): a non-air edit always
        // costs one of that block, exactly as the client's BlockPlacer predicts — the client
        // has no free-placement mode, so an exemption here would leave the replica holding
        // items the client already spent, and the next sync would hand them back. A refusal
        // reverts the optimistic client edit — no world mutation. The debit records exactly
        // what it took, so a later refusal or retry expiry refunds that and nothing else.
        PlacementDebit debit = PlacementDebit.NONE;
        if (incoming != null && incoming != BlockType.AIR) {
            debit = debitForPlacement(sp, incoming, ctx);
            if (debit == null) {
                syncInventory(sp);
                sendRevert(sp, c.x(), c.y(), c.z(), ctx);
                return;
            }
        }
        boolean scoop = isScoop(world, c, incoming, serverPrev); // pre-apply snapshot
        String prevState = world.getBlockStateAt(c.x(), c.y(), c.z()); // the apply clears it
        boolean applied = applyToWorld(world, c.x(), c.y(), c.z(), c.blockTypeId());
        if (!applied) {
            // Server cube not loaded yet (the reach check bounds this to a near-player cube, so it's a
            // load race, not garbage): the stream loads/generates around the player's center. Retry for a
            // bounded window; expiry reverts the originator instead of silently diverging. A cube wholly in
            // KNOWN AIR never loads (the stream never wants all-air cubes): applyToWorld created it already.
            retryQueue.add(new PendingEdit(sp, c, debit, receivedNs, loaded));
            return;
        }
        completeEdit(sp, c, incoming, serverPrev, prevState, scoop, debit, world, ctx);
    }

    /**
     * An edit of one half of a cell ({@link HalfEdit}): a slab or wall put beside another, or one of two different
     * ones broken. Judged, timed, paid for and answered like every other edit; it stands apart only
     * because the block it is about need not be the cell's block. It needs the cell to hold exactly what the client
     * saw. A cell the server has not loaded is refused rather than retried: the client can only have aimed
     * at a block it was sent.
     */
    private void handleHalfEdit(ServerPlayer sp, BlockChangeC2S c, HalfEdit edit, World world,
                                ServerWorldContext ctx, long receivedNs) {
        if (!holds(world, c, edit.before())) {
            sendRevert(sp, c.x(), c.y(), c.z(), ctx);
            syncInventory(sp);
            return;
        }
        PlacementDebit debit = PlacementDebit.NONE;
        if (edit.isPlacement()) {
            debit = takeOne(sp, edit.block().getId());
            if (debit == null) {
                syncInventory(sp);
                sendRevert(sp, c.x(), c.y(), c.z(), ctx);
                return;
            }
        } else {
            BreakTiming timing = timeBreak(sp, c, BlockType.AIR, edit.block(), receivedNs, ctx);
            if (timing == BreakTiming.REFUSE) {
                sendRevert(sp, c.x(), c.y(), c.z(), ctx);
                return;
            }
            if (timing == BreakTiming.WAIT) {
                return; // applies when due (tick → drainDeferredBreaks)
            }
        }
        applyHalfEdit(sp, c, edit, debit, world, ctx);
    }

    /** Writes a half edit whose cell was just checked, and everything that follows from it. */
    private void applyHalfEdit(ServerPlayer sp, BlockChangeC2S c, HalfEdit edit, PlacementDebit debit, World world,
                               ServerWorldContext ctx) {
        if (!edit.after().write(world, c.x(), c.y(), c.z())) {
            sendRevert(sp, c.x(), c.y(), c.z(), ctx);
            refund(sp, debit, ctx);
            return;
        }
        BlockType placed = edit.isPlacement() ? edit.block() : BlockType.AIR;
        BlockType broken = edit.isPlacement() ? BlockType.AIR : edit.block();
        if (!edit.isPlacement()) {
            com.stonebreak.util.DropUtil.handleBlockBroken(world,
                    new org.joml.Vector3d(c.x() + 0.5, c.y() + 0.5, c.z() + 0.5), broken, null,
                    com.stonebreak.items.ItemType.getById(sp.inventory().heldItemId()), 0,
                    new org.joml.Vector3d(sp.x(), sp.y(), sp.z()));
            // Half a block no longer holds the torches the whole one did.
            com.stonebreak.blocks.torch.TorchBlock.popUnsupported(world, c.x(), c.y(), c.z(), true);
        }
        queueOutgoing(c.x(), c.y(), c.z(), (short) edit.after().block().getId());
        queueStateEcho(c.x(), c.y(), c.z());
        emitEditNoise(sp, world, c, placed, broken);
        SoundEventS2C sound = editSound(c.x(), c.y(), c.z(), placed, broken);
        if (sound != null) {
            ServerSounds.sendNear(ctx, sound, sp); // the editor's client played it already
        }
    }

    private static boolean holds(World world, BlockChangeC2S c, HalfCell halves) {
        return chunkLoaded(world, c.x(), c.y(), c.z()) && halves.equals(HalfCell.at(world, c.x(), c.y(), c.z()));
    }

    /**
     * {@link #conflictsWithServerCell(BlockChangeC2S, BlockType, BlockType)}, and a break of a whole cell that
     * holds two different slabs or walls: the client saw one alone, and must not take the other with it. A water plant
     * or wheat set where it cannot grow is refused the same way.
     */
    private static boolean conflictsWithServerCell(World world, BlockChangeC2S c, BlockType incoming,
                                                   BlockType serverPrev) {
        if (conflictsWithServerCell(c, incoming, serverPrev)) {
            return true;
        }
        if (incoming.growsInWater()
                && !com.stonebreak.blocks.waterplants.WaterPlants.canPlantAt(world, incoming, c.x(), c.y(), c.z())) {
            return true; // no longer (or never) a place it grows: refused before anything is taken
        }
        if (incoming == BlockType.WHEAT_CROP
                && !com.stonebreak.blocks.farming.Farmland.canPlantAt(world, c.x(), c.y(), c.z())) {
            return true; // likewise
        }
        HalfCell halves = incoming == BlockType.AIR ? HalfCell.at(world, c.x(), c.y(), c.z()) : null;
        return halves != null && !halves.breaksWhole();
    }

    /**
     * Whether a client edit was made against a cell the server no longer holds as the client
     * saw it (issue #370) — the second of two players editing one block inside a round trip.
     * <ul>
     *   <li>A placement needs a cell the client's own placer accepts: air or water
     *       ({@code BlockPlacer}). Anything else is another player's fresh block, which the
     *       placement would otherwise overwrite (destroying it and its container contents).</li>
     *   <li>A break needs the block the client says it broke. A cell that is already air is
     *       not a conflict — the break is a no-op that drops nothing (a double break, or leaves
     *       the server already decayed). A client prev of air is "unknown" and not checked.</li>
     * </ul>
     */
    static boolean conflictsWithServerCell(BlockChangeC2S c, BlockType incoming, BlockType serverPrev) {
        if (incoming != null && incoming != BlockType.AIR) {
            return serverPrev != BlockType.AIR && serverPrev != BlockType.WATER;
        }
        BlockType clientPrev = BlockType.getById(c.prevBlockTypeId() & 0xFFFF);
        if (clientPrev == null || clientPrev == BlockType.AIR || serverPrev == BlockType.AIR) {
            return false;
        }
        return clientPrev != serverPrev;
    }

    /**
     * C2S: mining started on a block (issue #333) — the first half of a break, timed against
     * the finish ({@link #timeBreak}). Out-of-reach starts, and starts from a player that has
     * not reported a position yet, are ignored: their finish then has no start and is refused.
     */
    public void handleBreakStart(ServerPlayer sp, com.stonebreak.network.packet.world.BlockBreakStartC2S s,
                                 long receivedNs) {
        if (!WorldConfiguration.inBounds(s.y()) || !inReach(sp, s.x(), s.y(), s.z())) {
            return;
        }
        sp.startBreak(s.x(), s.y(), s.z(), receivedNs);
    }

    /**
     * Server-side break timing (issue #333): a break of a block that takes time to mine needs a
     * {@code BlockBreakStartC2S} for that cell, and the finish must arrive no earlier than the
     * block's break time ({@link ToolMiningRules#breakSeconds} with the held tool the server
     * knows) after it, less {@link #BREAK_TOLERANCE_NS}. An earlier finish is not refused — it
     * WAITs until the block would really have broken, as a vanilla server does — so jitter
     * never reverts an honest break, and a fast client gains nothing: breaks are sequential
     * ({@link ServerPlayer#startBreak}) and at most {@link #MAX_DEFERRED_BREAKS} may wait.
     *
     * <p>Not timed: placements, fluids (scoops, the air half of a pour), a cell that is already
     * air (a no-op break), blocks that break instantly, and creative players on a server with
     * cheats on ({@link #breakTimingExempt}). An unbreakable block is refused.
     */
    private BreakTiming timeBreak(ServerPlayer sp, BlockChangeC2S c, BlockType incoming, BlockType serverPrev,
                                  long receivedNs, ServerWorldContext ctx) {
        if (incoming != BlockType.AIR || serverPrev == BlockType.AIR || serverPrev == BlockType.WATER
                || breakTimingExempt(sp, ctx)) {
            return BreakTiming.GO;
        }
        if (!serverPrev.isBreakable()) {
            return BreakTiming.REFUSE;
        }
        ServerInventory inv = sp.inventory();
        float seconds = ToolMiningRules.breakSeconds(
                inv.slot(inv.selectedHotbarSlot()), serverPrev);
        if (Float.isNaN(seconds) || Float.isInfinite(seconds)) {
            return BreakTiming.REFUSE;
        }
        if (seconds <= 0f) {
            return BreakTiming.GO;
        }
        if (!sp.isBreaking(c.x(), c.y(), c.z())) {
            return BreakTiming.REFUSE; // no start for this cell: the client never mined it
        }
        long dueNs = sp.breakStartNs() + (long) (seconds * 1_000_000_000d) - BREAK_TOLERANCE_NS;
        if (receivedNs >= dueNs) {
            sp.finishBreak(receivedNs);
            return BreakTiming.GO;
        }
        if (deferredBreaksOf(sp) >= MAX_DEFERRED_BREAKS) {
            sp.finishBreak(dueNs);
            return BreakTiming.REFUSE;
        }
        deferredBreaks.add(new DeferredBreak(sp, c, dueNs));
        sp.finishBreak(dueNs);
        return BreakTiming.WAIT;
    }

    private int deferredBreaksOf(ServerPlayer sp) {
        int n = 0;
        for (DeferredBreak d : deferredBreaks) {
            if (d.sp() == sp) {
                n++;
            }
        }
        return n;
    }

    /**
     * Applies the breaks whose time has come, as if their finish arrived now: the cell is
     * checked again (someone may have changed it while it waited), and a chunk that unloaded
     * meanwhile sends the edit through the retry queue. A player who left drops theirs.
     */
    private void drainDeferredBreaks(ServerWorldContext ctx, long nowNs) {
        if (deferredBreaks.isEmpty()) {
            return;
        }
        World world = ctx.world();
        if (world == null) {
            deferredBreaks.clear();
            return;
        }
        java.util.Collection<ServerPlayer> online = ctx.players();
        int n = deferredBreaks.size();
        for (int i = 0; i < n; i++) {
            DeferredBreak d = deferredBreaks.poll();
            if (d == null) {
                break;
            }
            if (!online.contains(d.sp())) {
                continue;
            }
            if (d.dueNs() > nowNs) {
                deferredBreaks.add(d);
                continue;
            }
            BlockChangeC2S c = d.change();
            HalfEdit halfEdit = HalfEdit.parse(c.placementState());
            if (halfEdit != null) {
                if (holds(world, c, halfEdit.before())) {
                    applyHalfEdit(d.sp(), c, halfEdit, PlacementDebit.NONE, world, ctx);
                } else {
                    sendRevert(d.sp(), c.x(), c.y(), c.z(), ctx);
                }
                continue;
            }
            BlockType serverPrev = world.getBlockAt(c.x(), c.y(), c.z());
            if (!chunkLoaded(world, c.x(), c.y(), c.z())) {
                retryQueue.add(new PendingEdit(d.sp(), c, PlacementDebit.NONE, d.dueNs(), true));
            } else if (conflictsWithServerCell(world, c, BlockType.AIR, serverPrev)) {
                sendRevert(d.sp(), c.x(), c.y(), c.z(), ctx);
            } else {
                String prevState = world.getBlockStateAt(c.x(), c.y(), c.z()); // the apply clears it
                if (applyToWorld(world, c.x(), c.y(), c.z(), c.blockTypeId())) {
                    completeEdit(d.sp(), c, BlockType.AIR, serverPrev, prevState, false, PlacementDebit.NONE,
                            world, ctx);
                }
            }
        }
    }

    /**
     * Whether {@code (x, y, z)} is within reach of the player's last reported position. A player
     * that has not reported one yet reaches nothing (issue #333): its edits would otherwise be
     * accepted at any coordinate, and start chunk generation anywhere through the retry queue.
     */
    private static boolean inReach(ServerPlayer sp, int x, int y, int z) {
        if (sp.lastStateNs() == 0L) {
            return false;
        }
        double dx = (x + 0.5) - sp.x();
        double dy = (y + 0.5) - sp.y();
        double dz = (z + 0.5) - sp.z();
        return dx * dx + dy * dy + dz * dz <= MAX_REACH_SQ;
    }

    /**
     * Takes {@code added} SNOW for a layer increase. A client adds one layer per intent and
     * spends it like a placement, so one layer goes through the placement debit and its
     * depletion auto-switch (issue #422); a larger jump debits plainly.
     */
    private static boolean debitSnow(ServerPlayer sp, int added) {
        return added == 1
                ? sp.inventory().debitOneWithAutoSwitch(BlockType.SNOW.getId()) != null
                : sp.inventory().debit(BlockType.SNOW.getId(), added);
    }

    /**
     * Breaks go untimed only when the SERVER's cheats flag is on AND this player's accepted game
     * mode is creative — the client's own cheats state is never trusted (issue #334). Placement
     * has no such exemption: the client's BlockPlacer always spends the block.
     */
    private static boolean breakTimingExempt(ServerPlayer sp, ServerWorldContext ctx) {
        com.stonebreak.network.server.ServerLevel level = ctx.serverLevel();
        return level != null && level.cheatsEnabled() && sp.gameMode() == 1;
    }

    /** Whether the server holds the cube of {@code (x, y, z)} — an unloaded cell reads AIR. */
    private static boolean chunkLoaded(World world, int x, int y, int z) {
        return world.isLoaded(x, y, z);
    }

    /**
     * Everything that follows a successful world apply — shared by the direct path and the
     * chunk-load retry path, so a retried edit gets the same effects (issue #334). {@code prev}
     * is the server's own pre-apply cell and {@code prevState} that cell's block state.
     */
    private void completeEdit(ServerPlayer sp, BlockChangeC2S c, BlockType incoming, BlockType prev,
                              String prevState, boolean scoop, PlacementDebit debit, World world,
                              ServerWorldContext ctx) {
        if (!applyAccepted(sp, c, incoming, prev, prevState, debit, world, ctx)) {
            return; // refused placement (torch/bush): reverted and refunded, so nothing was heard
        }
        emitEditNoise(sp, world, c, incoming, prev);
        SoundEventS2C sound = editSound(c.x(), c.y(), c.z(), incoming, prev);
        if (sound != null) {
            ServerSounds.sendNear(ctx, sound, sp); // the editor's client played it already
        }
        int sel = sp.inventory().selectedHotbarSlot();
        if (scoop) {
            // Bucket scoop (mirrors BlockPlacer.handleEmptyBucket): removing a water SOURCE
            // with a non-water bucket selected fills exactly one of them server-side.
            if (isBucket(sp.inventory().slot(sel), false)
                    && !convertOneBucket(sp, sel, ItemType.BUCKET_STATE_WATER, ctx)) {
                syncInventory(sp); // nowhere to put the filled bucket — the client's copy is wrong
            }
        } else if (incoming == BlockType.AIR
                && (c.prevBlockTypeId() & 0xFFFF) == BlockType.WATER.getId()
                && isBucket(sp.inventory().slot(sel), false)) {
            // The client scooped water the server no longer holds as a source (it flowed
            // away inside the round trip): its mirror filled a bucket the server did not.
            syncInventory(sp);
        }
    }

    /**
     * Breaking a block is loud and placing one less so (#321); scooping or pouring water is quiet.
     * The editor's Stealth skill softens either.
     */
    private static void emitEditNoise(ServerPlayer sp, World world, BlockChangeC2S c, BlockType incoming,
                                      BlockType prev) {
        float loudness;
        if (incoming == null || incoming == BlockType.AIR) {
            loudness = prev == BlockType.AIR || prev == BlockType.WATER ? 0f : Loudness.BREAK_BLOCK;
        } else {
            loudness = incoming == BlockType.WATER ? 0f : Loudness.PLACE_BLOCK;
        }
        NoiseBus.emitIn(world, new org.joml.Vector3d(c.x() + 0.5, c.y() + 0.5, c.z() + 0.5), sp.quieted(loudness));
    }

    /**
     * The sound an accepted edit makes, as the editor's own client played it when it predicted
     * the edit (issue #344): a break plays the broken block's {@code break} ({@code BlockBreaker}),
     * a placement the placed block's {@code place} ({@code BlockPlacer}). Water makes none — a
     * scoop, a pour and the air half of a flow reset are silent there too. Null when silent.
     *
     * @param prev the server's own pre-apply cell
     */
    static SoundEventS2C editSound(int x, int y, int z, BlockType incoming, BlockType prev) {
        BlockType subject;
        String event;
        if (incoming == BlockType.AIR) {
            subject = prev;
            event = SoundData.EVENT_BREAK;
        } else {
            subject = incoming;
            event = SoundData.EVENT_PLACE;
        }
        if (subject == null || subject == BlockType.AIR || subject == BlockType.WATER) {
            return null;
        }
        return SoundEventS2C.block(subject.getId(), event, x + 0.5f, y + 0.5f, z + 0.5f);
    }

    /**
     * Mining "hit" sounds for the players near a miner (issue #344), at {@code BlockBreaker}'s
     * cadence: from the break start until the finish lands, the target changes, or the miner's
     * client stops reporting {@code MINING} (it let go or looked away). The miner's own client
     * plays them itself.
     */
    private static void emitMiningHits(ServerWorldContext ctx, long nowNs) {
        World world = ctx.world();
        if (world == null) {
            return;
        }
        for (ServerPlayer sp : ctx.players()) {
            com.openmason.engine.util.BlockPos target = sp.breakTarget();
            if (target == null || !sp.isMining() || nowNs < sp.miningHitDueNs()
                    || !inReach(sp, target.x(), target.y(), target.z())) {
                continue;
            }
            BlockType block = world.getBlockAt(target.x(), target.y(), target.z());
            if (!makesMiningHits(block)) {
                continue;
            }
            sp.setMiningHitDueNs(nowNs + MINING_HIT_INTERVAL_NS);
            ServerSounds.sendNear(ctx, SoundEventS2C.block(block.getId(), SoundData.EVENT_HIT,
                    target.x() + 0.5f, target.y() + 0.5f, target.z() + 0.5f), sp);
        }
    }

    /** The blocks {@code BlockBreaker} plays hits on: breakable, and not broken on the press. */
    static boolean makesMiningHits(BlockType block) {
        return block != null && block != BlockType.AIR && block.isBreakable() && block.getHardness() > 0f;
    }

    /**
     * Whether an edit is a bucket scoop: AIR over a water SOURCE (flowing water is never
     * scooped — BlockPlacer.handleEmptyBucket refuses it, and a bucket poured into flowing
     * water arrives as AIR then WATER, whose AIR half must not fill the pouring bucket).
     * Gated on the SERVER's pre-apply snapshot — clientPrev is trusted only for drop
     * selection, so a modified client cannot mint water by claiming prev=WATER at any
     * reach-valid cell; a legit scoop raced by server-side flow simply re-scoops (#334).
     */
    private static boolean isScoop(World world, BlockChangeC2S c, BlockType incoming, BlockType serverPrev) {
        if (incoming != BlockType.AIR || serverPrev != BlockType.WATER) {
            return false;
        }
        int value = world.getWaterValueAt(c.x(), c.y(), c.z());
        return value >= 0 && com.stonebreak.world.chunk.ChunkWaterLayer.level(value)
                == com.stonebreak.world.chunk.ChunkWaterLayer.SOURCE;
    }

    /**
     * Exactly what a placement debit took from the server inventory (issue #334): one item
     * of {@code itemId} carrying {@code state}, or — {@code bucketPoured} — one water bucket
     * emptied. A later refusal or retry expiry refunds this record, never the placed block's
     * id, and nothing for a break.
     */
    private record PlacementDebit(int itemId, String state, boolean bucketPoured) {
        static final PlacementDebit NONE = new PlacementDebit(0, null, false);
    }

    /**
     * The placement debit for one block (issue #334), or null when the player does not hold
     * what the placement costs (nothing taken). Most blocks debit their own id, but the torch
     * ITEM places the torch BLOCK (ids differ — a stack may hold either: crafted torches carry
     * the item id, picked-up ones the block id), a blueberry plants the bush, and water poured from a selected water bucket
     * empties exactly one bucket (mirrors {@code BlockPlacer.handleWaterBucket}).
     */
    private static PlacementDebit debitForPlacement(ServerPlayer sp, BlockType incoming,
                                                    ServerWorldContext ctx) {
        if (incoming == BlockType.WATER) {
            // The client pours from the bucket whenever a water bucket is selected; otherwise
            // water is held as plain WATER blocks (starting items).
            int sel = sp.inventory().selectedHotbarSlot();
            if (isBucket(sp.inventory().slot(sel), true)) {
                return convertOneBucket(sp, sel, ItemType.BUCKET_STATE_EMPTY, ctx)
                        ? new PlacementDebit(ItemType.WOODEN_BUCKET.getId(), null, true) : null;
            }
            return takeOne(sp, incoming.getId());
        }
        if (incoming == BlockType.TORCH_PLACED) {
            return takeItemOrBlock(sp, com.stonebreak.blocks.torch.TorchBlock.item(), incoming);
        }
        if (incoming == BlockType.BLUEBERRY_BUSH) {
            // A blueberry plants the bush; a held bush block places itself.
            return takeItemOrBlock(sp, ItemType.BLUEBERRY, incoming);
        }
        if (incoming == BlockType.WHEAT_CROP) {
            return takeItemOrBlock(sp, ItemType.WHEAT_SEEDS, incoming); // likewise wheat and its seeds
        }
        return takeOne(sp, incoming.getId());
    }

    /**
     * Debit for a block that an ITEM with a different id also places (torch, blueberry, wheat seeds): a stack
     * may hold either id. Whichever id the selected slot holds goes first — the stack the
     * client's placer spent (and auto-switches); the other id only when that one is not held.
     */
    private static PlacementDebit takeItemOrBlock(ServerPlayer sp, ItemType item, BlockType block) {
        int blockId = block.getId();
        int itemId = item != null ? item.getId() : blockId;
        int first = sp.inventory().heldItemId() == blockId ? blockId : itemId;
        int second = first == blockId ? itemId : blockId;
        PlacementDebit taken = takeOne(sp, first);
        return taken != null || second == first ? taken : takeOne(sp, second);
    }

    /**
     * Removes one {@code itemId} (the selected slot first, with the client's depletion
     * auto-switch — issue #422) and records the state of the unit taken; null when none is held.
     */
    private static PlacementDebit takeOne(ServerPlayer sp, int itemId) {
        // The held (selected) stack first, like the client's Inventory.removeItem.
        ItemStack taken = sp.inventory().debitOneWithAutoSwitch(itemId);
        return taken == null ? null : new PlacementDebit(itemId, taken.getState(), false);
    }

    /** Gives back exactly what {@code debit} took, then syncs the player (issue #334). */
    private static void refund(ServerPlayer sp, PlacementDebit debit, ServerWorldContext ctx) {
        if (debit == null || debit == PlacementDebit.NONE) {
            return;
        }
        if (debit.bucketPoured()) {
            // Refill one emptied bucket — the selected slot first, where the pour emptied it.
            // If the player no longer holds any empty bucket there is nothing to refill;
            // granting a fresh water bucket would mint one.
            int slot = findBucketSlot(sp, false);
            if (slot >= 0) {
                convertOneBucket(sp, slot, ItemType.BUCKET_STATE_WATER, ctx);
            }
        } else {
            giveOrDrop(sp, ctx, debit.itemId(), debit.state());
        }
        syncInventory(sp);
    }

    /** True for a wooden bucket stack holding water ({@code water}) or not (any other state). */
    private static boolean isBucket(ItemStack s, boolean water) {
        ItemType bucket = ItemType.WOODEN_BUCKET;
        return bucket != null && s != null && !s.isEmpty() && s.getBlockTypeId() == bucket.getId()
                && ItemType.BUCKET_STATE_WATER.equals(s.getState()) == water;
    }

    /** The selected slot if it holds a matching bucket, else the first slot that does; -1 if none. */
    private static int findBucketSlot(ServerPlayer sp, boolean water) {
        int sel = sp.inventory().selectedHotbarSlot();
        if (isBucket(sp.inventory().slot(sel), water)) {
            return sel;
        }
        for (int i = 0; i < com.stonebreak.network.server.ServerInventory.TOTAL_SLOTS; i++) {
            if (isBucket(sp.inventory().slot(i), water)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Converts ONE bucket in {@code slot} to {@code toState}, with the client's stack rule
     * ({@code BlockPlacer.handleWaterBucket}/{@code handleEmptyBucket}): a lone bucket is
     * replaced in place; from a larger stack one leaves and the converted bucket is added
     * (stacking first, then an empty slot), dropping beside the player when it fits nowhere.
     * Never loses or mints a bucket: when the converted one can neither be stored nor dropped
     * the stack is restored and false returned. The caller has checked the slot holds a bucket.
     * An honest client refuses the use up front when its mirror has no room
     * ({@code BucketStacks.canConvertHeld}, #354), so the drop only covers a replica that
     * filled up while the intent was in flight.
     */
    private static boolean convertOneBucket(ServerPlayer sp, int slot, String toState,
                                            ServerWorldContext ctx) {
        ItemType bucket = ItemType.WOODEN_BUCKET;
        ItemStack s = sp.inventory().slot(slot);
        if (bucket == null || s.isEmpty() || s.getBlockTypeId() != bucket.getId()) {
            return false;
        }
        if (s.getCount() == 1) {
            // Replaced in place: a decrement-then-add would land the new bucket in this very
            // (now empty) slot whenever every slot before it is occupied.
            sp.inventory().setSlot(slot, new ItemStack(bucket, 1, toState));
            return true;
        }
        s.decrementCount(1);
        if (sp.inventory().add(bucket.getId(), 1, toState) == 1) {
            return true;
        }
        if (!canDrop(sp, ctx)) {
            s.incrementCount(1);
            return false;
        }
        ServerPlayerHandler.spawnTossDrop(sp, ctx, bucket.getId(), 1, toState);
        return true;
    }

    /**
     * Adds one item back — onto the selected stack when it is the same kind, so a refused
     * placement lands where the placer's hand is (issue #422) — dropping it beside the player
     * when the inventory is full.
     */
    private static void giveOrDrop(ServerPlayer sp, ServerWorldContext ctx, int itemId, String state) {
        if (sp.inventory().addToSelectedFirst(itemId, state) == 0) {
            ServerPlayerHandler.spawnTossDrop(sp, ctx, itemId, 1, state);
        }
    }

    /** The guard {@link ServerPlayerHandler#spawnTossDrop} applies before spawning. */
    private static boolean canDrop(ServerPlayer sp, ServerWorldContext ctx) {
        return ctx.world() != null && ctx.entityManager() != null && sp.lastStateNs() != 0L;
    }

    private static void syncInventory(ServerPlayer sp) {
        sp.send(sp.inventorySync(), false);
    }

    /**
     * Post-apply effects of an accepted edit: break drops/cleanup, broadcast. The edit and
     * every side effect reach clients as per-block packets (block batches, state echoes,
     * snow/water meta), so the chunk version is NOT bumped — a bump would re-stream the whole
     * chunk to every viewer, and the stale snapshot would briefly undo the editor's newer
     * predictions (issue #362). Only the audit hash is dropped. Returns false when the edit was
     * refused here after all (an invalid torch or bush placement: cell restored, placer reverted
     * and refunded).
     */
    private boolean applyAccepted(ServerPlayer sp, BlockChangeC2S c, BlockType incoming, BlockType prev,
                                   String prevState, PlacementDebit debit, World world, ServerWorldContext ctx) {
        // A container leaving its cell — broken, or replaced by any other block — drops its
        // contents and leaves its registry, so nothing keeps ticking or broadcasting on a cell
        // that no longer holds it (issue #370). {@code prev} is the server's own cell.
        if (prev != incoming) {
            if (prev == BlockType.FURNACE && world.getFurnaceRegistry() != null) {
                // The SERVER world's registry (per-world) — drops contents authoritatively.
                world.getFurnaceRegistry().onBlockBroken(world, c.x(), c.y(), c.z());
            }
            if (prev == BlockType.CHEST) {
                world.getChestRegistry().onBlockBroken(world, c.x(), c.y(), c.z(),
                        new org.joml.Vector3d(sp.x(), sp.y(), sp.z()));
            }
            if (prev == BlockType.MEAT_RACK) {
                // The food on its hooks drops with it.
                world.getMeatRackRegistry().onBlockBroken(world, c.x(), c.y(), c.z(),
                        new org.joml.Vector3d(sp.x(), sp.y(), sp.z()));
            }
            if (prev == BlockType.CAMPFIRE) {
                // Spills what was cooking; a goblin camp anchored here disbands.
                world.getCampfireRegistry().onBlockBroken(world, c.x(), c.y(), c.z());
            }
            if (prev == BlockType.WORKBENCH) {
                // Issue #307: the grid's items drop with the table, never vanish.
                world.getWorkbenchRegistry().onBlockBroken(world, c.x(), c.y(), c.z(),
                        new org.joml.Vector3d(sp.x(), sp.y(), sp.z()));
            }
        }
        // Break (non-air → air): spawn drops authoritatively. A cell the server already held as
        // air drops nothing — a second player's break of the same block, or leaves that decayed
        // first (issue #370). The EntityManager listener broadcasts the resulting drop entities
        // (see ServerEntityHandler).
        if (prev != null && prev != BlockType.AIR && incoming == BlockType.AIR) {
            org.joml.Vector3d dropPos = new org.joml.Vector3d(c.x() + 0.5, c.y() + 0.5, c.z() + 0.5);
            // The breaker's last-reported held item selects per-tool drop overrides
            // (SBO `drops.byTool`). Block ids and item ids never collide, so a held
            // block simply resolves to no tool.
            // The breaker's held item comes from the server's replica (issue #334) — the client
            // cannot forge a tool id to unlock per-tool drop overrides.
            com.stonebreak.items.ItemType tool = com.stonebreak.items.ItemType.getById(sp.inventory().heldItemId());
            // Issue #225: the breaker's position biases which adjacent passable cell the
            // drops spawn into (nearest to the player) and the direction they spit out.
            // The pre-break state lets state-gated blocks decide (a blueberry bush drops only
            // when ripe).
            com.stonebreak.util.DropUtil.handleBlockBroken(world, dropPos, prev, prevState, tool, 0,
                    new org.joml.Vector3d(sp.x(), sp.y(), sp.z()));
        }
        // Furnace placement: register the authoritative state (Unlit, empty). The client's
        // own BlockPlacer only touched ITS display registry.
        if (incoming == BlockType.FURNACE && world.getFurnaceRegistry() != null) {
            world.getFurnaceRegistry().onBlockPlaced(world, c.x(), c.y(), c.z(), incoming);
        }
        // Crafting-table placement: a fresh, empty grid — echoed so every client's display
        // registry drops whatever a table previously broken at this cell held.
        if (incoming == BlockType.WORKBENCH) {
            world.getWorkbenchRegistry().onBlockPlaced(world, c.x(), c.y(), c.z());
        }
        if (incoming == BlockType.CHEST) {
            world.getChestRegistry().onBlockPlaced(world, c.x(), c.y(), c.z());
        }
        if (incoming == BlockType.CAMPFIRE) {
            world.getCampfireRegistry().onBlockPlaced(world, c.x(), c.y(), c.z());
        }
        if (incoming == BlockType.MEAT_RACK) {
            world.getMeatRackRegistry().onBlockPlaced(world, c.x(), c.y(), c.z());
        }
        // Door placement: initialize the authoritative state (closed, panel on the placer's
        // edge) and echo it so every client — the placer included — agrees on the facing.
        // The echo is QUEUED, not broadcast immediately: block changes flush in per-tick
        // batches, and a state packet overtaking its block change would be wiped when the
        // late-arriving block apply clears the cell's state entry.
        if (incoming == BlockType.OAK_DOOR) {
            // The placer's proposed facing (any edge is legitimate — it is where they stood);
            // a door is always placed closed. No proposal: derive it from their position.
            com.stonebreak.blocks.door.DoorState placed = c.hasPlacementState()
                    && com.stonebreak.blocks.door.DoorState.isDoorState(c.placementState())
                    ? new com.stonebreak.blocks.door.DoorState(com.stonebreak.blocks.door.DoorState.CLOSED,
                            com.stonebreak.blocks.door.DoorState.parse(c.placementState()).facing())
                    : com.stonebreak.blocks.door.DoorState.placed(sp.x(), sp.z(), c.x(), c.z());
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed.toStateString());
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Spiked-wall placement: the lean is authoritative like a stair's facing. The placer's
        // proposal (any of the four is legitimate); none: away from them along their yaw.
        if (incoming == BlockType.PALISADE) {
            String placed = (c.hasPlacementState()
                    && com.stonebreak.blocks.palisade.PalisadeState.isPalisadeState(c.placementState())
                    ? com.stonebreak.blocks.palisade.PalisadeState.parse(c.placementState())
                    : new com.stonebreak.blocks.palisade.PalisadeState(
                            com.openmason.engine.model.Facing.fromCameraYaw(sp.yaw()))).toStateString();
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed);
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Generic facing (SBO gameProperties.facing - stairs, chests): the block meta's facing is
        // authoritative - it turns the mesh every client draws and the model box / step profile every
        // body collides with. The placer's proposal
        // (any of the four is legitimate); none: toward them along their yaw. Written through
        // World.setBlockFacing, whose block-meta listener echoes it on the queued path (after the block
        // batches, so the echo never overtakes the block it belongs to).
        if (incoming != null && prev != incoming && com.stonebreak.blocks.SboFacing.enabled(incoming)) {
            com.openmason.engine.model.Facing proposed = c.hasPlacementState()
                    ? com.stonebreak.blocks.BlockMeta.facing(c.placementState()) : null;
            world.setBlockFacing(c.x(), c.y(), c.z(), proposed != null
                    ? proposed : com.stonebreak.blocks.SboFacing.placedFacing(incoming, sp.yaw()));
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Slab placement: which half of the cell it goes in is the placer's aim, proposed like a facing.
        if (incoming != null && incoming.isSlab() && prev != incoming && HalfCell.UPPER_ONLY.equals(c.placementState())) {
            world.setBlockStateAt(c.x(), c.y(), c.z(), HalfCell.UPPER_ONLY);
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Leaf placement: a leaf the player placed never decays. Only this server world
        // runs decay and the marker draws nothing, so there's no echo. Worldgen and
        // sapling growth never come through here, so their leaves stay natural.
        if (incoming != null && incoming.isLeaves() && prev != incoming) {
            world.setBlockStateAt(c.x(), c.y(), c.z(), com.stonebreak.blocks.leaves.LeafState.PLACED);
        }
        // Torch placement: Ground/Side + facing depend on which FACE the placer
        // clicked, which only the client knows — it proposes the state in the
        // packet and the server validates it against its own world (the support
        // must be able to hold a torch — canHoldTorch, full-cube solids; foliage
        // and the door's swinging panel are ruled out — issue #247; the underside
        // of a block is never accepted).
        // Rejected proposals revert the cell for the placer and refund the torch the
        // placement debited (issue #334).
        if (com.stonebreak.blocks.torch.TorchBlock.isTorch(incoming)) {
            // Never into water: the client's BlockPlacer refuses that, and a torch the sim
            // then washes out would drop a free torch item.
            com.stonebreak.blocks.torch.TorchState placed = c.hasPlacementState() && prev != BlockType.WATER
                    ? com.stonebreak.blocks.torch.TorchBlock.validatePlacement(
                            world, c.x(), c.y(), c.z(), c.placementState())
                    : null;
            if (placed == null) {
                // Restore the server's own cell (water may have been there — writing AIR
                // left the server dry while every other client still showed the water),
                // and queue it like any edit so every view converges.
                BlockType restore = prev == null ? BlockType.AIR : prev;
                world.setBlockAt(c.x(), c.y(), c.z(), restore, false);
                queueOutgoing(c.x(), c.y(), c.z(), (short) restore.getId());
                sendRevert(sp, c.x(), c.y(), c.z(), ctx);
                refund(sp, debit, ctx);
                return false; // refused: no edit noise or sound
            }
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed.toStateString());
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Blueberry bush placement: only on top of grass, never into water (mirrors the client's
        // BlockPlacer/BlockPlacementValidator). A refusal restores the cell, reverts the placer
        // and refunds the berry, like a refused torch. An accepted bush is already a Sprout: the
        // World.setBlockAt funnel started it there, and the growth system echoes that stage.
        if (incoming == BlockType.BLUEBERRY_BUSH && (prev == BlockType.WATER
                || !com.stonebreak.blocks.blueberrybush.BlueberryBushPlanting.canPlantOn(
                        world.getBlockAt(c.x(), c.y() - 1, c.z())))) {
            BlockType restore = prev == null ? BlockType.AIR : prev;
            world.setBlockAt(c.x(), c.y(), c.z(), restore, false);
            queueOutgoing(c.x(), c.y(), c.z(), (short) restore.getId());
            sendRevert(sp, c.x(), c.y(), c.z(), ctx);
            refund(sp, debit, ctx);
            return false; // refused: no edit noise or sound
        }
        // Stalagmite placement: hanging and facing come from the client's proposal (only it knows
        // which face was clicked); a missing or unreadable one stands upright facing the placer's
        // yaw. A placed stalagmite is always size 1 — it grows with water, never by proposal.
        if (incoming == BlockType.LIMESTONE_STALAGMITE) {
            com.stonebreak.blocks.stalagmite.StalagmiteState placed = c.hasPlacementState()
                    && c.placementState().startsWith(com.stonebreak.blocks.stalagmite.StalagmiteState.STATE_PREFIX)
                    ? com.stonebreak.blocks.stalagmite.StalagmiteState.parse(c.placementState()).withSize(1)
                    : new com.stonebreak.blocks.stalagmite.StalagmiteState(1, false,
                            com.openmason.engine.model.Facing.fromCameraYaw(sp.yaw()));
            world.setBlockStateAt(c.x(), c.y(), c.z(), placed.toStateString());
            queueStateEcho(c.x(), c.y(), c.z());
        }
        // Torches held up by the block that just changed pop off with it (a break, or
        // any edit leaving a non-solid cell) — issue #247. The World.setBlockAt funnel
        // already swept this cell when the edit applied (applyToWorld precedes this), so
        // this is a no-op here; kept as a safety net for any caller that reaches
        // applyAccepted without a funnel apply. findUnsupported self-gates on solid cells
        // and popUnsupported reports each popped AIR through the replication sink so
        // remote clients observe the pop through the same per-section batches as sim edits.
        com.stonebreak.blocks.torch.TorchBlock.popUnsupported(world, c.x(), c.y(), c.z());
        // Stalagmites span up to three cells. Breaking any of them — or the floor under one —
        // clears the rest of the formation here; clients learn of it through the queued block
        // broadcast. Only the cell the player broke drops (one size-1 stalagmite, via the drop
        // above); a stalagmite knocked off its floor drops its own.
        if (incoming == null || !incoming.isSolid()) {
            com.stonebreak.blocks.stalagmite.Stalagmite.BreakResult fell =
                    com.stonebreak.blocks.stalagmite.Stalagmite.breakAt(
                            com.stonebreak.blocks.stalagmite.Stalagmite.of(world), c.x(), c.y(), c.z(),
                            prev == BlockType.LIMESTONE_STALAGMITE);
            for (org.joml.Vector3i a : fell.fallenAnchors()) {
                com.stonebreak.util.DropUtil.handleBlockBroken(world,
                        new org.joml.Vector3d(a.x + 0.5, a.y + 0.5, a.z + 0.5), BlockType.LIMESTONE_STALAGMITE);
            }
            for (org.joml.Vector3i r : fell.removed()) {
                queueOutgoing(r.x, r.y, r.z, (short) BlockType.AIR.getId());
            }
        }
        // Snow layer bookkeeping derived from the block change (the SnowLayerC2S intent only
        // covers layer increments on an EXISTING snow block): a placed SNOW block starts at
        // 1 layer; a broken one drops its tracking. The manager's mutation listener then
        // dirties the chunk and queues the BlockMetaS2C broadcast.
        if (world.getSnowLayerManager() != null) {
            if (incoming == BlockType.SNOW) {
                world.getSnowLayerManager().setSnowLayers(c.x(), c.y(), c.z(), 1);
            } else if (prev == BlockType.SNOW && incoming == BlockType.AIR) {
                world.getSnowLayerManager().removeSnowLayers(c.x(), c.y(), c.z());
            }
        }
        // Water placement: send the cell's level. A bucket poured into flowing water arrives
        // as AIR then WATER, which the section batch coalesces to one WATER change; a client
        // whose cell is already WATER applies that as a no-op and would keep the old flow
        // level. The meta flushes after the block batches, so it also lands correctly where
        // the client cell was not water.
        if (incoming == BlockType.WATER) {
            int water = world.getWaterValueAt(c.x(), c.y(), c.z());
            if (water >= 0) {
                onServerWaterChange(c.x(), c.y(), c.z(), water);
            }
        }
        // A broken water plant left its water behind; every other cell now holds what the edit asked for.
        queueOutgoing(c.x(), c.y(), c.z(), prev.growsInWater() && incoming == BlockType.AIR
                ? (short) BlockType.WATER.getId() : c.blockTypeId());
        return true;
    }

    /**
     * C2S: a player claims a snow-layer change at a position (the increment-on-existing-snow
     * case that carries no block change). Validates like a block edit, then applies to the
     * authoritative SnowLayerManager — its mutation listener dirties the chunk for save and
     * feeds {@link #onServerSnowChange} for the broadcast (echoed to the originator too, so
     * an over-optimistic client self-corrects).
     */
    public void handleSnowLayer(ServerPlayer sp, com.stonebreak.network.packet.world.SnowLayerC2S s,
                                ServerWorldContext ctx) {
        World world = ctx.world();
        if (world == null || world.getSnowLayerManager() == null) {
            return;
        }
        int layers = s.layers();
        if (layers < 0 || layers > 8 || !WorldConfiguration.inBounds(s.y())) {
            return;
        }
        if (!inReach(sp, s.x(), s.y(), s.z())) {
            sendSnowRevert(sp, s.x(), s.y(), s.z(), world); // undo the client's prediction (#363)
            syncInventory(sp); // ...and the SNOW its mirror spent on it
            return;
        }
        if (layers == 0) {
            world.getSnowLayerManager().removeSnowLayers(s.x(), s.y(), s.z());
        } else if (world.getBlockAt(s.x(), s.y(), s.z()) != BlockType.SNOW) {
            // The cell is not snow here: the client's predicted layer (and its collision height)
            // would otherwise stay until the chunk re-streams (#363). The block itself is left
            // to its own BlockChange flow (a placement may still be waiting on a retry).
            sendSnowRevert(sp, s.x(), s.y(), s.z(), world);
            syncInventory(sp);
        } else {
            // Raising the layer count consumes one SNOW block PER LAYER added from the
            // server-owned inventory (issue #334) — breaking the cell drops one SNOW per
            // layer (DropUtil), so anything cheaper would duplicate snow. A refusal syncs
            // and mutates nothing.
            int current = world.getSnowLayerManager().getSnowLayers(s.x(), s.y(), s.z());
            int added = layers - current;
            if (added <= 0) {
                // Another player raised this cell first (issue #370): the layer the client
                // predicted is already there and took nothing from the server replica.
                sendSnowRevert(sp, s.x(), s.y(), s.z(), world);
                syncInventory(sp);
                return;
            }
            if (!debitSnow(sp, added)) {
                syncInventory(sp);
                // Re-assert the cell's actual layer count so an over-optimistic client reverts.
                sendSnowRevert(sp, s.x(), s.y(), s.z(), world);
                return;
            }
            world.getSnowLayerManager().setSnowLayers(s.x(), s.y(), s.z(), layers);
            // A layer added is a placement ({@code BlockPlacer} plays SNOW's place sound).
            ServerSounds.sendNear(ctx, SoundEventS2C.block(BlockType.SNOW.getId(), SoundData.EVENT_PLACE,
                    s.x() + 0.5f, s.y() + 0.5f, s.z() + 0.5f), sp);
        }
    }

    /**
     * C2S: the player right-clicked a toggleable block (door). Validates (reach, target is
     * a door on the server world), flips the authoritative door state, and echoes the
     * result to ALL clients — originator included — as {@link com.stonebreak.network.packet.world.BlockStateS2C}.
     * Clients play the new state's animation clip when they observe the flip.
     */
    /** What using a bed does (the server's sleep rules); null = beds do nothing. */
    private java.util.function.BiConsumer<ServerPlayer, com.openmason.engine.util.BlockPos> bedUse;

    public void setBedUse(java.util.function.BiConsumer<ServerPlayer, com.openmason.engine.util.BlockPos> bedUse) {
        this.bedUse = bedUse;
    }

    public void handleBlockToggle(ServerPlayer sp, com.stonebreak.network.packet.world.BlockToggleC2S t,
                                  ServerWorldContext ctx) {
        World world = ctx.world();
        if (world == null) {
            return;
        }
        if (!WorldConfiguration.inBounds(t.y())) {
            return;
        }
        if (!inReach(sp, t.x(), t.y(), t.z())) {
            if (world.getBlockAt(t.x(), t.y(), t.z()) == BlockType.LIMESTONE_STALAGMITE) {
                syncInventory(sp); // the client already emptied its bucket on the growth
            }
            return;
        }
        BlockType target = world.getBlockAt(t.x(), t.y(), t.z());
        if (target == BlockType.LIMESTONE_STALAGMITE) {
            growStalagmite(sp, world, t.x(), t.y(), t.z(), ctx);
            return;
        }
        // A hoe in hand: the toggle intent tills the soil. The editor's client played the sound already.
        if (com.stonebreak.blocks.farming.Farmland.isHoe(ItemType.getById(sp.inventory().heldItemId()))
                && com.stonebreak.blocks.farming.Farmland.till(world, t.x(), t.y(), t.z())) {
            ServerSounds.sendNear(ctx, SoundEventS2C.block(BlockType.TILLED_DIRT.getId(), SoundData.EVENT_BREAK,
                    t.x() + 0.5f, t.y() + 0.5f, t.z() + 0.5f), sp);
            return;
        }
        // Blueberry bush: the toggle intent picks a ripe bush. The growth system sets it back
        // to Mature; its stage listener queues the state echo (IntegratedServer), and the berry
        // drops replicate as entities. An unripe bush ignores the intent.
        if (target == BlockType.CAMPFIRE) {
            cookOnCampfire(sp, world, t.x(), t.y(), t.z());
            return;
        }
        if (target == BlockType.MEAT_RACK) {
            useMeatRack(sp, world, t.x(), t.y(), t.z());
            return;
        }
        if (target == BlockType.BED) {
            if (bedUse != null) {
                bedUse.accept(sp, new com.openmason.engine.util.BlockPos(t.x(), t.y(), t.z()));
            }
            return;
        }
        if (target == BlockType.BLUEBERRY_BUSH) {
            com.stonebreak.blocks.blueberrybush.BlueberryBushHarvest.harvest(
                    world, t.x(), t.y(), t.z(), new org.joml.Vector3d(sp.x(), sp.y(), sp.z()));
            return;
        }
        if (target != BlockType.OAK_DOOR) {
            return;
        }
        com.stonebreak.blocks.door.DoorState next = com.stonebreak.blocks.door.DoorState
                .parse(world.getBlockStateAt(t.x(), t.y(), t.z()))
                .toggled();
        world.setBlockStateAt(t.x(), t.y(), t.z(), next.toStateString());
        // Door-open pop (issue #247): the door keeps its (solid) TYPE on toggle, so the
        // funnel sweep never fires for it — a torch mounted on the door hangs off the
        // panel that swung away. treatCellAsNonSupport asserts the swung-away door no
        // longer holds things up; the popped AIR write re-enters the World.setBlockAt
        // funnel (its sweep for the torch's own cell terminates empty) and is reported
        // through the replication sink, so clients observe the pop alongside the state
        // echo — the torch cell carries no state entry to wipe, so no packet can overtake.
        if (next.isOpen()) {
            com.stonebreak.blocks.torch.TorchBlock.popUnsupported(world, t.x(), t.y(), t.z(), true);
        }
        ctx.broadcast(new com.stonebreak.network.packet.world.BlockStateS2C(
                t.x(), t.y(), t.z(), next.toStateString()), false);
    }

    /**
     * The toggle intent on a campfire puts one of the held item on it to cook. The client
     * already took it from its hand; a refusal (nothing cookable held, the fire full) syncs
     * the sender so it comes back.
     */
    private void cookOnCampfire(ServerPlayer sp, World world, int x, int y, int z) {
        com.stonebreak.blocks.campfire.CampfireRegistry fires = world.getCampfireRegistry();
        com.openmason.engine.util.BlockPos pos = new com.openmason.engine.util.BlockPos(x, y, z);
        com.stonebreak.blocks.campfire.CampfireState fire = fires.get(pos);
        int heldId = sp.inventory().heldItemId();
        com.stonebreak.items.Item held = sp.inventory().slot(sp.inventory().selectedHotbarSlot()).getItem();
        if (fire == null || !fire.hasFreeSpot() || !fires.isCookable(held)
                || sp.inventory().debitOneWithAutoSwitch(heldId) == null
                || !fires.cook(world, pos, held)) {
            syncInventory(sp);
        }
    }

    /**
     * The toggle intent on a meat rack: with food held, the held stack goes on the hooks as far as
     * there is room; empty-handed, the food on the last filled hook comes back into the inventory
     * (whatever does not fit stays on its hook). The inventory is synced either way — the client
     * predicted only how much it hung, from a display copy that may be behind.
     */
    private void useMeatRack(ServerPlayer sp, World world, int x, int y, int z) {
        com.stonebreak.blocks.meatrack.MeatRackRegistry racks = world.getMeatRackRegistry();
        com.openmason.engine.util.BlockPos pos = new com.openmason.engine.util.BlockPos(x, y, z);
        com.stonebreak.blocks.meatrack.MeatRackState rack = racks.getOrCreate(pos);
        com.stonebreak.items.ItemStack held = sp.inventory().slot(sp.inventory().selectedHotbarSlot());
        if (!held.isEmpty()) {
            int fits = rack.roomFor(held);
            com.stonebreak.items.ItemStack taken = fits > 0
                    ? sp.inventory().debitStack(held.getBlockTypeId(), fits, held.getState())
                    : null;
            if (taken != null) {
                rack.hang(taken);
            }
        } else {
            int hook = rack.lastFilledHook();
            if (hook >= 0) {
                com.stonebreak.items.ItemStack food = rack.takeLast();
                int added = sp.inventory().addStack(food);
                if (added < food.getCount()) {
                    food.setCount(food.getCount() - added);
                    rack.restore(hook, food);
                }
            }
        }
        racks.persist(world, pos);
        syncInventory(sp);
    }

    /**
     * The toggle intent on a stalagmite is the water-bucket use: grow it one size. The new
     * upper cell goes out on the block batch and both states ride the queued echo, so a state
     * packet can never overtake the block change that would clear it.
     *
     * <p>The water costs one water bucket from the server-owned inventory (issue #334): the
     * selected slot must hold one (as {@code StalagmiteInteraction.tryGrow} requires) and one
     * bucket of it is emptied with the pour's stack rule. A refusal, or a stalagmite the server says cannot grow, syncs the
     * sender, whose client already emptied its own copy.
     */
    private void growStalagmite(ServerPlayer sp, World world, int x, int y, int z, ServerWorldContext ctx) {
        com.stonebreak.blocks.stalagmite.Stalagmite.Cells cells =
                com.stonebreak.blocks.stalagmite.Stalagmite.of(world);
        int sel = sp.inventory().selectedHotbarSlot();
        if (!isBucket(sp.inventory().slot(sel), true)
                || !com.stonebreak.blocks.stalagmite.Stalagmite.canGrow(cells, x, y, z)
                || !convertOneBucket(sp, sel, ItemType.BUCKET_STATE_EMPTY, ctx)) {
            syncInventory(sp);
            return;
        }
        java.util.List<org.joml.Vector3i> written =
                com.stonebreak.blocks.stalagmite.Stalagmite.grow(cells, x, y, z);
        if (!written.isEmpty()) {
            org.joml.Vector3i newCell = written.get(0);
            queueOutgoing(newCell.x, newCell.y, newCell.z, (short) BlockType.LIMESTONE_STALAGMITE.getId());
        }
        for (org.joml.Vector3i w : written) {
            queueStateEcho(w.x, w.y, w.z);
        }
    }

    /**
     * Authoritative snow mutation ({@code layers == 0} = removed) from the server world's
     * SnowLayerManager listener. Batched per section and flushed each tick as
     * {@link com.stonebreak.network.packet.world.BlockMetaS2C} (KIND_SNOW_LAYERS).
     */
    public void onServerSnowChange(int x, int y, int z, int layers) {
        if (!WorldConfiguration.inBounds(y)) {
            return;
        }
        chunkHandler.onReplicatedEdit(x, y, z);
        SectionKey key = sectionOf(x, y, z);
        pendingSnowByTick.computeIfAbsent(key, SectionBatch::new)
            .add((int) (x & 15), (int) (y & 15), (int) (z & 15), (short) layers);
    }

    /**
     * Authoritative water flow-level mutation from the sim ({@code value} = layer byte:
     * 1..7 flowing, 8 falling, 0 = entry removed / became source). Batched per section and
     * flushed each tick as {@link com.stonebreak.network.packet.world.BlockMetaS2C}
     * (KIND_WATER_LEVEL), after the block batches. No hash invalidation needed: the desync
     * audit hashes block ids only, and the accompanying WATER/AIR block changes already
     * invalidate via {@link #onServerBlockChange}. Repeated same-tick writes to one cell
     * coalesce to the last value in the section batch.
     */
    public void onServerWaterChange(int x, int y, int z, int value) {
        if (!WorldConfiguration.inBounds(y)) {
            return;
        }
        chunkHandler.onReplicatedEdit(x, y, z);
        SectionKey key = sectionOf(x, y, z);
        pendingWaterByTick.computeIfAbsent(key, SectionBatch::new)
            .add((int) (x & 15), (int) (y & 15), (int) (z & 15), (short) value);
    }

    /** Retry edits that were waiting on a server chunk load; revert the originator on expiry. */
    private void drainRetries(ServerWorldContext ctx) {
        if (retryQueue.isEmpty()) {
            return;
        }
        World world = ctx.world();
        if (world == null) {
            retryQueue.clear();
            return;
        }
        int n = retryQueue.size();
        for (int i = 0; i < n; i++) {
            PendingEdit pe = retryQueue.poll();
            if (pe == null) {
                break;
            }
            BlockChangeC2S c = pe.change;
            BlockType incoming = BlockType.getById(c.blockTypeId() & 0xFFFF);
            BlockType serverPrev = world.getBlockAt(c.x(), c.y(), c.z()); // before apply
            if (chunkLoaded(world, c.x(), c.y(), c.z()) && conflictsWithServerCell(world, c, incoming, serverPrev)) {
                // The cell the edit waited for turned out to be taken (issue #370): undo it and
                // give back exactly what the placement took.
                sendRevert(pe.sp, c.x(), c.y(), c.z(), ctx);
                refund(pe.sp, pe.debit, ctx);
                if (pe.debit == PlacementDebit.NONE) {
                    syncInventory(pe.sp);
                }
                continue;
            }
            if (!pe.timed && chunkLoaded(world, c.x(), c.y(), c.z())) {
                // The chunk was not loaded when the break arrived, so it is timed now — from
                // its arrival, exactly as it would have been then (issue #333).
                BreakTiming timing = timeBreak(pe.sp, c, incoming, serverPrev, pe.receivedNs, ctx);
                if (timing == BreakTiming.REFUSE) {
                    sendRevert(pe.sp, c.x(), c.y(), c.z(), ctx);
                    refund(pe.sp, pe.debit, ctx);
                    continue;
                }
                if (timing == BreakTiming.WAIT) {
                    continue; // now in deferredBreaks
                }
            }
            boolean scoop = isScoop(world, c, incoming, serverPrev);
            String prevState = world.getBlockStateAt(c.x(), c.y(), c.z()); // the apply clears it
            if (applyToWorld(world, c.x(), c.y(), c.z(), c.blockTypeId())) {
                completeEdit(pe.sp, c, incoming, serverPrev, prevState, scoop, pe.debit, world, ctx);
                if (scoop) {
                    // The intent was acknowledged when it arrived, and syncs sent since then
                    // lack the filled bucket — this one carries it.
                    syncInventory(pe.sp);
                }
            } else if (--pe.ticksLeft <= 0) {
                // The debit was taken when the edit was validated; give back exactly what it
                // took (nothing for an exempt placement or a break) and sync (issue #334).
                sendRevert(pe.sp, c.x(), c.y(), c.z(), ctx);
                refund(pe.sp, pe.debit, ctx);
            } else {
                retryQueue.add(pe); // still loading — try again next tick
            }
        }
    }

    /** Sim edits accepted per tick before falling back to whole-chunk re-streams. Flowing
     *  water peaks well under this; the cap only bites on pathological floods. */
    private static final int MAX_SIM_EDITS_PER_TICK = 2048;
    private int simEditsThisTick = 0;

    /**
     * Authoritative SIMULATION mutation (water flow etc., via the {@code World} mutation
     * callback on the server tick thread). Rides the same per-section batches as player
     * edits ({@code MultiBlockChangeS2C}) but does NOT bump the chunk version — a version
     * bump would re-stream the whole chunk to every viewer continuously under flowing water.
     * Clients that don't hold the chunk drop the apply harmlessly and receive a fresh
     * snapshot (encoded from live state at send time) when it enters view.
     *
     * <p>Overflow guardrail: past {@link #MAX_SIM_EDITS_PER_TICK} queued sim edits in one
     * tick, fall back to marking the chunk modified (one full re-stream self-heals it) and
     * skip per-block queuing for the rest of the tick.
     */
    public void onServerBlockChange(int x, int y, int z, BlockType type) {
        if (!WorldConfiguration.inBounds(y)) {
            return;
        }
        if (simEditsThisTick >= MAX_SIM_EDITS_PER_TICK) {
            // Past the per-tick cap: the cube's holders get the whole cube again instead.
            chunkHandler.markCubeModified(x, y, z);
            return;
        }
        simEditsThisTick++;
        queueOutgoing(x, y, z, (short) (type == null ? 0 : type.getId()));
    }

    // ─── Per-tick flush ──────────────────────────────────────────────────────────

    public void tick(ServerWorldContext ctx) {
        tick(ctx, System.nanoTime());
    }

    /** {@link #tick(ServerWorldContext)} on an explicit clock (deferred breaks fall due by it). */
    void tick(ServerWorldContext ctx, long nowNs) {
        simEditsThisTick = 0;
        // Registry names before anything this flush sends (state echoes carry state strings whose variant ids
        // the client must assign exactly as the server did).
        for (ServerPlayer sp : ctx.players()) {
            ServerChunkHandler.syncStateNames(sp, ctx.world());
        }
        drainDeferredBreaks(ctx, nowNs);
        emitMiningHits(ctx, nowNs);
        drainRetries(ctx);
        if (!pendingByTick.isEmpty()) {
            for (SectionBatch sb : pendingByTick.values()) {
                if (sb.size() == 1) {
                    int packed = sb.packed[0];
                    int lx = (packed >>> 24) & 0xF;
                    int ly = (packed >>> 20) & 0xF;
                    int lz = (packed >>> 16) & 0xF;
                    short blockId = (short) (packed & 0xFFFF);
                    sendToHolders(ctx, sb, new BlockChangeS2C(sb.sx * 16 + lx, sb.sy * 16 + ly, sb.sz * 16 + lz, blockId));
                } else {
                    sendToHolders(ctx, sb, new MultiBlockChangeS2C(sb.sx, sb.sy, sb.sz, sb.toPackedArray()));
                }
            }
            pendingByTick.clear();
        }
        if (!pendingSnowByTick.isEmpty()) {
            for (SectionBatch sb : pendingSnowByTick.values()) {
                sendToHolders(ctx, sb, new com.stonebreak.network.packet.world.BlockMetaS2C(
                    sb.sx, sb.sy, sb.sz,
                    com.stonebreak.network.packet.world.BlockMetaS2C.KIND_SNOW_LAYERS,
                    sb.toPackedArray()));
            }
            pendingSnowByTick.clear();
        }
        // AFTER the block batches: a cell's same-tick WATER placement must apply on the
        // client before its flow-level meta (meta on a non-WATER cell would be stale).
        if (!pendingWaterByTick.isEmpty()) {
            for (SectionBatch sb : pendingWaterByTick.values()) {
                sendToHolders(ctx, sb, new com.stonebreak.network.packet.world.BlockMetaS2C(
                    sb.sx, sb.sy, sb.sz,
                    com.stonebreak.network.packet.world.BlockMetaS2C.KIND_WATER_LEVEL,
                    sb.toPackedArray()));
            }
            pendingWaterByTick.clear();
        }
        // AFTER the block batches: state echoes for cells changed this tick
        // (see pendingStateEchoes — order matters, block apply clears state).
        if (!pendingStateEchoes.isEmpty()) {
            World world = ctx.world();
            if (world != null) {
                for (com.openmason.engine.util.BlockPos p : pendingStateEchoes) {
                    // The whole raw state, block meta included, marked as such (BlockMeta.SEP) even when
                    // the cell has no meta: the client then replaces its meta instead of keeping a stale one.
                    String state = world.getRawBlockStateAt(p.x(), p.y(), p.z());
                    if (state == null && HalfCell.at(world, p.x(), p.y(), p.z()) != null) {
                        state = ""; // a slab's or wall's neighbour in the cell is gone while the block stayed: clears the state
                    }
                    if (state != null) {
                        sendStateEcho(p, com.stonebreak.blocks.BlockMeta.hasMeta(state)
                                ? state : state + com.stonebreak.blocks.BlockMeta.SEP, ctx);
                    }
                }
            }
            pendingStateEchoes.clear();
        }
        chunkHandler.afterDeltasFlushed(ctx);
    }

    /**
     * Sends a per-block batch only to the players this chunk was streamed to (#363). Anyone
     * else gets the change inside the snapshot when the chunk streams; sending it anyway made
     * the client fail the apply for a chunk it never had and spend resync budget on it. The
     * stream scan runs on this same tick thread, so a chunk is either streamed with the change
     * already in it or marked sent before this flush.
     */
    private static void sendToHolders(ServerWorldContext ctx, SectionBatch sb, com.openmason.engine.net.protocol.Packet packet) {
        com.openmason.engine.voxel.world.CubePos cube =
            new com.openmason.engine.voxel.world.CubePos(sb.sx >> 1, sb.sy >> 1, sb.sz >> 1);
        for (ServerPlayer sp : ctx.players()) {
            if (sp.cubeView().holds(cube)) {
                sp.send(packet, false);
            }
        }
    }

    /**
     * Sends one block's state echo to every connection, each stamped with the ack of that
     * player's own slot intents at this block (issue #353). Players that never edited this
     * block share one ack-0 packet; the common case (nobody did) stays a single broadcast.
     */
    private void sendStateEcho(com.openmason.engine.util.BlockPos p, String state, ServerWorldContext ctx) {
        com.stonebreak.network.packet.world.BlockStateS2C plain =
                new com.stonebreak.network.packet.world.BlockStateS2C(p.x(), p.y(), p.z(), state);
        java.util.Map<com.openmason.engine.net.server.ServerConnection, Integer> acks = null;
        for (ServerPlayer sp : ctx.players()) {
            int ack = sp.slotIntentAck(p);
            if (ack != 0) {
                if (acks == null) acks = new java.util.HashMap<>();
                acks.put(sp.connection(), ack);
            }
        }
        if (acks == null) {
            ctx.broadcast(plain, false);
            return;
        }
        for (com.openmason.engine.net.server.ServerConnection c : ctx.connections().all()) {
            ServerPlayer viewer = c.attachment();
            if (viewer != null && !viewer.handshakeDone()) {
                continue; // not in the world yet (the broadcast path filters these too)
            }
            Integer ack = acks.get(c);
            c.send(ack == null ? plain
                    : new com.stonebreak.network.packet.world.BlockStateS2C(p.x(), p.y(), p.z(), state, ack),
                    false);
        }
    }

    /**
     * Echo the cell's block state to every client after this tick's block batches. Used for
     * placement states and for the furnace/workbench registries' change listeners, whose
     * first write lands in the same tick as the block that created them.
     */
    public void queueStateEcho(int x, int y, int z) {
        chunkHandler.onReplicatedEdit(x, y, z);
        pendingStateEchoes.add(new com.openmason.engine.util.BlockPos(x, y, z));
    }

    // ─── Outgoing batching ─────────────────────────────────────────────────────────

    private void queueOutgoing(long x, long y, long z, short blockId) {
        chunkHandler.onReplicatedEdit(x, y, z);
        pendingByTick.computeIfAbsent(sectionOf(x, y, z), SectionBatch::new)
            .add((int) (x & 15), (int) (y & 15), (int) (z & 15), blockId);
    }

    private static SectionKey sectionOf(long x, long y, long z) {
        return new SectionKey(x >> 4, y >> 4, z >> 4);
    }

    // ─── Inbound application + validation ────────────────────────────────────────────

    private boolean applyToWorld(World world, int x, int y, int z, short blockTypeId) {
        BlockType type = BlockType.getById(blockTypeId & 0xFFFF);
        if (type == null) {
            type = BlockType.AIR;
        }
        if (type != BlockType.AIR) {
            ensureEditableCube(world, x, y, z);
        }
        // false = non-broadcasting: applies to the authoritative world without firing the
        // local-change hook (the server decides the rebroadcast via queueOutgoing).
        return world.setBlockAt(x, y, z, type, false);
    }

    /**
     * A placement into KNOWN AIR (a cube wholly above its column's top: the stream never loads all-air cubes)
     * creates that cube as air first - otherwise building above the terrain could never apply. The stream
     * adopts the host-created cube (complete as it is); the raised column top then pulls it into every nearby
     * client's surface band, so clients request it. A cube with unknown cells is left to the retry queue
     * ({@link World#ensureCube}). {@code World.setBlockAt} on a SERVER world does this itself; kept for callers
     * that only want the cube.
     */
    public static void ensureEditableCube(World world, long x, long y, long z) {
        if (!WorldConfiguration.inBounds(y) || world.isLoaded(x, y, z)) {
            return;
        }
        world.ensureCube(x >> 5, y >> 5, z >> 5);
    }

    private boolean validateClientEdit(ServerPlayer sp, BlockChangeC2S c) {
        if (!WorldConfiguration.inBounds(c.y())) {
            return false;
        }
        if (BlockType.getById(c.blockTypeId() & 0xFFFF) == null) {
            return false;
        }
        return inReach(sp, c.x(), c.y(), c.z());
    }

    /**
     * Re-asserts the server's snow layer count at a cell to one player (0 = no snow there,
     * which clears the client's entry) after refusing their snow-layer request.
     */
    private static void sendSnowRevert(ServerPlayer sp, int x, int y, int z, World world) {
        int current = world.getBlockAt(x, y, z) == BlockType.SNOW
            ? world.getSnowLayerManager().getSnowLayers(x, y, z) : 0;
        int sx = Math.floorDiv(x, 16);
        int sy = Math.floorDiv(y, 16);
        int sz = Math.floorDiv(z, 16);
        int lx = x - sx * 16;
        int ly = y - sy * 16;
        int lz = z - sz * 16;
        sp.send(new com.stonebreak.network.packet.world.BlockMetaS2C(sx, sy, sz,
                com.stonebreak.network.packet.world.BlockMetaS2C.KIND_SNOW_LAYERS,
                new int[]{(((lx << 8) | (ly << 4) | lz) << 16) | current}), false);
    }

    /** Undoes a refused edit on its sender's side: the real block, and what the edit spent. */
    void refuseChange(ServerPlayer sp, BlockChangeC2S c, ServerWorldContext ctx) {
        sendRevert(sp, c.x(), c.y(), c.z(), ctx);
        syncInventory(sp);
    }

    /** Undoes a refused snow layer on its sender's side. */
    void refuseSnowLayer(ServerPlayer sp, com.stonebreak.network.packet.world.SnowLayerC2S s, ServerWorldContext ctx) {
        World world = ctx.world();
        if (world != null && world.getSnowLayerManager() != null && WorldConfiguration.inBounds(s.y())) {
            sendSnowRevert(sp, s.x(), s.y(), s.z(), world);
        }
        syncInventory(sp);
    }

    private void sendRevert(ServerPlayer sp, int x, int y, int z, ServerWorldContext ctx) {
        World world = ctx.world();
        if (world == null || !WorldConfiguration.inBounds(y)) {
            return;
        }
        BlockType actual = world.getBlockAt(x, y, z);
        short id = (short) (actual == null ? 0 : actual.getId());
        sp.send(new BlockChangeS2C(x, y, z, id), false);
        if (HalfCell.at(world, x, y, z) != null) {
            // The same block may be there alone or with another, in either half: the block alone would undo nothing.
            sp.send(new com.stonebreak.network.packet.world.BlockStateS2C(x, y, z,
                    com.stonebreak.blocks.BlockMeta.whole(world.getRawBlockStateAt(x, y, z))), false);
        }
    }

    /** Mutable buffer for batched edits in one section (mirrors the legacy wire layout). */
    private static final class SectionBatch {
        final long sx, sy, sz;
        int[] packed = new int[8];
        int n = 0;

        SectionBatch(SectionKey key) { this.sx = key.sx(); this.sy = key.sy(); this.sz = key.sz(); }

        /** Past this many cells, repeat edits are found through {@link #slotOf}, not a scan. */
        private static final int INDEX_THRESHOLD = 16;
        /** Cell (lx<<8|ly<<4|lz) → entry index + 1; built once the batch is large (a water
         *  flood or a big sim tick), where the linear coalescing scan went quadratic. */
        private short[] slotOf;

        void add(int lx, int ly, int lz, short blockId) {
            int posBits = ((lx & 0xF) << 24) | ((ly & 0xF) << 20) | ((lz & 0xF) << 16);
            int v = posBits | (blockId & 0xFFFF);
            int cell = ((lx & 0xF) << 8) | ((ly & 0xF) << 4) | (lz & 0xF);
            if (slotOf != null) {
                int slot = slotOf[cell];
                if (slot != 0) {
                    packed[slot - 1] = v; // coalesce repeated edits to the same cell
                    return;
                }
            } else {
                int posMask = 0x0FFF0000;
                for (int i = 0; i < n; i++) {
                    if ((packed[i] & posMask) == (v & posMask)) {
                        packed[i] = v; // coalesce repeated edits to the same cell
                        return;
                    }
                }
            }
            if (n == packed.length) {
                int[] grown = new int[packed.length * 2];
                System.arraycopy(packed, 0, grown, 0, n);
                packed = grown;
            }
            packed[n++] = v;
            if (slotOf != null) {
                slotOf[cell] = (short) n;
            } else if (n >= INDEX_THRESHOLD) {
                slotOf = new short[4096];
                for (int i = 0; i < n; i++) {
                    int e = packed[i];
                    slotOf[(((e >>> 24) & 0xF) << 8) | (((e >>> 20) & 0xF) << 4) | ((e >>> 16) & 0xF)] = (short) (i + 1);
                }
            }
        }

        int size() { return n; }

        /** Wire layout: {@code (localPos << 16) | blockId}, {@code localPos = (lx<<8)|(ly<<4)|lz}. */
        int[] toPackedArray() {
            int[] out = new int[n];
            for (int i = 0; i < n; i++) {
                int v = packed[i];
                int lx = (v >>> 24) & 0xF;
                int ly = (v >>> 20) & 0xF;
                int lz = (v >>> 16) & 0xF;
                int blockId = v & 0xFFFF;
                out[i] = (((lx << 8) | (ly << 4) | lz) << 16) | blockId;
            }
            return out;
        }
    }
}
