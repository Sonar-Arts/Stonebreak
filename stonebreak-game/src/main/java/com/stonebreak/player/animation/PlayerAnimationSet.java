package com.stonebreak.player.animation;

import com.openmason.engine.animgraph.AnimGraph;
import com.openmason.engine.character.CharacterDefinition;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rig.Rig;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.Figures;
import com.stonebreak.player.PlayerCharacter;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * What every player's body shares (#457): the player's model and character, and the animation graph its {@code .omchar} names with the clips in its
 * slots. libstonebreak's ({@code sbg_player_graph}, {@code stonebreak/figures.h}), which has the rules. Loaded once, kept until models are reloaded; each
 * body is a {@link PlayerBodyAnimator} over it.
 */
public final class PlayerAnimationSet {

    /** The notify that plants a foot; every other notify name plays the asset's FX/sound event of that name. */
    public static final String FOOTSTEP = "footstep";

    private static volatile PlayerAnimationSet player;

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.MODELS, () -> player = null);
    }

    private final PlayerCharacter character;
    private final MemorySegment graph;
    private final Rig rig;
    private final int has;
    private volatile AnimGraph read;

    /** The player character's set. Any thread. */
    public static PlayerAnimationSet player() {
        PlayerAnimationSet s = player;
        if (s == null) {
            synchronized (PlayerAnimationSet.class) {
                s = player;
                if (s == null) s = player = new PlayerAnimationSet(PlayerCharacter.get());
            }
        }
        return s;
    }

    private PlayerAnimationSet(PlayerCharacter character) {
        this.character = character;
        MemorySegment of = FiguresAbi.sbg_player_graph_of(Figures.content());
        if (of.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        this.graph = of.reinterpret(Arena.ofAuto(), FiguresAbi::sbg_player_graph_drop);
        this.rig = geometry().rig();
        this.has = GameLibrary.check(FiguresAbi.sbg_player_graph_has(graph));
    }

    /** {@code sbg_player_graph*}. */
    MemorySegment handle() { return graph; }

    public EntityAsset asset() { return character.asset(); }
    public EntityGeometry geometry() { return asset().geometryFor(EntityAsset.DEFAULT_VARIANT); }
    public Rig rig() { return rig; }
    public CharacterDefinition character() { return character.definition(); }

    /** The graph's file as the engine's Java reads it, to look things up in. */
    public AnimGraph graph() {
        AnimGraph g = read;
        if (g == null) read = g = Figures.graph(character().animGraph());
        return g;
    }

    /** Whether any bound clip carries {@link #FOOTSTEP} notifies (else the gait phase plants the feet). */
    public boolean footstepNotifies() { return (has & FiguresAbi.SBG_PLAYER_CLIPS_STEP) != 0; }

    /** Whether its owner can see it in first person: the graph has a layer for it, and every {@code fp_*} slot a clip. */
    boolean firstPerson() { return (has & FiguresAbi.SBG_PLAYER_FIRST_PERSON) != 0; }
}
