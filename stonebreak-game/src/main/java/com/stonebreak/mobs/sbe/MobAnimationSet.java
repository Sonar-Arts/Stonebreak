package com.stonebreak.mobs.sbe;

import com.openmason.engine.anim.AnimClipDocument;
import com.openmason.engine.animgraph.AnimGraph;
import com.openmason.engine.character.CharacterDefinition;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.Rig;
import com.openmason.engine.rig.RigClip;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_mob_graph_view;
import com.stonebreak.abi.FiguresAbi.sbg_mob_ride;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.Figures;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.player.PlayerCharacter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What every graph-animated mob of one type shares (#460): libstonebreak's ({@code sbg_mob_graph}, {@code stonebreak/figures.h}), which has the rules.
 * Made once per type, kept until models are reloaded; each mob's body is a {@link MobBodyAnimator} over it.
 *
 * <p>A type is graph-animated when it has a {@link MobGraphSpec} ({@link EntityType#graphAnimation()}) and its SBE
 * carries a character ({@code .omchar}, SBE 1.7) naming an {@code animGraph}.
 */
public final class MobAnimationSet {

    private static final Logger LOG = LoggerFactory.getLogger(MobAnimationSet.class);

    /** The graph's montage slot the mob's own one-shot clips play into. */
    public static final String MONTAGE_SLOT = "fullBody";

    private static final Map<EntityType, Optional<MobAnimationSet>> SETS = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.MODELS, SETS::clear);
    }

    private final MobGraphSpec spec;
    private final EntityAsset asset;
    private final MemorySegment graph;
    private final float walkPoint, runPoint, walkNatural, runNatural;
    private final Set<MobBehaviorState> montages = EnumSet.noneOf(MobBehaviorState.class);
    private CharacterDefinition character;
    private AnimGraph read;

    /**
     * The set of {@code type}, or null when the type is not graph-animated. Built on first use (any thread); a type
     * whose graph cannot be built logs why once and keeps its named clips.
     */
    public static MobAnimationSet of(EntityType type) {
        if (type == null || type.graphAnimation() == null) return null;
        return SETS.computeIfAbsent(type, t -> {
            try {
                EntityAsset asset = SbeEntityRegistry.get(t.getSbeObjectId());
                if (asset == null || !asset.hasCharacter()) {
                    LOG.warn("{}: graph animation declared but its SBE carries no character; named clips stay",
                            t.getSbeObjectId());
                    return Optional.empty();
                }
                return Optional.of(new MobAnimationSet(t, asset));
            } catch (RuntimeException e) {
                LOG.error("{}: cannot build its animation graph; named clips stay", t.getSbeObjectId(), e);
                return Optional.empty();
            }
        }).orElse(null);
    }

    /** A set for {@code type} over {@code asset} (which must embed a character naming a graph). Public for tests. */
    public MobAnimationSet(EntityType type, EntityAsset asset) {
        this.spec = type.graphAnimation();
        if (spec == null) throw new IllegalArgumentException(type + " declares no graph animation");
        this.asset = asset;
        try (Scratch s = Scratch.open()) {
            MemorySegment ride = s.bytes(sbg_mob_ride.BYTES);
            sbg_mob_ride.set_clips_of(ride, s.of(spec.clipSource()));
            sbg_mob_ride.set_walk(ride, spec.walkSpeed());
            sbg_mob_ride.set_run(ride, spec.runSpeed());
            MemorySegment made = FiguresAbi.sbg_mob_graph_make(Figures.content(), Figures.of(asset), type.ordinal(), ride);
            if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(asset.objectId() + ": " + GameLibrary.error());
            graph = made.reinterpret(Arena.ofAuto(), FiguresAbi::sbg_mob_graph_drop);
            MemorySegment view = s.bytes(sbg_mob_graph_view.BYTES);
            GameLibrary.check(FiguresAbi.sbg_mob_graph_get(graph, view));
            walkPoint = sbg_mob_graph_view.get_walk_point(view);
            runPoint = sbg_mob_graph_view.get_run_point(view);
            walkNatural = sbg_mob_graph_view.get_walk_natural(view);
            runNatural = sbg_mob_graph_view.get_run_natural(view);
            for (MobBehaviorState state : MobBehaviorState.values()) {
                if ((sbg_mob_graph_view.get_montages(view) & 1 << state.ordinal()) != 0) montages.add(state);
            }
        }
    }

    /** {@code sbg_mob_graph*}. */
    MemorySegment handle() { return graph; }

    public MobGraphSpec spec() { return spec; }
    public EntityAsset asset() { return asset; }
    public Rig rig() { return asset.geometryFor(EntityAsset.DEFAULT_VARIANT).rig(); }

    /** The character as the engine's Java reads it. */
    public synchronized CharacterDefinition character() {
        try {
            if (character == null) character = CharacterDefinition.read(asset.character());
            return character;
        } catch (IOException e) {
            throw new IllegalStateException(asset.objectId() + ": unreadable character definition", e);
        }
    }

    /** The graph's file as the engine's Java reads it, to look things up in. */
    public synchronized AnimGraph graph() {
        if (read == null) read = Figures.graph(character().animGraph());
        return read;
    }

    /** The clip bound to graph slot {@code name} (retargeted at bind time when it comes from a source), or null. */
    public AnimClipDocument slotClip(String name) {
        EntityAsset source = spec.clipSource() == null ? asset : PlayerCharacter.ASSET_ID.equals(spec.clipSource()) ? PlayerCharacter.get().asset()
            : SbeEntityRegistry.get(spec.clipSource());
        RigClip clip = source.clipFor(name);
        return clip == null ? null : clip.document();
    }

    /** The behaviour states that play as montages. */
    public Set<MobBehaviorState> montageStates() { return montages; }

    /** The graph's speed values of its walk and run (the gait blend's first and last samples). */
    public float walkPoint() { return walkPoint; }
    public float runPoint() { return runPoint; }

    /** How fast the walk and run clips carry this body at play rate 1, model units per second. */
    public float walkNatural() { return walkNatural; }
    public float runNatural() { return runNatural; }
}
