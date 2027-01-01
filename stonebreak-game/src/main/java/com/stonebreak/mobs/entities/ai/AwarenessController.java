package com.stonebreak.mobs.entities.ai;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_senses_host;
import com.stonebreak.abi.MindsAbi.sbg_senses_state;
import com.stonebreak.abi.MindsAbi.sbg_sharpness;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityHost;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.mobs.entities.ai.behavior.PlayerRoster;
import com.stonebreak.mobs.entities.ai.perception.AwarenessListener;
import com.stonebreak.mobs.entities.ai.perception.LightProbe;
import com.stonebreak.mobs.entities.ai.perception.NoiseBus;
import com.stonebreak.mobs.entities.ai.perception.PerceptionProfile;
import com.stonebreak.mobs.entities.ai.perception.PerceptionSnapshot;
import com.stonebreak.mobs.entities.ai.perception.ShoutRelay;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One mob's perception of the nearest player (#321): a 0..100 meter filled by what the mob sees
 * and hears, and the awareness state it drives — UNAWARE → SUSPICIOUS → ALERTED, then SEARCHING
 * once the player is lost, and back to UNAWARE when the search runs out. The rules are libstonebreak's ({@code sbg_senses},
 * {@code stonebreak/minds.h}).
 *
 * <p>Every number comes from the mob type's {@link PerceptionProfile}. A perception tick runs at
 * {@link #PERCEPTION_HZ}, not every frame, and works out
 * <pre>rate = (vision + hearing) × alertness[state]</pre>
 * <ul>
 *   <li><b>vision</b> needs line of sight and fades with distance (1 point blank, 0 at range), with
 *       angle (full in the forward cone, weak at the sides, nothing behind) and with the light at
 *       the player (a dark-sighted mob sees by at least its floor, and further in the dark);</li>
 *   <li><b>hearing</b> is the player's movement loudness, fading to nothing at its audible radius;
 *       one-off sounds on the world's {@link NoiseBus} add a single bump each and point the mob at
 *       where they were made.</li>
 * </ul>
 * Every player in range is perceived, and the one detected fastest is the one the mob tracks
 * ({@link #targetPlayerId()}). With nothing detected the
 * meter drains. Being hit by a player alerts the mob outright; an alerted mob shouts (at most once
 * per {@link #SHOUT_COOLDOWN_SECONDS}), and packmates in range turn suspicious (or alerted, if they
 * can see the player themselves). Each state change is announced to {@link AwarenessListener}s.
 *
 * <p>Runs on the authoritative world's tick thread. Client network shadows never tick it; the
 * server's state arrives through {@link #applyReplicatedState}, so the stealth UI and abilities can
 * read any mob's awareness on the client.
 */
public class AwarenessController {

    /** In libstonebreak's order ({@code SBG_UNAWARE} ..). */
    public enum AwarenessState { UNAWARE, SUSPICIOUS, ALERTED, SEARCHING }

    private static final AwarenessState[] STATES = AwarenessState.values();

    /** Perception ticks per second. */
    public static final float PERCEPTION_HZ = MindsAbi.SBG_LOOKS_A_SECOND;

    /** An alerted mob that has neither seen nor heard the player this long starts searching. */
    static final float LOST_TRACK_SECONDS = MindsAbi.SBG_LOST_SECONDS;

    /** A fully stealthed player is a smaller, stiller shape: sight of them is scaled by this. */
    static final float STEALTHED_VISION_MULT = MindsAbi.SBG_STEALTH_SIGHT;

    /** An alert shouts at most this often, so a mob flickering between ALERTED and SEARCHING is not a siren. */
    static final float SHOUT_COOLDOWN_SECONDS = MindsAbi.SBG_SHOUT_SECONDS;

    private static final Map<Long, WeakReference<AwarenessController>> OPEN = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final MemorySegment HOST = functions();

    private final LivingEntity self;
    private final PerceptionProfile profile;
    private final LightProbe light;
    private final ShoutRelay shouts;
    /** What the native senses ask goes with this object. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final PlayerRoster players;
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final NoiseBus bus;
    private final List<AwarenessListener> listeners = new ArrayList<>();

    private final MemorySegment handle;
    private final MemorySegment state;

    /** Watches the players sharing the mob's world, with its type's profile. */
    public AwarenessController(LivingEntity self) {
        this(self, PerceptionProfile.forType(self.getType()));
    }

    /** Watches the players sharing the mob's world: sky light, its world's sounds, pack shouts. */
    public AwarenessController(LivingEntity self, PerceptionProfile profile) {
        this(self, profile, PlayerLocator.ofWorld(self), null, null, null);
    }

    /**
     * Full form, for tests.
     *
     * @param light  null for the sky's in the mob's own world
     * @param shouts null for its own kind in that world
     * @param bus    the sounds to listen to; null for the mob's own world's bus
     */
    public AwarenessController(LivingEntity self, PerceptionProfile profile, PlayerLocator players,
                               LightProbe light, ShoutRelay shouts, NoiseBus bus) {
        this.self = self;
        this.profile = profile;
        this.light = light;
        this.shouts = shouts;
        this.players = PlayerRoster.of(players);
        this.bus = bus;
        long number = NEXT.getAndIncrement();
        try (Scratch s = Scratch.open()) {
            MemorySegment host = s.bytes(sbg_senses_host.BYTES).copyFrom(HOST);
            sbg_senses_host.set_user(host, MemorySegment.ofAddress(number));
            if (light == null) sbg_senses_host.set_light(host, MemorySegment.NULL);
            if (shouts == null) sbg_senses_host.set_shout(host, MemorySegment.NULL);
            MemorySegment made = MindsAbi.sbg_senses_create(self.handle(), profile.write(s.bytes(sbg_sharpness.BYTES)), host,
                this.players == null ? MemorySegment.NULL : this.players.handle(), bus == null ? MemorySegment.NULL : bus.handle());
            if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
            Arena with = Arena.ofAuto();
            handle = made.reinterpret(with, senses -> {
                OPEN.remove(number);
                MindsAbi.sbg_senses_destroy(senses);
            });
            state = MindsAbi.sbg_senses_values(handle).reinterpret(sbg_senses_state.BYTES, with, null);
        }
        OPEN.put(number, new WeakReference<>(this));
    }

    /** {@code sbg_senses*}. */
    public MemorySegment handle() {
        return handle;
    }

    public AwarenessState getState() { return STATES[sbg_senses_state.get_state(state)]; }

    public PerceptionProfile profile() { return profile; }

    /** What the last perception tick worked out, for the debug overlay. */
    public PerceptionSnapshot snapshot() {
        return new PerceptionSnapshot(sbg_senses_state.get_meter_then(state), sbg_senses_state.get_rate(state), sbg_senses_state.get_vision(state),
            sbg_senses_state.get_hearing(state), sbg_senses_state.get_light(state), sbg_senses_state.get_range(state), sbg_senses_state.get_memory(state));
    }

    /**
     * The player this mob is after — the one it last detected, was hit by, or was shouted about —
     * for the behaviours to chase and strike; {@link PlayerLocator#NEAREST} when it has nobody.
     */
    public int targetPlayerId() { return sbg_senses_state.get_player(state); }

    /**
     * Whether the mob has no idea it is being hunted: UNAWARE, or SUSPICIOUS without knowing what
     * of. A kill on such a mob is a stealth kill, and makes little sound (#321).
     */
    public boolean caughtUnaware() {
        return MindsAbi.sbg_senses_unaware(handle) != 0;
    }

    /** Subscribes to state changes. */
    public void addListener(AwarenessListener listener) {
        listeners.add(listener);
    }

    /** Advances the clock, running a perception tick {@link #PERCEPTION_HZ} times a second. */
    public void update(float deltaTime) {
        EntityHost.check(MindsAbi.sbg_senses_tick(handle, deltaTime));
    }

    /**
     * A player hit this mob: it is alerted outright, knowing where the blow came from, and goes
     * after whoever stands there. {@link LivingEntity#damage} does this by itself.
     */
    public void onAttacked(Vector3dc attackerPosition) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_senses_attacked(handle, attackerPosition == null ? MemorySegment.NULL : s.point(attackerPosition)));
        }
    }

    /**
     * A packmate shouted that it saw player {@code targetId} at {@code lastKnown}. Alerted outright
     * if this mob can see a player itself; otherwise suspicious and heading there (a searching mob
     * just keeps looking, pointed at the new spot). Already alerted mobs ignore it. A shout-made
     * alert does not shout again, so one sighting cannot chain across the map.
     */
    public void hearShout(Vector3dc lastKnown, int targetId) {
        try (Scratch s = Scratch.open()) {
            EntityHost.check(MindsAbi.sbg_senses_told(handle, s.point(lastKnown), targetId));
        }
    }

    /**
     * The server's state for this mob's client shadow, which never perceives anything itself.
     * Listeners are not told: replication is a view of changes already announced on the server.
     */
    public void applyReplicatedState(AwarenessState replicated) {
        MindsAbi.sbg_senses_show(handle, replicated.ordinal());
    }

    /**
     * Where the player was last perceived — seen, heard, or reported by a packmate's shout — or
     * {@code null} if this mob has nothing to go on.
     *
     * <p>Acting on it belongs to the behaviours
     * ({@link com.stonebreak.mobs.entities.ai.behavior.PursuePlayerBehavior},
     * {@link com.stonebreak.mobs.entities.ai.behavior.SearchBehavior}): this class decides
     * <em>whether</em> the mob has noticed the player, the behaviours decide what to do about it,
     * and navigation works out how to get there.
     */
    public Vector3d lastKnownPlayerPosition(Vector3d out) {
        return sbg_senses_state.get_known(state) == 0 ? null
            : out.set(sbg_senses_state.get_x(state), sbg_senses_state.get_y(state), sbg_senses_state.get_z(state));
    }

    // ---- What the senses ask and tell --------------------------------------------------------------------------------------------------------

    private static AwarenessController open(MemorySegment user) {
        WeakReference<AwarenessController> open = OPEN.get(user.address());
        AwarenessController senses = open == null ? null : open.get();
        if (senses == null) throw new IllegalStateException("the senses " + user.address() + " are gone");
        return senses;
    }

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment host = sbg_senses_host.allocate(forever);
        sbg_senses_host.set_changed(host, MindsAbi.sbg_senses_host_changed.pointer((user, from, to, byShout) -> EntityHost.answer(() -> {
            AwarenessController a = open(user);
            for (AwarenessListener listener : List.copyOf(a.listeners)) listener.onStateChanged(a.self, STATES[from], STATES[to], byShout != 0);
            return 0;
        }), forever));
        sbg_senses_host.set_light(host, MindsAbi.sbg_senses_host_light.pointer((user, x, y, z) -> {
            try {
                AwarenessController a = open(user);
                return a.light.lightAt(a.self.getWorld(), new Vector3d(x, y, z));
            } catch (RuntimeException | Error e) {
                EntityHost.failed(e);
                return 0f;
            }
        }, forever));
        sbg_senses_host.set_shout(host, MindsAbi.sbg_senses_host_shout.pointer((user, at, player, range) -> EntityHost.answer(() -> {
            AwarenessController a = open(user);
            MemorySegment p = at.reinterpret(24);
            a.shouts.shout(a.self, new Vector3d(p.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), p.getAtIndex(ValueLayout.JAVA_DOUBLE, 1),
                p.getAtIndex(ValueLayout.JAVA_DOUBLE, 2)), player, range);
            return 0;
        }), forever));
        return host;
    }
}
