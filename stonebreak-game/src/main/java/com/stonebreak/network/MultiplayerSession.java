package com.stonebreak.network;

import com.openmason.engine.net.transport.NetAddress;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.config.Settings;
import com.stonebreak.core.Game;
import com.stonebreak.core.GameState;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.network.client.ClientWorldView;
import com.stonebreak.network.packet.NetItemStack;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.PlayerDamageC2S;
import com.stonebreak.network.server.IntegratedServer;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.player.Player;
import com.stonebreak.world.save.util.StateConverter;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Lifecycle facade over the two-world networking stack. In every in-world mode the local
 * player is a <b>client</b>; singleplayer and host additionally run an in-process
 * {@link IntegratedServer} (the authoritative {@link ServerLevel} + persistence) that the local
 * client connects to over an in-JVM Local channel. A pure join runs the client only.
 *
 * <ul>
 *   <li>{@code MENU} — no session (main menu).</li>
 *   <li>{@code SINGLEPLAYER} — integrated server (Local listener) + local client.</li>
 *   <li>{@code HOST} — integrated server (Local + TCP) + local client.</li>
 *   <li>{@code JOIN} — client only, connected to a remote host over TCP.</li>
 * </ul>
 *
 * <p>Game-system hooks (block edits, chat, drop pickup) are routed to the right side; the
 * heavy lifting lives in the per-domain server/client handlers.
 */
public final class MultiplayerSession {

    /**
     * {@code SHOWCASE} is the main menu's live backdrop: a quiet integrated server on an ephemeral
     * (never saved) world whose local player is an invisible camera. It is a session (the client is
     * pumped, the world streams) but not "in a world": nothing gameplay-facing treats it as one.
     *
     * <p>{@code PREVIEW} is the other main menu backdrop: the player's last-played world, loaded by
     * an integrated server that holds it (streams, never simulates or saves) behind the menu.
     * Resume promotes it to {@code SINGLEPLAYER} in place ({@link #promotePreview}). Like the
     * showcase it is a session but not "in a world".
     */
    public enum Mode { MENU, SINGLEPLAYER, HOST, JOIN, SHOWCASE, PREVIEW }

    /** How often the dedicated server thread pumps {@code server.tick()} (inbound drain runs at
     *  this rate; the authoritative sim runs at 20 Hz via the tick's internal accumulator). */
    private static final long SERVER_POLL_MS = 5;
    /** Longer than the host's own player-load timeout, so a slow read is never cut short here. */
    private static final long RESTORE_WAIT_MS =
            (com.stonebreak.network.server.IntegratedServer.PLAYER_LOAD_TIMEOUT_SECONDS + 15) * 1000L;
    /** How long a stop waits for the server's tick in progress to finish before interrupting. */
    private static final long SERVER_STOP_WAIT_MS = 15_000;
    /** Between the two shutdown drains: lets a packet sent just before the stop arrive. */
    private static final long SHUTDOWN_DRAIN_GRACE_MS = 20;
    /** How long a stop waits for an interrupted boot to tear its own server down (save flush). */
    private static final long BOOT_ABORT_WAIT_MS = 10_000;

    private static volatile Mode mode = Mode.MENU;
    private static volatile IntegratedServer server;
    private static volatile ClientWorldView client;
    private static EntityManager.Listener entityListener;
    private static EntityManager listenerTarget;
    private static volatile boolean localPlayerRestored;

    // Dedicated server-tick thread (singleplayer/host). The integrated server runs OFF the
    // render thread so world sim / terrain + feature generation / chunk encode don't hitch the
    // frame. It only touches server-owned state (its own world, EntityManager, ServerPlayers);
    // the sole cross-thread reads are player positions (benign). Each session has its own run
    // token (issue #368): a boot outliving its session can never see a newer session's flag.
    private static volatile ServerRun serverRun;

    private MultiplayerSession() {}

    // ─── Mode queries ──────────────────────────────────────────────────────────

    public static Mode getMode() { return mode; }

    private static final java.util.List<java.util.function.Consumer<Mode>> modeListeners =
        new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * Notified (on the thread that changed it) after every session mode change: start, join,
     * leave or disconnect. UI data sources mirror the session from here instead of polling it (#289).
     */
    public static void addModeListener(java.util.function.Consumer<Mode> listener) {
        modeListeners.add(listener);
    }

    private static void setMode(Mode next) {
        Mode previous = mode;
        mode = next;
        if (previous != next) {
            for (java.util.function.Consumer<Mode> l : modeListeners) {
                try {
                    l.accept(next);
                } catch (RuntimeException e) {
                    System.err.println("[NET] session mode listener failed: " + e);
                }
            }
        }
    }
    /**
     * In a world the player plays (SINGLEPLAYER, HOST or JOIN). False in MENU and in the main menu's
     * backdrop sessions ({@link Mode#SHOWCASE}, {@link Mode#PREVIEW}).
     */
    public static boolean isInWorld() { return mode != Mode.MENU && !isMenuBackdrop(); }
    /** Any session at all, the main menu's backdrops included (the client is pumped). */
    public static boolean hasSession() { return mode != Mode.MENU; }
    /** The main menu's live seed-showcase backdrop session ({@link Mode#SHOWCASE}). */
    public static boolean isShowcase() { return mode == Mode.SHOWCASE; }
    /** The main menu's held preview of the player's last-played world ({@link Mode#PREVIEW}). */
    public static boolean isPreview() { return mode == Mode.PREVIEW; }
    /** Either main menu backdrop session: the seed showcase or the preview of a saved world. */
    public static boolean isMenuBackdrop() { return mode == Mode.SHOWCASE || mode == Mode.PREVIEW; }
    /** A real network is involved (host or remote join) — not pure singleplayer. */
    public static boolean isOnline() { return mode == Mode.HOST || mode == Mode.JOIN; }
    public static boolean isHosting() { return mode == Mode.HOST; }
    /** The local player is a client in every in-world mode (two-world model). */
    public static boolean isClient() { return mode != Mode.MENU && !com.stonebreak.battletest.BattleTestSession.isActive(); }
    /** True when an authoritative server runs in this process (singleplayer or host). */
    public static boolean hasIntegratedServer() {
        return mode == Mode.SINGLEPLAYER || mode == Mode.HOST || isMenuBackdrop();
    }
    public static IntegratedServer getServer() { return server; }
    public static ClientWorldView getClient() {
        return com.stonebreak.battletest.BattleTestSession.isActive() ? null : client;
    }

    /** True when the session is in the given mode. */
    public static boolean isInMode(Mode m) { return mode == m; }

    /**
     * Submit character creation data to the server (late-join flow).
     * No-op if not in JOIN mode or the client is unavailable.
     */
    public static void submitCharacterCreation(byte[] json) {
        ClientWorldView c = getClient();
        if (c != null) {
            c.submitCharacterCreation(json);
        }
    }

    /**
     * Latest authoritative world-time sample buffered by the client, or null when no session /
     * no sample yet. Used by the client world bootstrap to seed the render clock at the
     * server's actual time-of-day instead of a NOON default.
     */
    public static Long pendingServerTimeTicks() {
        ClientWorldView c = getClient();
        return c != null ? c.pendingServerTimeTicks() : null;
    }

    /** Latest authoritative weather sample buffered by the client, or null (see above). */
    public static com.stonebreak.network.packet.world.WeatherSyncS2C pendingWeatherSync() {
        ClientWorldView c = getClient();
        return c != null ? c.pendingWeatherSync() : null;
    }

    /** Last server-measured RTT for the local client in ms, or -1 when unknown / no session. */
    public static int lastRttMs() {
        ClientWorldView c = getClient();
        return c != null ? c.lastRttMs() : -1;
    }

    /**
     * Server-tick-thread hook from {@code ProjectileDamage}: credit a projectile hit/kill
     * back to the player who launched it. No-op without an integrated server.
     */
    public static void sendKillCredit(int ownerPlayerId, LivingEntity victim,
                                      float dealt, boolean killed,
                                      LivingEntity.DamageSource source,
                                      com.stonebreak.items.weapon.DamageRoll roll) {
        IntegratedServer s = com.stonebreak.battletest.BattleTestSession.isActive() ? null : server;
        if (s != null) {
            s.sendKillCreditTo(ownerPlayerId, victim, dealt, killed, source, roll);
        }
    }

    /**
     * User-initiated full resync (pause-menu button): audit every installed cube against the
     * server plus re-request the entity snapshot. Returns the number of cubes audited, or
     * -1 when there is no live session.
     */
    public static int requestFullResync() {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            return c.requestFullResync();
        }
        return -1;
    }

    /** Ask the server to re-send the full entity spawn snapshot. */
    public static void requestEntityResync() {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.requestEntityResync();
        }
    }

    /** Started mining a block (see {@code BlockBreakStartC2S}); no-op without a live session. */
    public static void sendBreakStart(int x, int y, int z) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendBreakStart(x, y, z);
        }
    }

    /** Snow-layer intent (the increment-on-existing-snow case with no block change). */
    public static void sendSnowLayer(int x, int y, int z, int layers) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendSnowLayer(x, y, z, layers);
        }
    }

    /**
     * One atomic slot action on an open container screen (furnace / crafting table / the
     * player's own inventory screen) — see {@code ContainerActionC2S} (issue #334). The
     * server replays the click against its own state and syncs back.
     */
    public static void sendContainerAction(int x, int y, int z, byte containerKind, byte region,
                                           byte slot, byte action) {
        sendContainerAction(x, y, z, containerKind, region, slot,
                ContainerActionC2S.Region.NONE, (byte) -1, action, (short) 0, false);
    }

    /** Full overload — carries the drag origin (swap-back) and count/shift for bulk actions. */
    public static void sendContainerAction(int x, int y, int z, byte containerKind, byte region,
                                           byte slot, byte originRegion, byte originSlot,
                                           byte action, short count, boolean shift) {
        sendContainerAction(new ContainerActionC2S(x, y, z, containerKind, region, slot,
                originRegion, originSlot, action, count, shift));
    }

    /** Sends a built container action; no-op without a live session. */
    public static void sendContainerAction(ContainerActionC2S action) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendContainerAction(action);
        }
    }

    /** A container screen opened ({@code open}) or closed (see {@code ContainerViewC2S}); no-op without a live session. */
    public static void sendContainerView(int x, int y, int z, byte containerKind, boolean open) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendContainerView(new com.stonebreak.network.packet.player.ContainerViewC2S(x, y, z, containerKind, open));
        }
    }

    /** Hotbar selection intent (see {@code HotbarSelectC2S}); no-op without a live session. */
    public static void sendHotbarSelect(int slot) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendHotbarSelect(slot);
        }
    }

    /**
     * Whether a server owns the local player's health (issue #343): any live session — the
     * host's own integrated server included. The server then resolves every hit, decides the
     * death (and scatters the inventory there) and the respawn point; the client applies what
     * {@code PlayerHealthS2C} says and only predicts effects. False without a session (the
     * battle-test arena), where the client's own health rules apply.
     */
    public static boolean serverOwnsPlayerHealth() {
        ClientWorldView c = getClient();
        return c != null && !c.isDisconnected();
    }

    /**
     * The local player ate one {@code itemId} from the selected hotbar slot (issue #355).
     * Numbered like a slot action, so a sync built before the server applied it cannot roll
     * back the local prediction. No-op without a live session.
     */
    public static void sendConsumeHeld(int itemId) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendConsumeHeld(new com.stonebreak.network.packet.player.ConsumeHeldC2S(
                    itemId, SlotIntentSeq.nextAnswered()));
        }
    }

    /**
     * A life edge the local player asks for, on the reliable channel ({@code PlayerLifeC2S}):
     * a respawn request, or a death only the client saw. The server owns health and decides
     * deaths and respawn spots itself (#343). No-op without a live session.
     */
    public static void sendPlayerLife(boolean dead, org.joml.Vector3dc pos) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendPlayerLife(new com.stonebreak.network.packet.player.PlayerLifeC2S(dead, pos.x(), pos.y(), pos.z()));
        }
    }

    /**
     * Toggleable-block interaction intent (door open/close — see {@code BlockToggleC2S}).
     * The server flips the authoritative state and echoes {@code BlockStateS2C} to all
     * clients. Returns false when there is no live connection (caller flips locally).
     */
    public static boolean sendBlockToggle(int x, int y, int z) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            return c.sendBlockToggle(x, y, z);
        }
        return false;
    }

    /**
     * Projectile / ability-entity launch intent — the SERVER spawns + simulates the
     * authoritative entity and replicates it to everyone (originator included). Returns
     * false when there is no live client connection (caller falls back to a local spawn).
     */
    public static boolean sendProjectileSpawn(byte kind, org.joml.Vector3dc pos, Vector3f v, float... params) {
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return false;
        }
        c.sendProjectileSpawn(kind, pos, v, params);
        return true;
    }

    /**
     * A runic spell intent ({@code RuneCastC2S}, {@code RuneHoldC2S}): the SERVER plays the spell out. Returns false
     * when there is no live client connection (caller plays it locally).
     */
    public static boolean sendRuneSpell(com.openmason.engine.net.protocol.Packet packet) {
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return false;
        }
        c.sendRuneSpell(packet);
        return true;
    }

    /**
     * Fishing-rod use (issue #341): the SERVER casts or reels in, rolls any catch and spawns
     * it in the server world. Numbered — the caller predicts the rod state flip on its mirror
     * and the server answers with a sync. Returns false when there is no live connection.
     */
    public static boolean sendFishingRodUse(org.joml.Vector3dc origin, Vector3f direction) {
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return false;
        }
        c.sendFishingRodUse(origin, direction);
        return true;
    }

    /**
     * Places the held dinghy at {@code pos}, bow toward {@code yawDeg}. Numbered — the caller
     * predicts the item leaving the hand, and the server answers with a sync either way.
     * Returns false when there is no live connection.
     */
    public static boolean sendVehiclePlace(org.joml.Vector3dc pos, float yawDeg) {
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return false;
        }
        c.sendVehiclePacket(com.stonebreak.network.packet.vehicle.VehicleActionC2S.place(
                pos.x(), pos.y(), pos.z(), yawDeg, SlotIntentSeq.nextAnswered()), false);
        return true;
    }

    /** Board / dismount / hit intent on vehicle {@code networkId}; no-op without a session. */
    public static void sendVehicleAction(byte action, int networkId) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendVehiclePacket(com.stonebreak.network.packet.vehicle.VehicleActionC2S.on(action, networkId), false);
        }
    }

    /** The rower's report of its boat (droppable — the next supersedes it). */
    public static void sendVehicleMove(com.stonebreak.network.packet.vehicle.VehicleMoveC2S move) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendVehiclePacket(move, true);
        }
    }

    /**
     * Mirrored Deceit cast (issue #341): the SERVER spawns the decoys around its record of the
     * player and replicates them. Returns false when there is no live connection.
     */
    public static boolean sendDecoyCast() {
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return false;
        }
        c.sendDecoyCast();
        return true;
    }

    /** The client shadow of replicated entity {@code networkId}, or null. */
    public static Entity entityShadow(int networkId) {
        ClientWorldView c = getClient();
        return c != null ? c.entityShadow(networkId) : null;
    }

    /** This client's player id, or -1 before the welcome / without a session. */
    public static int localPlayerId() {
        ClientWorldView c = getClient();
        return c != null ? c.localPlayerId() : -1;
    }

    /**
     * Toss/return an item stack as a world drop via the server (authoritative, replicated).
     * The stack's state rides along (issue #342). Returns false when there is no live client
     * connection (caller may fall back locally).
     */
    public static boolean sendDropItem(com.stonebreak.items.ItemStack stack) {
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return false;
        }
        c.sendDropItem(NetItemStack.of(stack));
        return true;
    }

    /**
     * Route a /weather to the authoritative server. Returns false when this client has no
     * authority to change it (a remote JOIN client, or no session), like {@link #requestServerTimeSet}.
     */
    public static boolean requestServerWeatherSet(com.stonebreak.world.weather.WeatherMode weatherMode,
                                                  boolean world) {
        if (mode == Mode.JOIN) {
            return false; // host-only: the server rejects non-local weather sets
        }
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return false; // weather lives on the server; with no session there is none to set
        }
        c.sendWeatherSet(weatherMode, world);
        return true;
    }

    /**
     * Route a /timeset to the authoritative server clock. Returns false when this client
     * has no authority to set time (a remote JOIN client — the server would ignore it),
     * so the command can tell the user instead of silently being snapped back.
     */
    public static boolean requestServerTimeSet(long ticks) {
        if (mode == Mode.JOIN) {
            return false; // host-only: the server rejects non-local time sets
        }
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return mode == Mode.MENU; // no session at all — the local clock is the only clock
        }
        c.sendTimeSet(ticks);
        return true;
    }

    /**
     * Route a /cheats toggle to the server, which owns the per-world flag and persists it with
     * the world (issue #318). Returns false when this client has no authority to change it (a
     * remote JOIN client — the server would refuse), mirroring {@link #requestServerTimeSet}.
     */
    public static boolean requestServerCheatsSet(boolean enabled) {
        if (mode == Mode.JOIN) {
            return false; // host-only: the server rejects non-local cheat toggles
        }
        ClientWorldView c = getClient();
        if (c == null || c.isDisconnected()) {
            return mode == Mode.MENU; // no session at all — the runtime flag is the only flag
        }
        c.sendCheatsSet(enabled);
        return true;
    }

    /**
     * True once the local player's saved data has been restored (or there's nothing to restore).
     * The world bootstrap waits on this before entering PLAY so the player never appears with a
     * momentarily-empty inventory while the restore is still in flight.
     * <ul>
     *   <li>MENU: nothing to do.</li>
     *   <li>SINGLEPLAYER/HOST: the same-JVM restore has run ({@link #localPlayerRestored}).</li>
     *   <li>JOIN: the client has applied the server's PlayerData.</li>
     * </ul>
     */
    public static boolean isLocalPlayerDataReady() {
        if (mode == Mode.MENU) {
            return true;
        }
        if (hasIntegratedServer()) {
            return localPlayerRestored;
        }
        ClientWorldView c = getClient();
        return c != null && c.isRestoreApplied();
    }

    // ─── Lifecycle ─────────────────────────────────────────────────────────────

    /** Singleplayer: integrated server (Local only) + in-process client. */
    public static synchronized void startSingleplayer(String worldName, long seed) {
        startWithServer(worldName, seed, Mode.SINGLEPLAYER, -1);
        System.out.println("[NET] Singleplayer starting for world '" + worldName + "'");
    }

    /** Host: integrated server (Local + TCP) + in-process client. */
    public static synchronized void startHosting(String worldName, long seed, int port) {
        startWithServer(worldName, seed, Mode.HOST, port);
        System.out.println("[NET] Hosting world '" + worldName + "' on TCP port " + port);
    }

    /**
     * The main menu's live backdrop (issue: live-world main menu): a quiet integrated server on an
     * ephemeral world of {@code seed} ({@link ServerLevel#createEphemeral}: nothing is saved), its
     * local player an invisible observer camera at {@code anchor}. No loading screen; the state
     * stays MAIN_MENU. Any real session (Play, Host, Join) shuts it down first, as it would any
     * other session.
     */
    public static synchronized void startShowcase(long seed, org.joml.Vector3f anchor, long timeTicks,
                                                  java.nio.file.Path lodCacheDir) {
        final org.joml.Vector3f spawn = new org.joml.Vector3f(anchor);
        startWithServer(SHOWCASE_WORLD_NAME, seed, Mode.SHOWCASE, -1, true,
                srv -> srv.start(NetAddress.local("sb-showcase-" + System.nanoTime()), null,
                        ServerLevel.createEphemeral(seed, spawn, timeTicks, lodCacheDir)));
        System.out.println("[NET] Main menu showcase starting (seed " + seed + ")");
    }

    /**
     * The main menu's backdrop of the player's last-played world: an integrated server that loads
     * {@code worldName} held ({@link ServerLevel#createAndLoad(String, long, boolean)}: it streams but
     * nothing simulates, no clock moves, nothing is written). No loading screen; the state stays
     * MAIN_MENU until {@link #promotePreview}. Any other session shuts it down, unsaved.
     */
    public static synchronized void startPreview(String worldName, long seed) {
        startWithServer(worldName, seed, Mode.PREVIEW, -1, true,
                srv -> srv.start(NetAddress.local("sb-preview-" + System.nanoTime()), null,
                        ServerLevel.createAndLoad(worldName, seed, true)));
        System.out.println("[NET] Main menu preview of '" + worldName + "' starting");
    }

    /**
     * Resume: the held preview becomes the singleplayer world, in place (no reload). The server
     * adopts {@code weatherSeconds} (the clouds the menu drifted), then simulates and saves from
     * its next tick. False when there is no preview to promote. Main thread.
     */
    public static synchronized boolean promotePreview(double weatherSeconds) {
        IntegratedServer s = server;
        if (mode != Mode.PREVIEW || s == null) {
            return false;
        }
        s.promotePreview(weatherSeconds);
        setMode(Mode.SINGLEPLAYER);
        return true;
    }

    private static volatile boolean showcaseFailed;

    /** Records that the showcase session died (boot or client-world build); read once by the menu. */
    public static void noteShowcaseFailure() {
        showcaseFailed = true;
    }

    /** True once after the showcase session failed ({@link #noteShowcaseFailure}). */
    public static boolean consumeShowcaseFailure() {
        boolean f = showcaseFailed;
        showcaseFailed = false;
        return f;
    }

    /** The name the showcase's ephemeral world carries (never a folder: nothing is saved). */
    public static final String SHOWCASE_WORLD_NAME = "<menu showcase>";

    private static void startWithServer(String worldName, long seed, Mode targetMode, int tcpPort) {
        final NetAddress tcp = tcpPort > 0 ? NetAddress.tcpBind(tcpPort) : null;
        startWithServer(worldName, seed, targetMode, tcpPort, false,
                srv -> srv.start(NetAddress.local("sb-local-" + System.nanoTime()), tcp, worldName, seed));
    }

    /**
     * Starts a session around an integrated server {@code boot} brings up. {@code quiet}: no
     * loading screen (the main menu showcase boots behind the menu).
     */
    private static void startWithServer(String worldName, long seed, Mode targetMode, int tcpPort, boolean quiet,
                                        ServerRun.Starter<IntegratedServer> boot) {
        if (mode != Mode.MENU || serverRun != null) {
            shutdown(); // also stops a previous boot still running (#368)
        }
        localPlayerRestored = false;
        setMode(targetMode);
        // The host's own name never goes through the join screen's check: an old settings file
        // may hold one the server would refuse from anyone else (issue #335).
        final String username = PlayerNames.forLocalHost(Settings.getInstance().getMultiplayerUsername());

        // Up from the start of the boot, not just from WelcomeS2C: service startup, spawn search
        // and spawn-area pre-gen all happen before the Welcome and are most of a diffusion load.
        com.stonebreak.ui.LoadingScreen loadingScreen = Game.getInstance().getLoadingScreen();
        if (loadingScreen != null && !quiet) {
            loadingScreen.show();
        }

        // One dedicated thread: boot the authoritative world (blocking load/gen), connect the
        // in-process client, then run the server tick loop off the render thread.
        ServerRun run = new ServerRun();
        Thread t = new Thread(() -> runServer(run, targetMode, boot, username), targetMode + "-Server");
        t.setDaemon(true);
        run.setThread(t);
        serverRun = run;
        t.start();
    }

    /** The server thread of one session ({@code run}): boot, publish, connect, tick, stop. */
    private static void runServer(ServerRun run, Mode targetMode, ServerRun.Starter<IntegratedServer> boot,
                                  String username) {
        try {
            // A shutdown that races the boot (quick start→quit, or a second Play while this one
            // still loads) stops THIS run: the boot then tears its own server down instead of
            // publishing it, on every exit path — otherwise a stale server keeps auto-saving and,
            // on a host, keeps the TCP port (issue #368).
            IntegratedServer s = new IntegratedServer();
            boolean published = run.startAndPublish(s,
                    boot,
                    srv -> {
                        server = srv;
                        // Attach the spawn/despawn listener so server-side spawns replicate.
                        attachEntityListener(srv.worldContext().entityManager());
                    },
                    MultiplayerSession::teardownServer);
            if (!published) {
                return;
            }

            ClientWorldView c = new ClientWorldView();
            c.connect(s.localAddress(), username);
            if (!run.publish(() -> client = c)) {
                c.shutdown(); // stopped while connecting: shutdown() already ran without it
            }

            // Authoritative tick loop (sim @ 20 Hz via the tick's accumulator).
            while (run.isRunning()) {
                try {
                    s.tick();
                } catch (Throwable th) {
                    System.err.println("[SERVER-THREAD] Tick error: " + th);
                    th.printStackTrace();
                }
                Thread.sleep(SERVER_POLL_MS);
            }
            // Stop requested: apply what the client sent last (shutdown() pushed a final
            // prefs report) before the host's record is saved from this server's state.
            s.drainInboundForShutdown();
            Thread.sleep(SHUTDOWN_DRAIN_GRACE_MS); // local-channel delivery is one event-loop hop
            s.drainInboundForShutdown();
            s.stopTicking();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt(); // shutdown requested
        } catch (Exception e) {
            System.err.println("[NET] Failed to start " + targetMode + ": " + e.getMessage());
            e.printStackTrace();
            if (targetMode == Mode.SHOWCASE || targetMode == Mode.PREVIEW) {
                noteShowcaseFailure();
            }
            // Leave the session for real (it stayed in HOST/SINGLEPLAYER mode with no client,
            // issue #338) and don't strand the player on the loading screen. Only if no newer
            // session replaced this one meanwhile.
            Game game = Game.getInstance();
            game.runOnMainThread(() -> {
                if (serverRun == run) {
                    if (game.getState() == GameState.LOADING) {
                        game.leaveWorldToMenu(); // ends the session too
                    } else {
                        shutdown();
                    }
                }
            });
        }
    }

    /**
     * Whether the singleplayer pause menu freezes the world ("Pause World" setting). Main thread,
     * every frame; the integrated server reads it on its tick. Ignored unless SINGLEPLAYER.
     */
    public static void setWorldPausedByMenu(boolean paused) {
        IntegratedServer s = server;
        if (s != null) {
            s.setPausedByHost(paused && mode == Mode.SINGLEPLAYER);
        }
    }

    /** Bumped by every join attempt and shutdown: a connect that finishes late sees it moved on. */
    private static volatile long joinGeneration;

    /**
     * Join a remote host: client only (the host owns the authoritative world + persistence).
     * Connects on a background thread — an unreachable host used to freeze the window for
     * Netty's 30 s default while holding the session lock every frame's tick takes. The session
     * goes live on the main thread once connected; {@code onFailure} gets the reason otherwise
     * (main thread). Main thread.
     */
    public static synchronized void joinServerAsync(String host, int port, String username,
                                                    java.util.function.Consumer<String> onFailure) {
        if (mode != Mode.MENU) {
            shutdown();
        }
        localPlayerRestored = false;
        long generation = ++joinGeneration;
        Game game = Game.getInstance();
        Thread t = new Thread(() -> {
            ClientWorldView c = new ClientWorldView();
            // The join secret this host issued us last time lets a reconnect take over its own
            // session; a new one is kept for next time (issue #335).
            com.stonebreak.network.client.ClientSecretStore secrets =
                    com.stonebreak.network.client.ClientSecretStore.defaultStore();
            try {
                c.connect(NetAddress.tcp(host, port), username, secrets.get(host, port, username),
                        issued -> secrets.put(host, port, username, issued));
            } catch (Exception e) {
                c.shutdown();
                String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                game.runOnMainThread(() -> {
                    if (generation == joinGeneration) {
                        onFailure.accept(reason);
                    }
                });
                return;
            }
            game.runOnMainThread(() -> {
                synchronized (MultiplayerSession.class) {
                    if (generation != joinGeneration || mode != Mode.MENU) {
                        c.shutdown(); // cancelled (left the screen, started another session)
                        return;
                    }
                    client = c;
                    setMode(Mode.JOIN);
                }
                System.out.println("[NET] Joining " + host + ":" + port);
            });
        }, "Server-Connect");
        t.setDaemon(true);
        t.start();
    }

    /** Abandons a join still connecting (its late success is closed instead of entered). */
    public static void cancelPendingJoin() {
        joinGeneration++;
    }

    public static synchronized void shutdown() {
        joinGeneration++; // a connect still in flight must not revive the session after this
        com.stonebreak.battletest.BattleTestSession.leave();
        // Abort any in-flight client-world build FIRST: a stale "ClientWorld-Build" thread
        // finishing after this teardown would flip the game back to PLAYING with no session
        // (and race the next session's build) — the disconnect/reconnect crash chain.
        Game game = Game.getInstance();
        if (game != null) {
            game.cancelClientWorldBuild();
        }

        // The host's player.json is written from the server's record of it, which takes the
        // client-owned parts (progression, stats, discoveries) from its last prefs report:
        // send one now so nothing changed in the last few seconds is lost.
        if (client != null && hasIntegratedServer() && localPlayerRestored) {
            client.flushPlayerPrefs();
        }

        // Stop the server tick thread before tearing down its world/connections.
        ServerRun run = serverRun;
        serverRun = null;
        if (run != null) {
            stopServerThread(run);
        }

        detachEntityListener();
        if (client != null) {
            client.shutdown();
            client = null;
        }
        if (server != null) {
            teardownServer(server); // close() flushes the (now-registered) player + chunks
            server = null;
        }
        localPlayerRestored = false;
        setMode(Mode.MENU);
    }

    /**
     * Stops {@code run}'s server thread. A published server: not an interrupt first — the loop
     * exits on the flag and drains its last packets; interrupt only if it does not stop in
     * time. A server still booting: interrupt at once (the world load and the bind give up on
     * it) and wait for the boot to tear its own server down, so the next session never meets
     * its port or its open world files (issue #368).
     */
    private static void stopServerThread(ServerRun run) {
        boolean published = run.stop();
        Thread t = run.thread();
        if (t == null || t == Thread.currentThread()) {
            return;
        }
        try {
            if (!published) {
                t.interrupt();
                t.join(BOOT_ABORT_WAIT_MS);
                if (t.isAlive()) {
                    System.err.println("[NET] Server boot still unwinding after " + BOOT_ABORT_WAIT_MS
                            + " ms; it tears its own server down when it finishes.");
                }
                return;
            }
            // Wait for the tick in progress to finish (a heavy generation tick can take a while):
            // tearing the world down under a running tick was issue #338. Interrupt only a
            // thread that is truly stuck.
            t.join(SERVER_STOP_WAIT_MS);
            if (t.isAlive()) {
                System.err.println("[NET] Server thread still busy after "
                        + SERVER_STOP_WAIT_MS + " ms; interrupting it.");
                t.interrupt();
                t.join(2000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static {
        // A kill or crash that still runs shutdown hooks (SIGTERM, System.exit elsewhere) used
        // to lose everything since the last autosave: the server thread is a daemon (#337).
        Runtime.getRuntime().addShutdownHook(new Thread(MultiplayerSession::flushOnJvmExit,
                "Session-Exit-Flush"));
    }

    /**
     * JVM exit with a server still up: stop its tick and flush its saves (players + world).
     * Deliberately not {@link #shutdown()} — no session lock, no client or GL teardown, which
     * a hook must not wait on.
     */
    private static void flushOnJvmExit() {
        IntegratedServer s = server;
        if (s == null) {
            return;
        }
        System.out.println("[NET] JVM exiting with a live world — flushing its save.");
        ServerRun run = serverRun;
        Thread t = null;
        if (run != null) {
            run.stop();
            t = run.thread();
        }
        if (t != null) {
            try {
                t.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            ServerLevel level = s.worldContext().serverLevel();
            s.shutdown();
            if (level != null && level.saveService() != null) {
                level.saveService().close();
            }
        } catch (RuntimeException e) {
            System.err.println("[NET] Exit flush failed: " + e);
        }
    }

    /** Shut down a server instance and its level (flush + close the save service, free the world). */
    private static void teardownServer(IntegratedServer s) {
        if (s == null) {
            return;
        }
        ServerLevel level = s.worldContext().serverLevel();
        s.shutdown();
        if (level != null) {
            // The rendered world's octree LOD reads this level's cube store (shared handle): close it first.
            com.stonebreak.world.fastlod.OctreeLod.releaseStore(level.world().cubeStore());
            level.cleanup();
        }
    }

    // ─── Game-system hooks ──────────────────────────────────────────────────────

    /**
     * Hook from {@code World.setBlockAt} for player-driven edits — routed via the local client.
     * {@code prevType} is the block the client just overwrote; the server uses it as the
     * authoritative source of "what the player broke" for drop spawning (its own snapshot may
     * lag behind under load).
     */
    public static void onLocalBlockChange(int x, int y, int z, BlockType type, BlockType prevType) {
        onLocalBlockChange(x, y, z, type, prevType, null);
    }

    /** Same, carrying an optional client-proposed placement state (torches). */
    public static void onLocalBlockChange(int x, int y, int z, BlockType type, BlockType prevType,
                                          String placementState) {
        ClientWorldView c = getClient();
        if (c != null) {
            c.onLocalBlockChange(x, y, z, type, prevType, placementState);
        }
    }

    /** Local ability knockback on a replicated entity: forward it to the authoritative server. */
    public static void onLocalEntityKnockback(Entity target, org.joml.Vector3f direction,
                                              float horizontal, float vertical) {
        ClientWorldView c = getClient();
        if (c != null && target != null && target.getNetworkId() >= 0 && direction != null) {
            c.sendEntityKnockback(target.getNetworkId(), direction.x, direction.z, horizontal, vertical);
        }
    }

    /**
     * Hook from {@code LivingEntity.damage} when the local player hits a network-shadow
     * entity — forwards the damage intent (its damage type and hit kind) to the authoritative
     * server via the local client.
     */
    public static void onLocalEntityDamage(Entity target, com.stonebreak.items.weapon.DamageRoll roll,
                                           LivingEntity.DamageSource source,
                                           com.stonebreak.items.weapon.DamageType type,
                                           HitKind kind) {
        ClientWorldView c = getClient();
        if (c != null && target != null && target.getNetworkId() >= 0) {
            c.sendEntityDamage(target.getNetworkId(), roll, source, type, kind);
        }
    }

    /**
     * PvP hit (issue #343): the local player hit another player's figure. Players have no
     * network id, so the intent names the player; the server refuses it unless the world
     * allows PvP. The applied result comes back as {@code KillCreditS2C}.
     */
    public static void onLocalPlayerDamage(int targetPlayerId, com.stonebreak.items.weapon.DamageRoll roll,
                                           LivingEntity.DamageSource source,
                                           com.stonebreak.items.weapon.DamageType type,
                                           HitKind kind) {
        ClientWorldView c = getClient();
        if (c != null && !c.isDisconnected()) {
            c.sendPlayerDamage(new PlayerDamageC2S(targetPlayerId, roll.amount(),
                    (byte) source.ordinal(), (byte) type.ordinal(), kind.wireId(), roll.crit()));
        }
    }

    /**
     * Hook from {@code LivingEntity.applyStatusEffect} on a network shadow: forwards the
     * ability's status effect to the authoritative server, which applies it to the real mob
     * (#339). The replicated result comes back with the entity's status field.
     */
    public static void onLocalEntityStatusEffect(Entity target,
                                                 com.stonebreak.mobs.entities.status.StatusEffectType type,
                                                 float duration, float magnitude) {
        ClientWorldView c = getClient();
        if (c != null && target != null && target.getNetworkId() >= 0 && type != null) {
            c.sendEntityStatusEffect(target.getNetworkId(), type, duration, magnitude);
        }
    }

    /**
     * Local shear on a replicated sheep: forward the shear intent to the
     * authoritative server (see {@code SheepShearing.tryShear} — the caller
     * already applied the predicted visual swap to its shadow).
     */
    public static void onLocalEntityShear(Entity target) {
        ClientWorldView c = getClient();
        if (c != null && target != null && target.getNetworkId() >= 0) {
            c.sendEntityShear(target.getNetworkId());
        }
    }

    /** Hook from the chat UI for a locally-submitted message — routed via the local client. */
    public static void submitChat(String text) {
        ClientWorldView c = getClient();
        if (c != null) {
            c.submitChat(text);
        }
    }

    /**
     * Server-side: hand a connected client an item stack, state included (drop pickup,
     * command-give). Server thread only — see {@link IntegratedServer#giveItemTo}.
     */
    public static void giveItemTo(int playerId, NetItemStack stack) {
        IntegratedServer s = com.stonebreak.battletest.BattleTestSession.isActive() ? null : server;
        if (s != null) {
            s.giveItemTo(playerId, stack);
        }
    }

    /**
     * Server-authoritative drop pickup. Called from a drop entity on the SERVER tick: the
     * nearest player within {@code range} with room for the stack gets as much of it as fits
     * (over the wire, state included — issue #342; the local client adds it on receipt).
     * Returns how many were taken — the drop keeps the rest where it lies (#372; re-dropping
     * the overflow used to throw it ahead of a full-inventory player on every step). 0 when
     * there is no server, no one in range has room, or the caller is not the server thread
     * (a client-world entity must never walk the server roster, #341).
     */
    public static int tryServerPickup(Vector3f pos, float range, NetItemStack stack) {
        return tryServerPickup(new Vector3d(pos.x, pos.y, pos.z), range, stack);
    }

    /** {@link #tryServerPickup(Vector3f, float, NetItemStack)} at a double world position (#445). */
    public static int tryServerPickup(org.joml.Vector3dc pos, float range, NetItemStack stack) {
        IntegratedServer s = com.stonebreak.battletest.BattleTestSession.isActive() ? null : server;
        if (s == null || stack == null || stack.isEmpty() || !s.requireTickThread("tryServerPickup")) {
            return 0;
        }
        ServerPlayer nearest = nearestEligiblePickupCandidate(
                s.worldContext().players(), pos, range, stack.itemId(), stack.state());
        if (nearest == null) {
            return 0;
        }
        int taken = nearest.inventory().roomFor(stack.itemId(), stack.count(), stack.state());
        s.giveItemTo(nearest.playerId(),
                new NetItemStack(stack.itemId(), taken, stack.state()));
        return taken;
    }

    /** {@link #nearestEligiblePickupCandidate(Iterable, org.joml.Vector3dc, float, int, String)} for default-state stacks. */
    static ServerPlayer nearestEligiblePickupCandidate(Iterable<ServerPlayer> players,
                                                       org.joml.Vector3dc pos, float range, int itemId) {
        return nearestEligiblePickupCandidate(players, pos, range, itemId, null);
    }

    /**
     * Nearest-player-wins pickup selection: when several players stand in range, the closest
     * one gets the stack (roster iteration order is arbitrary and previously decided ties
     * unfairly). Only {@link ServerPlayer#isLiveInWorld() live} players with room for at least
     * one {@code itemId} in {@code state} qualify: one that has not reported a position yet
     * would win at the {@code (0,0,0)} default, a dead one would collect its own death drops
     * from the death screen (#357) — the drop stays in the world for other players or the
     * post-respawn pickup — and a full one would take the drop away from a player who can hold
     * it (#372).
     */
    static ServerPlayer nearestEligiblePickupCandidate(Iterable<ServerPlayer> players,
                                                       org.joml.Vector3dc pos, float range, int itemId,
                                                       String state) {
        float rangeSq = range * range;
        ServerPlayer nearest = null;
        float nearestSq = Float.MAX_VALUE;
        for (ServerPlayer sp : players) {
            if (!sp.isLiveInWorld()) {
                continue;
            }
            float dx = (float) (pos.x() - sp.x());
            float dy = (float) (pos.y() - sp.y());
            float dz = (float) (pos.z() - sp.z());
            float distSq = dx * dx + dy * dy + dz * dz;
            if (distSq <= rangeSq && distSq < nearestSq && sp.inventory().roomFor(itemId, 1, state) > 0) {
                nearest = sp;
                nearestSq = distSq;
            }
        }
        return nearest;
    }

    // ─── Per-tick pump (called from the game loop) ───────────────────────────────

    public static void tick() {
        boolean disconnected;
        synchronized (MultiplayerSession.class) {
            disconnected = tickLocked();
        }
        if (disconnected) {
            // Host quit, kick or timeout: the same way out as Pause → Quit to menu (issue #368).
            Game.getInstance().leaveWorldToMenu();
        }
    }

    /** Pumps the client; true when its connection is gone and the world must be left. */
    private static boolean tickLocked() {
        if (com.stonebreak.battletest.BattleTestSession.isActive()) {
            if (client != null) client.suspendClock();
            return false;
        }
        if (mode == Mode.MENU) {
            return false;
        }

        // The integrated server ticks on its own thread (see startWithServer). The main thread
        // only pumps the CLIENT here — applying inbound packets to the render world + sending
        // local intents — so rendering never waits on server-side world generation.
        ClientWorldView c = getClient();
        if (c != null) {
            c.tick();
            if (c.isDisconnected()) {
                String reason = c.kickReason();
                System.out.println("[NET] Disconnected"
                        + (reason != null ? ": " + reason : "") + "; returning to menu.");
                return true;
            }
        }
        return false;
    }

    /**
     * Same-JVM player restoration for an integrated server. Called from the world bootstrap
     * (on the build thread) with the EXACT player just created — never via {@code Game.getPlayer()}
     * from another thread, which on a re-open could still be the previous session's stale player
     * (that bug applied the saved inventory to a dead object, leaving the live player empty).
     * Applies the server's loaded {@link com.stonebreak.world.save.model.PlayerData} (or starting
     * items for a fresh world) and registers the player with the save service so it persists.
     *
     * <p>For JOIN it waits (bounded) for the host's {@code PlayerDataS2C} and applies it to the
     * same player. Intentionally NOT synchronized — the JOIN wait must not hold the session lock,
     * or it would block the main-thread tick that receives the blob (deadlock).
     */
    public static void restoreLocalPlayer(Player player) {
        if (player == null) {
            return;
        }
        if (hasIntegratedServer()) {
            IntegratedServer s = com.stonebreak.battletest.BattleTestSession.isActive() ? null : server;
            ServerLevel level = (s != null) ? s.worldContext().serverLevel() : null;
            if (level == null) {
                return;
            }
            if (level.loadedPlayerData() != null) {
                StateConverter.applyPlayerData(player, level.loadedPlayerData());
                System.out.println("[NET] Restored saved player data into the local client.");
            } else {
                player.giveStartingItems();
                System.out.println("[NET] New world — gave the local player starting items.");
            }
            String notice = level.loadNotice();
            if (notice != null) {
                Game game = Game.getInstance();
                game.runOnMainThread(() -> {
                    var chat = game.getChatSystem();
                    if (chat != null) {
                        chat.addMessage(notice, new float[]{1.0f, 0.35f, 0.35f, 1.0f});
                    }
                });
            }
            // Not bound to the save service: the host is persisted from the server's own record
            // of it (IntegratedServer binds that once the local player is seeded).
            localPlayerRestored = true;
            return;
        }
        if (mode == Mode.JOIN) {
            ClientWorldView c = getClient();
            if (c == null) {
                return;
            }
            // Wait for the host to send our saved data, then apply it to THIS player. The host
            // reads it off its tick and may take a while (it refuses the join rather than
            // guessing); giving up after a few seconds used to hand a returning player the
            // starter kit (issue #337) — so wait as long as the host may, then leave.
            long deadline = System.currentTimeMillis() + RESTORE_WAIT_MS;
            while (!c.isRestoreReceived() && !c.isDisconnected()
                    && System.currentTimeMillis() < deadline) {
                try { Thread.sleep(50); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (!c.isRestoreReceived()) {
                c.failRestore("The host did not send your player data in time.");
                return;
            }
            c.applyRestoreTo(player);
        }
    }

    // ─── Entity spawn/despawn replication listener ──────────────────────────────

    private static void attachEntityListener(EntityManager em) {
        if (entityListener != null && listenerTarget != null) {
            listenerTarget.removeListener(entityListener);
        }
        listenerTarget = em;
        // Unconditional delegation: the listener is bound to the saved world's EntityManager and
        // the battletest arena has its own — an isActive() check here would drop a spawn/despawn
        // fired by a server tick straddling the /battletest enter/leave flag flip (issue #375).
        entityListener = new EntityReplicationListener(() -> server);
        em.addListener(entityListener);
    }

    private static void detachEntityListener() {
        if (listenerTarget != null && entityListener != null) {
            listenerTarget.removeListener(entityListener);
        }
        entityListener = null;
        listenerTarget = null;
    }
}
