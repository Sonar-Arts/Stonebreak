package com.stonebreak.player.trace;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rendering.model.draw.PaletteRemap;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemLookup;
import com.stonebreak.mobs.bass.Bass;
import com.stonebreak.mobs.chicken.Chicken;
import com.stonebreak.mobs.cow.Cow;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goose.Goose;
import com.stonebreak.mobs.sbe.AnimState;
import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.mobs.sbe.EntityAnimResolver;
import com.stonebreak.mobs.sbe.HostSockets;
import com.stonebreak.mobs.sbe.MobStateMapping;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.mobs.sheep.Sheep;
import com.stonebreak.mobs.vestige.Vestige;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.mobs.vulture.VultureChick;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.player.PlayerCharacter;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerGesture;
import com.stonebreak.player.animation.PlayerPoseInputs;
import com.stonebreak.player.appearance.KnownLooks;
import com.stonebreak.player.appearance.PlayerAppearance;
import com.stonebreak.rendering.models.entities.BodySockets;
import com.stonebreak.rendering.models.entities.HeldItemFrames;
import com.stonebreak.rendering.models.entities.SbePoseSolver;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * How bodies are posed on a client: every kind of creature through every state it has, standing, walking and running, and players through
 * what players do, with things in their hands and clothes on. Nothing is drawn. {@code BodyTrace <folder> [name...]} writes
 * {@code body-<name>.txt}; one line for a frame:
 *
 * <pre>
 * state NAME shown clip-name speed
 * mob clip clip-time state-time turn joints #palette  hit-box (6 doubles)
 * sockets #all-of-them  x y z of the first
 * mounts NAME #frame ...
 * player turn head-yaw head-pitch speed joints #palette #morph #held  tip x y z | -  palm x y z  finger x y z
 * clothes NAME #pose ...
 * notify NAME
 * </pre>
 */
public final class BodyTrace {

    private static final float[] FRAMES = {1f / 60f, 1f / 60f, 1f / 144f, 1f / 30f};
    private static final Map<String, Function<TraceGame, LivingEntity>> MOBS = Map.ofEntries(
        Map.entry("cow", g -> new Cow(g.world, at(), "Default")), Map.entry("highland", g -> new Cow(g.world, at(), "Highland")),
        Map.entry("sheep", g -> new Sheep(g.world, at())), Map.entry("chicken", g -> new Chicken(g.world, at())), Map.entry("goose", g -> new Goose(g.world, at())),
        Map.entry("goblin-dagger", g -> goblin(g, MobWeapon.DAGGER, GoblinLoadout.Headwear.BANDANA)),
        Map.entry("goblin-bow", g -> goblin(g, MobWeapon.BOW, GoblinLoadout.Headwear.PIRATE_HAT)),
        Map.entry("goblin-smacker", g -> goblin(g, MobWeapon.PATTY_SMACKER, GoblinLoadout.Headwear.NONE)),
        Map.entry("vestige", g -> new Vestige(g.world, at())), Map.entry("vulture", g -> new DireVulture(g.world, at())),
        Map.entry("chick", g -> new VultureChick(g.world, at())), Map.entry("bass", g -> new Bass(g.world, at())));

    private BodyTrace() {
    }

    private static Vector3d at() {
        return new Vector3d(3.25, 70, -2.5);
    }

    private static Goblin goblin(TraceGame g, MobWeapon weapon, GoblinLoadout.Headwear headwear) {
        return new Goblin(g.world, at(), new GoblinLoadout(weapon, headwear, headwear == GoblinLoadout.Headwear.BANDANA ? "red" : null, true));
    }

    private interface Trace {
        void write(TraceGame g, TraceText out) throws Exception;
    }

    public static void main(String[] args) throws Exception {
        Path folder = Files.createDirectories(Path.of(args[0]));
        SbeEntityRegistry.scanAndLoad();
        List<String> wanted = Arrays.asList(args).subList(1, args.length);
        for (String name : MOBS.keySet().stream().sorted().toList()) run(folder, wanted, name, (g, out) -> mob(g, out, MOBS.get(name).apply(g)));
        run(folder, wanted, "player", BodyTrace::localPlayer);
        for (String held : List.of("bare", "sword", "bow", "staff", "war_axe", "fishing_rod", "torch", "dirt")) {
            run(folder, wanted, "remote-" + held, (g, out) -> {
                // Near enough to be posed every frame; the bare-handed one is far off and is posed less often.
                g.player.setPosition(held.equals("bare") ? new Vector3d(3, 70, 60) : at().add(4, 0, 0));
                remotePlayer(g, out, held.equals("bare") ? null : Objects.requireNonNull(ItemLookup.find(ItemLookup.parseName("stonebreak:" + held)), held));
            });
        }
        System.exit(0);
    }

    private static void run(Path folder, List<String> wanted, String name, Trace trace) throws Exception {
        if (!wanted.isEmpty() && !wanted.contains(name)) return;
        try (BufferedWriter file = Files.newBufferedWriter(folder.resolve("body-" + name + ".txt"))) {
            TraceText out = new TraceText(file);
            try (TraceGame g = new TraceGame(out)) {
                trace.write(g, out);
            }
        }
        System.out.println("traced " + name);
    }

    private static void mob(TraceGame g, TraceText out, LivingEntity mob) throws Exception {
        mob.setNetworkId(5);
        mob.setNetworkShadow(true);
        g.entities.addEntity(mob);
        g.entities.update(0f);
        EntityAsset asset = SbeEntityRegistry.get(mob.getType().getSbeObjectId());
        out.line("model").word(asset.objectId()).word(mob.getTextureVariant()).add(mob.getScale()).add(mob.getLegHeight()).add(mob.limbReach()).end();
        SocketSet sockets = HostSockets.of(asset, mob.getTextureVariant());
        EntityGeometry geometry = asset.geometryFor(mob.getTextureVariant());
        int frame = 0;
        for (MobBehaviorState state : MobBehaviorState.values()) {
            String shown = MobStateMapping.sbeState(mob.getType(), state);
            mob.applyNetworkState(shown);
            out.line("state").word(state).word(shown).word(EntityAnimResolver.sbeState(mob)).word(MobStateMapping.behaviorState(mob.getType(), shown)).end();
            if (state == MobBehaviorState.GRAZING) mob.applyNetworkStatus(0.5f, 1 << StatusEffectType.BLIGHTED.ordinal());
            if (state == MobBehaviorState.FLYING) mob.applyNetworkStatus(0.5f, 0);
            for (float speed : new float[] {0f, 1.5f, 4f}) {
                for (float t = 0f; t < 0.5f; ) {
                    float dt = FRAMES[frame % FRAMES.length];
                    t += dt;
                    g.frame(dt);
                    mob.setYaw(mob.getYaw() + 40f * dt);
                    double yaw = Math.toRadians(mob.getYaw());
                    mob.setPosition(mob.getX() - Math.sin(yaw) * speed * dt, mob.getY(), mob.getZ() - Math.cos(yaw) * speed * dt);
                    g.entities.update(dt);
                    JointPalette posed = mob.posedBody();
                    boolean plain = posed == null;
                    if (plain) { // drawn straight from its clip
                        posed = SbePoseSolver.pose(geometry, asset, AnimState.single(shown, mob.getAI().clipTime()), new Matrix4f(), 0f, 0f, null, new JointPalette());
                    }
                    Entity.BoundingBox hit = mob.getHitBox();
                    out.line("mob").word(plain ? "clip" : mob.graphBody() != null ? "graph" : "faded").add(mob.getClipClock().clipTime()).add(mob.getClipClock().stateTime())
                        .add(mob.getYaw()).add(mob.renderLift()).hash(posed);
                    for (double v : new double[] {hit.minX, hit.minY, hit.minZ, hit.maxX, hit.maxY, hit.maxZ}) out.add(v);
                    out.end();
                    if (++frame % 4 == 0) hangers(out, sockets, mob.mountsIfAny(), posed, SbePoseSolver.baseMatrix(mob.getPosition(), mob.getYaw(), mob.getScale()));
                }
            }
        }
    }

    /** Where the sockets of a pose are, and what hangs on them. */
    private static void hangers(TraceText out, SocketSet sockets, BodyMounts mounts, JointPalette posed, Matrix4f base) {
        if (sockets == null) return;
        long h = TraceText.START;
        Vector3f first = null;
        Matrix4f m = new Matrix4f();
        float[] cells = new float[16];
        for (int i = 0; i < sockets.count(); i++) {
            if (sockets.frame(i, posed, base, base, m) == null) continue;
            if (first == null) first = m.getTranslation(new Vector3f());
            for (float v : m.get(cells)) h = TraceText.mix(h, Float.floatToIntBits(v));
        }
        out.line("sockets").add(sockets.count()).hash(h).add(first).end();
        if (mounts == null || mounts.list().isEmpty()) return;
        List<BodyMounts.Mount> hung = mounts.resolve(sockets, posed, base, base);
        out.line("mounts");
        for (int i = 0; i < hung.size(); i++) out.word(hung.get(i).name()).hash(mounts.frame(i, new Matrix4f()));
        out.end();
    }

    /** What players do, in turn: seconds, flags, speed, gesture. */
    private record Part(float seconds, int flags, float speed, PlayerGesture gesture) {}

    private static List<Part> parts() {
        int ground = PlayerStateFlags.ON_GROUND, air = PlayerStateFlags.AIRBORNE, hit = PlayerStateFlags.ATTACKING;
        PlayerGesture none = PlayerGesture.NONE;
        List<Part> parts = new java.util.ArrayList<>(List.of(new Part(0.6f, ground, 0f, none), new Part(1.5f, ground, 4f, none), new Part(1.2f, ground | PlayerStateFlags.SPRINTING, 6f, none),
            new Part(0.1f, ground | hit | PlayerStateFlags.SWING, 4f, none), new Part(0.5f, ground | hit, 0f, none), new Part(0.5f, ground, 0f, none),
            new Part(0.3f, ground | hit | PlayerStateFlags.actionBits(PlayerStateFlags.ACTION_USE), 0f, none), new Part(0.3f, ground | hit | PlayerStateFlags.actionBits(PlayerStateFlags.ACTION_PLACE), 0f, none),
            new Part(0.8f, ground | hit | PlayerStateFlags.actionBits(PlayerStateFlags.ACTION_EAT), 0f, none),
            new Part(1f, air, 3f, none), new Part(0.5f, ground, 0f, none), new Part(1f, air | PlayerStateFlags.PARTIALLY_IN_WATER, 2f, none),
            new Part(1f, air | PlayerStateFlags.PARTIALLY_IN_WATER | PlayerStateFlags.SWIMMING, 2f, none), new Part(1f, ground | PlayerStateFlags.STEALTHED, 1.5f, none),
            new Part(0.8f, air | PlayerStateFlags.FLYING, 7f, none), new Part(1.5f, ground | PlayerStateFlags.DRAWING_BOW, 0f, none), new Part(0.5f, ground, 2f, none),
            new Part(0.8f, ground | hit | PlayerStateFlags.MINING, 0f, none)));
        for (PlayerGesture gesture : PlayerGesture.values()) parts.add(new Part(0.5f, ground, parts.size() % 2 * 3f, gesture));
        return parts;
    }

    private static void remotePlayer(TraceGame g, TraceText out, Item held) throws Exception {
        PlayerAppearance look = PlayerAppearance.defaults();
        KnownLooks.put(9, look);
        RemotePlayer p = new RemotePlayer(g.world, at(), 9, "another");
        p.setHeldItem(held);
        out.line("look").word(look.toJson()).word(PlayerCharacter.get().asset().objectId()).add(PlayerCharacter.get().eyeHeight()).add(PlayerCharacter.get().hipHeight())
            .add(PlayerCharacter.get().height()).add(PlayerCharacter.get().width()).end();
        double x = 3.25, z = -2.5;
        float yaw = 10f;
        int frame = 0;
        for (Part part : parts()) {
            out.line("state").word(part.flags).word(part.gesture).add(part.speed).end();
            p.setGesture(part.gesture);
            for (float t = 0f; t < part.seconds; ) {
                float dt = FRAMES[frame % FRAMES.length];
                t += dt;
                g.frame(dt);
                yaw += 50f * dt;
                x += Math.cos(Math.toRadians(yaw)) * part.speed * dt;
                z += Math.sin(Math.toRadians(yaw)) * part.speed * dt;
                p.applyNetworkState(x, 70, z, yaw, (float) (40 * Math.sin(frame * 0.05)));
                p.setStateFlags((short) part.flags);
                p.updateClientVisuals(dt);
                PlayerBodyAnimator body = p.bodyAnimator();
                out.line("player").add(p.getBodyYaw()).add(p.getHeadYaw()).add(p.getHeadPitch()).add(p.getHorizontalSpeed()).word(p.heldItemState())
                    .hash(body == null ? null : body.palette());
                if (body != null) out.hash(body.morphWeights()).hash(HeldItemFrames.of(p, new Matrix4f()));
                out.end();
                if (++frame % 4 != 0 || body == null) continue;
                out.line("hand");
                for (String point : List.of(HeldItemFrames.TIP, HeldItemFrames.FLAME, HeldItemFrames.HEAD)) out.add(HeldItemFrames.point(p, point, new Vector3d()));
                out.add(BodySockets.leftPalm(p, 0.05, new Vector3d())).add(BodySockets.leftHand(p, 0.5, 0.05, 0.02, new Vector3d()));
                BodySockets.LeftArm arm = BodySockets.leftArm(p);
                if (arm != null) out.add(arm.shoulder()).add(arm.elbow()).add(arm.wrist()).add(arm.tip());
                out.end();
                Matrix4f base = SbePoseSolver.baseMatrix(p.getPosition(), p.getBodyYaw(), p.getScale());
                hangers(out, HostSockets.of(body.set().asset(), EntityAsset.DEFAULT_VARIANT), p.lookMounts(), body.palette(), base);
                clothes(out, p.lookMounts(), body);
            }
            if (part.seconds == 1.2f) { // other clothes from here on
                PlayerAppearance other = look;
                for (String slot : List.of("hat", "jacket")) {
                    if (look.items().containsKey(slot)) other = other.withItem(slot, slot.equals("jacket") ? "none" : "TOP_HAT");
                }
                KnownLooks.put(9, other);
                out.line("look").word(other.toJson()).end();
            }
        }
        p.onRemovedFromWorld();
        KnownLooks.forget(9);
    }

    private static void clothes(TraceText out, BodyMounts mounts, PlayerBodyAnimator body) {
        if (mounts == null) return;
        out.line("clothes").word(new java.util.TreeSet<>(mounts.hiddenGroups()));
        for (BodyMounts.Garment garment : mounts.garments()) {
            JointPalette pose = new JointPalette();
            boolean fits = PaletteRemap.between(garment.asset().geometryFor(garment.variant()).rig(), body.set().asset().geometryFor(EntityAsset.DEFAULT_VARIANT).rig())
                .apply(body.palette(), pose);
            out.word(garment.name()).hash(fits ? pose : null);
        }
        out.end();
    }

    /** The player's own animator alone, with what only the local player has: seats, beds, the first person, near and far. */
    private static void localPlayer(TraceGame g, TraceText out) {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerPoseInputs in = new PlayerPoseInputs();
            PlayerBodyAnimator.Events events = new PlayerBodyAnimator.Events() {
                @Override
                public void footstep() {
                    out.line("notify").word("footstep").end();
                }

                @Override
                public void event(String name) {
                    out.line("notify").word(name).end();
                }
            };
            int frame = 0;
            for (int round = 0; round < 6; round++) {
                out.line("round").add(round).end();
                for (Part part : parts()) {
                    for (float t = 0f; t < part.seconds; ) {
                        float dt = FRAMES[frame % FRAMES.length];
                        t += dt;
                        in.set((short) part.flags, part.speed, round == 1, (float) (70 * Math.sin(frame * 0.03)), (float) (45 * Math.cos(frame * 0.05)));
                        in.held(round, round == 5 ? Math.min(1f, t) : 0f);
                        in.gesture = part.gesture;
                        in.sleeping = round == 2;
                        in.firstPerson = round == 3 ? 1f : 0f;
                        boolean posed = body.update(dt, in, round == 4 ? PlayerBodyAnimator.intervalFor(40 * 40) : 1, events);
                        out.line("own").add(posed).add(in.gaitRate).hash(body.palette()).hash(body.morphWeights()).end();
                        frame++;
                    }
                }
            }
        }
    }
}
