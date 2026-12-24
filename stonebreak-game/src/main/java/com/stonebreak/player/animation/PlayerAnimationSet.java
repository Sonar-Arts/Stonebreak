package com.stonebreak.player.animation;

import com.openmason.engine.anim.AnimClipDocument;
import com.openmason.engine.animgraph.AnimGraph;
import com.openmason.engine.animgraph.AnimGraphInstance;
import com.openmason.engine.character.CharacterDefinition;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.mobs.sbe.HostSockets;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rig.Rig;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.stonebreak.player.PlayerCharacter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * What every body of one player model shares (#457): the model, its rig, its character definition, its animation
 * graph ({@code .omanimgraph}, OpenMason #157) and the clips bound to the graph's slots. Loaded once, kept for the
 * process; {@link #newInstance()} makes one graph instance per body ({@link PlayerBodyAnimator}).
 *
 * <p>A graph slot binds the asset's clip of the SAME name (the SBE state name). A slot the asset has no clip for stays
 * unbound and logs once: the graph itself must fall back to clips that exist (OpenMason CLAUDE.md "Animation graph";
 * Java never substitutes clips).
 */
public final class PlayerAnimationSet {

    private static final Logger LOG = LoggerFactory.getLogger(PlayerAnimationSet.class);

    /** Parameter names the game sets (a graph may leave any out). */
    public static final String SPEED = "speed";
    public static final String GROUNDED = "grounded";
    public static final String IN_WATER = "inWater";
    public static final String SEATED = "seated";
    /** Asleep in a bed: the graph's {@code sleep} state lies the body down on the {@code sleeping} clip. */
    public static final String SLEEPING = "sleeping";
    /** Flying (#462): the graph's {@code fly} state hovers on the {@code floating} clip. */
    public static final String FLYING = "flying";
    public static final String CROUCHED = "crouched";
    public static final String ATTACKING = "attacking";
    /** What the hand holds ({@link com.stonebreak.items.held.HeldKind#graphValue()}, #458). */
    public static final String HELD_KIND = "heldKind";
    /** The kind of the current {@link #ATTACKING} action ({@link PlayerPoseInputs#ACTION_SWING} ...). */
    public static final String ACTION = "action";
    /** Bow draw 0..1 (#458). */
    public static final String BOW_DRAW = "bowDraw";
    /** The first-person view layer's weight ({@link PlayerPoseInputs#firstPerson}, #462). */
    public static final String FIRST_PERSON = "firstPerson";
    /**
     * The swing that starts is the combo's second, fourth... ({@link PlayerBodyAnimator}): the punch loops are entered
     * at their left punch ({@code start} 0.455), so fists alternate even when the loop went idle between swings.
     */
    public static final String PUNCH_LEFT = "punchLeft";
    /** Keeps the punch loops playing across repeated swings ({@link PlayerBodyAnimator#ACTION_HOLD_SECONDS}). */
    public static final String ACTION_HOLD = "actionHold";
    /** The walk/run blend whose phase is the gait (footsteps, first-person bob) while clips carry no notifies. */
    public static final String GAIT_NODE = "gait";
    /** The notify that plants a foot; every other notify name plays the asset's FX/sound event of that name. */
    public static final String FOOTSTEP = "footstep";
    /**
     * The head's look target (#460): a model-space point the graph's {@code aim} modifier turns {@code role:head}
     * toward, within the graph's own look limits (yaw x pitch, {@code order: yxz}) unless the character has some.
     */
    public static final String LOOK_AT = "lookAt";
    /** Play rate of the gait clips (#460): 1 for the player; a smaller body sets ground speed / clip speed. */
    public static final String GAIT_RATE = "gaitRate";
    /** Montage slot of the body's left arm: a {@link PlayerGesture}'s body clip plays here, over everything else. */
    public static final String CAST_ARM_SLOT = "castArm";
    /** Montage slot of the first-person view's left arm: a gesture's first-person clip. */
    public static final String FP_CAST_ARM_SLOT = "fpCastArm";

    private static volatile PlayerAnimationSet player;

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.MODELS, () -> player = null);
    }

    private final EntityAsset asset;
    private final EntityGeometry geometry;
    private final Rig rig;
    private final CharacterDefinition character;
    private final AnimGraph graph;
    private final AnimClipDocument[] slotClips;
    private final boolean footstepNotifies;
    final int speed, grounded, inWater, seated, sleeping, flying, crouched, attacking;
    final int heldKind, action, bowDraw;
    final int gaitNode;
    final int headJoint;
    final int lookAt, gaitRate, firstPerson, actionHold, punchLeft;
    /** Montage slots of {@link #CAST_ARM_SLOT} / {@link #FP_CAST_ARM_SLOT} (-1 = the graph has none). */
    final int castArmSlot, fpCastArmSlot;
    /** Per {@link PlayerGesture} (ordinal): its body and first-person clips, null where the asset has none. */
    private final AnimClipDocument[] gestureBody = new AnimClipDocument[PlayerGesture.values().length];
    private final AnimClipDocument[] gestureFirstPerson = new AnimClipDocument[PlayerGesture.values().length];
    /** The head joint's rest position, model space (the look origin before the first pose). */
    final Vector3f headRest = new Vector3f();

    /** The player character's set (SB_Player + the graph its .omchar {@code animGraph} names). Any thread. */
    public static PlayerAnimationSet player() {
        PlayerAnimationSet s = player;
        if (s == null) {
            synchronized (PlayerAnimationSet.class) {
                s = player;
                if (s == null) {
                    PlayerCharacter c = PlayerCharacter.get();
                    String graph = c.definition().animGraph();
                    if (graph == null || graph.isBlank()) {
                        throw new IllegalStateException(PlayerCharacter.ASSET_PATH
                                + ": its character names no animation graph (.omchar animGraph)");
                    }
                    s = player = new PlayerAnimationSet(c.asset(), c.definition(), graph);
                }
            }
        }
        return s;
    }

    /**
     * A set over {@code asset} driven by the game resource graph {@code graphPath} (relative to the resource root).
     * Public for tests that build their own.
     */
    public PlayerAnimationSet(EntityAsset asset, CharacterDefinition character, String graphPath) {
        this.asset = asset;
        this.character = character;
        this.geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        if (geometry == null || geometry.rig() == null) {
            throw new IllegalStateException(asset.objectId() + ": no rigged default geometry");
        }
        this.rig = geometry.rig().rig();
        this.graph = readGraph(graphPath);
        List<String> slots = graph.slots();
        this.slotClips = new AnimClipDocument[slots.size()];
        boolean footsteps = false;
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < slots.size(); i++) {
            byte[] bytes = asset.clipBytesFor(slots.get(i));
            if (bytes == null) {
                missing.add(slots.get(i));
                continue;
            }
            try {
                slotClips[i] = AnimClipDocument.read(bytes);
            } catch (IOException e) {
                throw new IllegalStateException(asset.objectId() + ": clip '" + slots.get(i) + "' does not read", e);
            }
            for (AnimClipDocument.Notify n : slotClips[i].notifies()) {
                footsteps |= FOOTSTEP.equals(n.name());
            }
        }
        if (!missing.isEmpty()) {
            LOG.warn("{}: graph {} slots without a clip (rest pose where used): {}", asset.objectId(), graphPath, missing);
        }
        this.footstepNotifies = footsteps;
        this.speed = graph.param(SPEED);
        this.grounded = graph.param(GROUNDED);
        this.inWater = graph.param(IN_WATER);
        this.seated = graph.param(SEATED);
        this.sleeping = graph.param(SLEEPING);
        this.flying = graph.param(FLYING);
        this.crouched = graph.param(CROUCHED);
        this.attacking = graph.param(ATTACKING);
        this.heldKind = graph.param(HELD_KIND);
        this.action = graph.param(ACTION);
        this.bowDraw = graph.param(BOW_DRAW);
        this.gaitNode = graph.node(GAIT_NODE);
        this.headJoint = rig.headJoint();
        this.lookAt = graph.target(LOOK_AT);
        this.gaitRate = graph.param(GAIT_RATE);
        this.firstPerson = graph.param(FIRST_PERSON);
        this.actionHold = graph.param(ACTION_HOLD);
        this.punchLeft = graph.param(PUNCH_LEFT);
        this.castArmSlot = graph.montageSlot(CAST_ARM_SLOT);
        this.fpCastArmSlot = graph.montageSlot(FP_CAST_ARM_SLOT);
        for (PlayerGesture g : PlayerGesture.values()) {
            gestureBody[g.ordinal()] = optionalClip(asset, g.bodyClip());
            gestureFirstPerson[g.ordinal()] = optionalClip(asset, g.firstPersonClip());
        }
        if (headJoint >= 0) {
            Matrix4f[] world = new Matrix4f[rig.jointCount()];
            for (int i = 0; i < world.length; i++) world[i] = new Matrix4f();
            rig.restWorld(world, null);
            world[headJoint].getTranslation(headRest);
        }
    }

    /** The asset's clip {@code state}, or null when it has none (a gesture then plays nothing). */
    private static AnimClipDocument optionalClip(EntityAsset asset, String state) {
        byte[] bytes = state == null ? null : asset.clipBytesFor(state);
        if (bytes == null) {
            if (state != null) LOG.warn("{}: no clip '{}' (that gesture will not show)", asset.objectId(), state);
            return null;
        }
        try {
            return AnimClipDocument.read(bytes);
        } catch (IOException e) {
            throw new IllegalStateException(asset.objectId() + ": clip '" + state + "' does not read", e);
        }
    }

    /** {@code gesture}'s clip for the body ({@code firstPerson} false) or the first-person view; null = none. */
    public AnimClipDocument gestureClip(PlayerGesture gesture, boolean firstPerson) {
        return (firstPerson ? gestureFirstPerson : gestureBody)[gesture.ordinal()];
    }

    private static AnimGraph readGraph(String path) {
        String resource = path.startsWith("/") ? path : "/" + path;
        try (InputStream in = PlayerAnimationSet.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("animation graph not found: " + resource);
            return AnimGraph.read(in.readAllBytes());
        } catch (IOException e) {
            throw new IllegalStateException("animation graph " + resource + " does not read", e);
        }
    }

    /** A new graph instance with every available slot bound. Owned by the caller (close it). */
    public AnimGraphInstance newInstance() {
        return newInstance(true);
    }

    /**
     * A new graph instance; {@code bindClips} false leaves every slot unbound, so the graph poses the rest pose and
     * only its modifiers move joints (tests that isolate the head look). Owned by the caller (close it).
     */
    public AnimGraphInstance newInstance(boolean bindClips) {
        AnimGraphInstance instance = AnimGraphInstance.create(graph, rig, character);
        for (int i = 0; bindClips && i < slotClips.length; i++) {
            if (slotClips[i] != null) instance.bindSlot(i, slotClips[i]);
        }
        return instance;
    }

    /**
     * Length of the held object's swing loop for a {@code heldKind} (graph param = {@code HeldKind.ordinal}), seconds:
     * the third-person loop of that kind (block 1, tool 2 / item 3, two-handed 5; the first-person loops have the
     * same lengths); 0 for the empty hand, models and the bow (they punch / draw instead).
     */
    public float heldSwingSeconds(int heldKind) {
        String slot = switch (heldKind) {
            case 1 -> "attacking_block";
            case 2, 3 -> "attacking_tool";
            case 5 -> "attacking_tool2";
            default -> null;
        };
        if (slot == null) return 0f;
        int i = graph.slots().indexOf(slot);
        return i < 0 || slotClips[i] == null ? 0f : slotClips[i].header().duration();
    }

    public EntityAsset asset() { return asset; }
    public EntityGeometry geometry() { return geometry; }
    public Rig rig() { return rig; }
    public AnimGraph graph() { return graph; }

    /** The character definition (null for a model without one, e.g. the first-person arm). */
    public CharacterDefinition character() { return character; }

    /**
     * This model's sockets (#459): its OMO attachment points and its character's sockets (which win by name), one
     * native {@link SocketSet} shared with every other body of the model ({@link HostSockets}).
     */
    public SocketSet sockets() {
        return HostSockets.of(asset, EntityAsset.DEFAULT_VARIANT);
    }

    /** Whether any bound clip carries {@link #FOOTSTEP} notifies (else the gait phase plants the feet). */
    public boolean footstepNotifies() { return footstepNotifies; }
}
