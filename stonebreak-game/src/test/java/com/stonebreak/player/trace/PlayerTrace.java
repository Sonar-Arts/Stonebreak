package com.stonebreak.player.trace;

import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.stairs.StairState;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.player.Camera;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.Player;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.rendering.models.entities.HeldItemFrames;
import com.stonebreak.rpg.classes.ClassRegistry;
import com.stonebreak.rpg.classes.TalentPath;
import com.stonebreak.vehicles.Dinghy;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * The local player, which no server ever runs: keys and mouse from a script, frame by frame, at several frame times, over a small
 * course of blocks; where it is, how it looks and feels, and what it tells the server is written down for every frame ({@link TraceText}).
 * {@code PlayerTrace <folder> [course...]} writes {@code player-<course>-<frame time>.txt}.
 *
 * <pre>
 * frame n dt
 * tells CALL arguments                 what would have gone to the server
 * sound METHOD                         a step heard
 * body x y z  vx vy vz  flags state-flags submersion
 * eye x y z yaw pitch fx fy fz #view
 * self health stamina mana  body-yaw head-yaw head-pitch speed swing draw break-progress  aim x,y,z | -  the same seeing water x,y,z | -
 * pose joints #palette #held #first-person          every fourth frame
 * other TYPE x y z vx vy vz health                  who else is there, every fourth frame
 * boat x y z vx vy vz pitch yaw roll  turn of the left oar
 * walked total walked sprinted in-air seconds-in-air
 * </pre>
 */
public final class PlayerTrace {

    /** The floor's top. */
    private static final int Y = 65;
    private static final float[][] FRAMES = {{1f / 30f}, {1f / 60f}, {1f / 144f}, {1f / 50f, 1f / 144f, 1f / 35f, 1f / 90f, 0.1f}};
    private static final String[] FRAME_NAMES = {"30", "60", "144", "uneven"};

    private PlayerTrace() {
    }

    /** While it lasts: the keys held (WASD as on the keyboard, J jump, R sprint, C crouch, B break) and how fast the view turns, degrees a second. */
    private record Leg(float seconds, String keys, float turn, float tilt) {}

    /** Something done once, {@code at} seconds in. */
    private record Act(float at, Consumer<TraceGame> what) {}

    /** A course: its blocks, where the player starts and looks, and what it does. */
    private static final class Course {
        final String name;
        Consumer<TraceGame> blocks = g -> { };
        /** What else moves, before the player does. */
        Consumer<TraceGame> each = g -> { };
        Vector3d start = new Vector3d(0.5, Y, 0.5);
        float yaw;
        float pitch;
        final List<Leg> legs = new ArrayList<>();
        final List<Act> acts = new ArrayList<>();

        Course(String name) {
            this.name = name;
        }

        Course blocks(Consumer<TraceGame> blocks) {
            this.blocks = blocks;
            return this;
        }

        Course each(Consumer<TraceGame> each) {
            this.each = each;
            return this;
        }

        Course from(double x, double y, double z, float yaw, float pitch) {
            start = new Vector3d(x, y, z);
            this.yaw = yaw;
            this.pitch = pitch;
            return this;
        }

        Course go(float seconds, String keys) {
            return go(seconds, keys, 0f, 0f);
        }

        Course go(float seconds, String keys, float turn, float tilt) {
            legs.add(new Leg(seconds, keys, turn, tilt));
            return this;
        }

        Course at(float seconds, Consumer<TraceGame> what) {
            acts.add(new Act(seconds, what));
            return this;
        }
    }

    public static void main(String[] args) throws Exception {
        Path folder = Files.createDirectories(Path.of(args[0]));
        com.stonebreak.mobs.sbe.SbeEntityRegistry.scanAndLoad(); // hits are tried on the models
        List<String> wanted = Arrays.asList(args).subList(1, args.length);
        for (Course course : courses()) {
            if (!wanted.isEmpty() && !wanted.contains(course.name)) continue;
            for (int i = 0; i < FRAMES.length; i++) {
                Path file = folder.resolve("player-" + course.name + "-" + FRAME_NAMES[i] + ".txt");
                try (BufferedWriter out = Files.newBufferedWriter(file)) {
                    run(course, FRAMES[i], new TraceText(out));
                }
            }
            System.out.println("traced " + course.name);
        }
        System.exit(0);
    }

    private static void run(Course course, float[] frames, TraceText out) throws Exception {
        try (TraceGame g = new TraceGame(out)) {
            fill(g, -24, -3, -24, 64, -1, 24, BlockType.STONE);
            course.blocks.accept(g);
            Player p = g.player;
            p.setPosition(course.start);
            p.getCamera().setYaw(course.yaw);
            p.getCamera().setPitch(course.pitch);
            List<Act> acts = new ArrayList<>(course.acts);
            float length = 0f;
            for (Leg leg : course.legs) length += leg.seconds;
            float t = 0f;
            boolean crouched = false, dodged = false;
            for (int n = 0; t < length; n++) {
                float dt = frames[n % frames.length];
                t += dt;
                g.frame(dt);
                out.line("frame").add(n).add(dt).end();
                Leg leg = legAt(course, t);
                while (!acts.isEmpty() && acts.getFirst().at <= t) {
                    out.line("act").add(course.acts.size() - acts.size()).end();
                    acts.removeFirst().what.accept(g);
                }
                p.getCamera().processMouseMovement(leg.turn * dt, leg.tilt * dt);
                keys(p, leg.keys, crouched, dodged);
                crouched = leg.keys.contains("C");
                dodged = leg.keys.contains("X");
                course.each.accept(g);
                p.update();
                g.entities.update(dt);
                write(g, out, n);
            }
            Vector3d a = p.getPosition();
            out.line("walked").add(p.getStats().getTotalDistance()).add(p.getStats().getDistanceWalked()).add(p.getStats().getDistanceSprinted())
                .add(p.getStats().getDistanceInAir()).add(p.getStats().getTimeInAir()).end();
            out.line("end").add(a).end();
            cells(g, out);
        }
    }

    private static Leg legAt(Course course, float t) {
        float end = 0f;
        for (Leg leg : course.legs) {
            end += leg.seconds;
            if (t <= end) return leg;
        }
        return course.legs.getLast();
    }

    /** As {@code GameplayKeyHandler} hands them on. */
    private static void keys(Player p, String keys, boolean crouched, boolean dodged) {
        boolean w = keys.contains("W"), s = keys.contains("S"), a = keys.contains("A"), d = keys.contains("D");
        boolean jump = keys.contains("J"), sprint = keys.contains("R"), crouch = keys.contains("C");
        if (p.getRiding().isCaptive()) {
            if (sprint) p.getConstrained().refuses(p);
            p.stopBreakingBlock();
            return;
        }
        if (p.getRiding().isRiding()) {
            p.getRiding().setKeys(w, s, a, d);
            if (sprint) p.getRiding().requestDismount(p);
            return;
        }
        if (keys.contains("X") && !dodged) p.tryDodge(w, s, a, d);
        if (crouch && !crouched && !p.isFlying()) p.getStealth().toggle(p);
        if (!p.isAbilityMovementLocked()) p.processMovement(w, s, a, d, jump, sprint, crouch);
        if (p.isFlying()) {
            if (jump) p.processFlightAscent(sprint);
            if (crouch) p.processFlightDescent(sprint);
        }
        if (keys.contains("B")) p.startBreakingBlock();
        else p.stopBreakingBlock();
    }

    private static void write(TraceGame g, TraceText out, int n) {
        Player p = g.player;
        int flags = 0;
        boolean[] is = {p.isOnGround(), p.isFlying(), p.isInWater(), p.isPhysicallyInWater(), p.justEnteredWaterThisFrame(), p.isSprinting(), p.isAttacking(),
            p.isDrawingBow(), p.isSpectator(), p.isDead(), p.isThirdPerson(), p.getStealth().isStealthed(), p.getStealth().isEntering(),
            p.getDodge().isInvincible(), p.isAbilityMovementLocked(), p.getRiding().isRiding(), p.getRiding().isCaptive(), p.isPlayerInsideSolidBlock()};
        for (int i = 0; i < is.length; i++) if (is[i]) flags |= 1 << i;
        out.line("body").add(p.getPosition()).add(p.getVelocity()).add(flags).add(p.stateFlags()).end();
        Camera c = p.getCamera();
        out.line("eye").add(c.getPosition()).add(c.getYaw()).add(c.getPitch()).add(c.getFront()).hash(c.getViewMatrix()).end();
        Vector3i aim = p.raycast(), wet = p.getRaycastEngine().raycastIncludingWater();
        out.line("self").add(p.getHealth()).add(p.getStamina()).add(p.getMana()).add(p.getBodyYaw()).add(p.getThirdPersonHeadYaw())
            .add(p.getThirdPersonHeadPitch()).add(p.getHorizontalSpeed()).add(p.getBowDrawProgress()).add(p.getBreakingProgress())
            .add(p.getDodge().getCooldownProgress()).add(p.getStealth().getReentryRemainingFraction()).word(cell(aim)).word(cell(wet)).end();
        if (n % 4 == 0) {
            out.line("pose").hash(p.getBodyAnimator().palette()).hash(HeldItemFrames.of(p, new Matrix4f()));
            var first = p.isThirdPerson() ? null : p.firstPersonPose();
            if (first == null) {
                out.word("-");
            } else {
                first.update(p.getBodyAnimator(), c.getViewMatrix(), new Matrix4f().perspective(1.2f, 1.6f, 0.05f, 1000f));
                out.hash(first.drawPalette()).hash(first.projection()).hash(HeldItemFrames.firstPerson(p, new Matrix4f()));
            }
            out.end();
            for (Entity e : g.entities.getAllEntities()) out.line("other").word(e.getType()).add(e.getPosition()).add(e.getVelocity()).add(e.getHealth()).end();
        }
        Dinghy boat = p.getRiding().getVehicle();
        if (boat != null) out.line("boat").add(boat.getPosition()).add(boat.getVelocity()).add(boat.getRotation()).add(boat.getStroke().extraRotationDeg("oar_l")).end();
    }

    private static String cell(Vector3i v) {
        return v == null ? "-" : v.x + "," + v.y + "," + v.z;
    }

    /** What the player made of the land around it. */
    private static void cells(TraceGame g, TraceText out) {
        for (int y = Y - 4; y < Y + 8; y++) {
            long h = TraceText.START;
            for (int z = -24; z <= 24; z++) for (int x = -24; x <= 24; x++) {
                h = TraceText.mix(h, g.world.getBlockIdAt(x, y, z));
                h = TraceText.mix(h, String.valueOf(g.world.getRawBlockStateAt(x, y, z)).hashCode());
                h = TraceText.mix(h, g.world.getSnowLayers(x, y, z));
            }
            out.line("cells").add(y).hash(h).end();
        }
    }

    /** Both corners in it; heights from the floor's top. */
    private static void fill(TraceGame g, int x0, int y0, int z0, int x1, int y1, int z1, BlockType type) {
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) g.world.setBlockAt(x, Y + y, z, type);
    }

    private static void stairs(TraceGame g, int x, int y, int z, Facing climb) {
        g.world.setBlockAt(x, Y + y, z, BlockType.OAK_STAIRS);
        g.world.setRawBlockStateAt(x, Y + y, z, StairState.climbing(climb));
    }

    private static void snow(TraceGame g, int x, int z, int layers) {
        g.world.setBlockAt(x, Y, z, BlockType.SNOW);
        g.world.getSnowLayerManager().setSnowLayers(x, Y, z, layers);
    }

    private static List<Course> courses() {
        return List.of(
            new Course("walk").go(0.3f, "").go(0.8f, "W").go(1.2f, "WR").go(0.5f, "WA").go(0.5f, "D").go(0.4f, "S").go(0.3f, "WS").go(1f, "W", 90f, 20f)
                .go(2f, "WR", 60f, -30f).go(4f, "WR", 90f, 0f).go(0.7f, ""),

            new Course("steps").from(-12.5, Y, 0.5, 0f, 0f).blocks(g -> {
                for (int i = 0; i < 4; i++) for (int z = -1; z <= 1; z++) {
                    stairs(g, -8 + i, i, z, Facing.EAST);
                    fill(g, -7 + i, i, z, -4, i, z, BlockType.STONE);
                }
                for (int i = 0; i < 8; i++) for (int z = -1; z <= 1; z++) snow(g, 2 + i, z, i + 1);
                fill(g, 12, 0, -1, 13, 0, 1, BlockType.CHEST);
                fill(g, 16, 0, -1, 16, 0, 1, BlockType.PALISADE);
            }).go(6f, "W").go(1.5f, "WR").go(0.6f, "WJ").go(3f, "W").go(3f, "S").go(3f, "SRA"),

            new Course("ledges").from(-6.5, Y, 0.5, 0f, 0f).blocks(g -> {
                fill(g, 0, 0, -3, 5, 0, 3, BlockType.STONE);
                fill(g, 4, 1, -3, 5, 1, 3, BlockType.STONE);
                fill(g, 9, 0, -3, 9, 2, 3, BlockType.STONE);
            }).go(1.05f, "W").go(0.1f, "WJ").go(1.2f, "W").go(0.1f, "WJ").go(1.5f, "W").go(0.2f, "WJ").go(1f, "W").go(1f, "S").go(0.05f, "WRJ").go(2f, "WR").go(3f, "WRJ"),

            new Course("doublejump").from(-6.5, Y, 0.5, 0f, 0f).blocks(g -> {
                g.player.getCharacterStats().setLevel(20);
                g.player.getCharacterStats().acquireFeat("double_jump");
                fill(g, 0, 0, -3, 3, 1, 3, BlockType.STONE);
                fill(g, 8, 2, -3, 14, 2, 3, BlockType.STONE); // a low ceiling
            }).go(0.9f, "W").go(0.1f, "WJ").go(0.2f, "W").go(0.1f, "WJ").go(1f, "W").go(0.1f, "J").go(0.1f, "").go(0.1f, "J").go(1.5f, "W").go(0.1f, "WJ").go(0.2f, "W")
                .go(0.1f, "WJ").go(1.4f, "W").go(2f, "WJ"),

            new Course("falls").from(-6.5, Y + 12, 0.5, 0f, 0f).blocks(g -> {
                fill(g, -8, 11, -1, -5, 11, 1, BlockType.STONE);
                fill(g, 3, -4, -2, 14, -4, 2, BlockType.STONE);
                fill(g, 3, -3, -2, 14, -1, 2, BlockType.WATER);
                fill(g, 0, 12, -1, 2, 12, 1, BlockType.STONE);
            }).go(0.5f, "W").go(2.5f, "").at(3f, g -> g.player.teleport(0.5, Y + 30, 6.5)).go(4f, "")
                .at(7f, g -> { g.player.respawn(); g.player.teleport(2.5, Y + 14, 0.5); }).go(1f, "").go(1.5f, "W").go(3f, "WJ"),

            new Course("slide").from(-6.5, Y, 0.5, 20f, 0f).blocks(g -> {
                fill(g, -8, 0, 3, 8, 2, 3, BlockType.STONE);
                fill(g, 8, 0, -3, 8, 2, 3, BlockType.STONE);
                fill(g, 0, 0, 2, 0, 2, 2, BlockType.STONE);
                g.world.setBlockAt(4, Y, 2, BlockType.CACTUS);
            }).go(3f, "W").go(2f, "WA").go(2f, "WR", -60f, 0f).go(2f, "WJ", 45f, 0f).go(1f, "SD"),

            new Course("swim").from(-4.5, Y, 0.5, 0f, 0f).blocks(g -> {
                fill(g, 0, -7, -4, 12, -1, 4, BlockType.WATER);
                fill(g, -1, -8, -5, 13, -8, 5, BlockType.STONE);
                fill(g, -1, -8, -5, -1, -1, 5, BlockType.STONE);
                fill(g, 13, -8, -5, 13, -1, 5, BlockType.STONE);
                fill(g, -1, -8, -5, 13, -1, -5, BlockType.STONE);
                fill(g, -1, -8, 5, 13, -1, 5, BlockType.STONE);
            }).go(1.6f, "W").go(1.5f, "").go(1f, "C").go(1.5f, "WC", 0f, -20f).go(1f, "").go(2.5f, "J").go(1f, "WJ").go(1f, "WRJ").go(0.1f, "CJ").go(3f, "WRJ").go(3f, "WJ").go(1f, "W").go(1.5f, "WJ").go(0.5f, "W"),

            new Course("current").from(-3.5, Y, 0.5, 0f, 0f).blocks(g -> {
                for (int z = -2; z <= 2; z++) if (z != 0) fill(g, -6, 0, z, 9, 1, z, BlockType.STONE);
                for (int x = -2; x <= 5; x++) {
                    g.world.setBlockAt(x, Y, 0, BlockType.WATER);
                    g.world.setBlockAt(x, Y, 1, BlockType.WATER);
                    g.world.setWaterValueAt(x, Y, 0, x + 3); // runs along +X, thinner and thinner
                    g.world.setWaterValueAt(x, Y, 1, x + 3);
                }
            }).go(2f, "W").go(2f, "").go(1f, "W").go(1f, "S").go(1f, "J").go(1f, "D"),

            new Course("fly").from(-6.5, Y, 0.5, 0f, 0f).blocks(g -> {
                g.player.setFlightEnabled(true);
                fill(g, 4, 0, -3, 4, 5, 3, BlockType.STONE);
            }).go(0.1f, "J").go(0.1f, "").go(0.1f, "J").go(1f, "J").go(1f, "W").go(1.5f, "WR").go(1f, "WC").go(0.5f, "CR").go(0.1f, "J").go(0.1f, "").go(0.1f, "J").go(1f, "")
                .at(7f, g -> g.player.setSpectator(true)).go(3f, "W", 0f, 10f).go(1f, "WJR").at(11f, g -> g.player.setSpectator(false)).go(1.5f, ""),

            new Course("camera").from(0.5, Y, 0.5, 0f, 0f).blocks(g -> {
                fill(g, -2, 0, -2, -2, 3, 3, BlockType.STONE);
                fill(g, -2, 0, 3, 3, 2, 3, BlockType.WOOD_PLANKS);
                fill(g, -2, 3, -2, 1, 3, 3, BlockType.STONE);
                g.world.setBlockAt(2, Y, -1, BlockType.LEAVES);
            }).at(0.2f, g -> g.player.togglePerspective()).go(4f, "", 120f, 15f).go(3f, "WA", 90f, -40f).go(2f, "D", -60f, 30f)
                .at(8f, g -> g.player.togglePerspective()).go(0.5f, ""),

            new Course("doors").from(-3.5, Y, 0.5, 0f, 0f).blocks(g -> {
                for (int i = 0; i < 4; i++) {
                    fill(g, 3 * i, 0, -3, 3 * i, 1, 3, BlockType.STONE);
                    fill(g, 3 * i, 1, 0, 3 * i, 1, 0, BlockType.AIR);
                    g.world.setBlockAt(3 * i, Y, 0, BlockType.OAK_DOOR);
                    g.world.setBlockStateAt(3 * i, Y, 0, new com.stonebreak.blocks.door.DoorState(i % 2 == 0 ? "Closed" : "Open", i < 2 ? Facing.EAST : Facing.NORTH).toStateString());
                }
            }).go(1.5f, "W").at(1.5f, g -> g.world.setBlockStateAt(0, Y, 0, new com.stonebreak.blocks.door.DoorState("Open", Facing.EAST).toStateString())).go(3f, "W")
                .at(4.5f, g -> g.world.setBlockStateAt(6, Y, 0, new com.stonebreak.blocks.door.DoorState("Open", Facing.NORTH).toStateString())).go(3f, "W").go(1f, "S"),

            new Course("knocks").from(-6.5, Y, 0.5, 0f, 0f).blocks(g -> g.player.getInventory().setHotbarSlot(0, new ItemStack(ItemType.SWORD, 1)))
                .go(0.5f, "W").go(1f, "WX").go(0.5f, "W").go(0.2f, "AX").go(1.5f, "A").at(3.7f, g -> g.player.applyKnockback(4f, 5f, -3f)).go(1f, "")
                .at(4.7f, g -> { g.player.damage(4f); g.player.applyKnockback(-6f, 4f, 0f); }).go(1f, "W").at(5.7f, g -> g.player.startAttackAnimation())
                .at(6.2f, g -> g.player.tryStartAttackSwing()).at(6.3f, g -> g.player.tryStartAttackSwing()).go(2f, "W").go(0.2f, "WC").go(2f, "W").go(0.2f, "WC").go(1f, "WR")
                .at(11.1f, g -> g.player.getInventory().setHotbarSlot(0, new ItemStack(ItemType.BOW, 1))).at(11.2f, g -> g.player.startBowDraw()).go(3.5f, "W", 20f, 10f)
                .at(14.6f, g -> g.player.applyServerHealth(0f, 20f, true, true)).go(1f, "W"),

            new Course("builds").from(0.5, Y, 0.5, 0f, -20f).blocks(g -> {
                fill(g, 3, 0, -1, 3, 1, 1, BlockType.DIRT);
                fill(g, 4, 0, -1, 4, 2, 1, BlockType.STONE);
                g.world.setBlockAt(1, Y, 4, BlockType.ROSE);
                g.player.getInventory().setHotbarSlot(0, new ItemStack(ItemType.WOODEN_PICKAXE, 1));
                g.player.getInventory().setHotbarSlot(1, new ItemStack(BlockType.COBBLESTONE, 20));
                g.player.getInventory().setHotbarSlot(2, new ItemStack(BlockType.OAK_STAIRS, 20));
                g.player.getInventory().setHotbarSlot(3, new ItemStack(BlockType.TORCH_PLACED, 20));
                g.player.getInventory().setHotbarSlot(4, new ItemStack(BlockType.SNOW, 20));
                g.player.getInventory().setHotbarSlot(5, new ItemStack(BlockType.OAK_DOOR, 2));
            }).go(4f, "B").go(0.5f, "").go(3f, "B", 0f, 8f).at(7.5f, g -> put(g, 1)).go(0.5f, "", 0f, -20f).at(8f, g -> put(g, 1)).go(0.5f, "", 40f, -60f).at(8.5f, g -> put(g, 2))
                .go(0.5f, "", 60f, 0f).at(9f, g -> put(g, 2)).go(0.5f, "", 60f, 20f).at(9.5f, g -> put(g, 3)).go(0.5f, "", 60f, -20f).at(10f, g -> put(g, 4))
                .at(10.1f, g -> put(g, 4)).at(10.2f, g -> put(g, 4)).go(0.5f, "", 60f, -20f).at(10.5f, g -> put(g, 5)).go(0.5f, "", 90f, -30f)
                .at(11f, g -> put(g, 1)).go(0.5f, "", 0f, -120f).at(11.5f, g -> put(g, 1)).go(0.2f, "J").at(11.7f, g -> put(g, 1)).go(1f, "").go(3f, "B", 15f, 0f),

            new Course("strikes").from(0.5, Y, 0.5, 0f, -25f).blocks(g -> {
                g.player.getInventory().setHotbarSlot(0, new ItemStack(ItemType.SWORD, 1));
                for (int i = 0; i < 3; i++) g.entities.addEntity(new com.stonebreak.mobs.cow.Cow(g.world, new Vector3d(3.5, Y + 0.62, -2 + 2 * i), "Default"));
            }).go(0.5f, "").at(0.5f, PlayerTrace::strike).go(0.7f, "W").at(1.2f, PlayerTrace::strike).go(0.7f, "W", 20f, 0f).at(1.9f, PlayerTrace::strike).go(0.7f, "W", -40f, 0f)
                .at(2.6f, PlayerTrace::strike).go(1.5f, "WA"),

            new Course("casts").from(-6.5, Y, 0.5, 0f, -10f).blocks(g -> {
                fill(g, 6, 0, -3, 6, 3, 3, BlockType.STONE);
                learn(g, "arcanist");
                g.entities.addEntity(new com.stonebreak.mobs.cow.Cow(g.world, new Vector3d(1.5, Y + 0.62, 0.5), "Default"));
            }).at(0.2f, g -> g.player.getArcanistAbilities().tryCastCantrip(g.player)).go(1.5f, "W").at(1.7f, g -> cantrip(g, RuneType.FIRE)).go(2f, "", 20f, 0f)
                .at(3.5f, g -> g.player.getArcanistAbilities().setCantripHeld(false)).at(4f, g -> cantrip(g, RuneType.ELECTRICITY)).go(2f, "S").at(6f, g -> cantrip(g, RuneType.LUMINOSITY))
                .go(2f, "").at(8f, g -> cantrip(g, RuneType.WIND)).go(2f, "WA").at(10f, g -> cantrip(g, RuneType.WATER)).go(2f, "").at(11.5f, g -> g.player.getArcanistAbilities().setCantripHeld(false))
                .at(12f, g -> { g.player.getArcanistAbilities().tryCastSlot(g.player, 0); g.player.getArcanistAbilities().setSlotHeld(0, true); }).go(2f, "W")
                .at(13f, g -> g.player.getArcanistAbilities().releaseHeldKeys())
                .at(14f, g -> { learn(g, "berserker"); g.player.getBerserkerAbilities().tryCastRampage(g.player); }).go(2f, "W")
                .at(16f, g -> g.player.getBerserkerAbilities().tryCastSkullCrusher(g.player, g.player.getRaycastEngine())).go(2f, "W")
                .at(18f, g -> { learn(g, "ranger"); g.player.getRangerAbilities().tryCastSnare(g.player); g.player.getRangerAbilities().tryCastCullingShot(g.player); }).go(2f, "S")
                .at(20f, g -> { learn(g, "rogue"); g.player.getRogueAbilities().tryCastShadowStep(g.player); g.player.getRogueAbilities().tryCastCaltropScatter(g.player); }).go(2f, "WR")
                .at(22f, g -> { learn(g, "illusionist"); g.player.getIllusionistAbilities().tryCastMirroredDeceit(g.player); g.player.getIllusionistAbilities().tryCastFracture(g.player); })
                .go(2f, "WA"),

            new Course("rows").from(-3.5, Y, 0.5, 0f, 0f).blocks(g -> {
                fill(g, -2, -4, -8, 16, -4, 8, BlockType.STONE);
                fill(g, -2, -3, -8, 16, -1, 8, BlockType.WATER);
                fill(g, 8, -3, -1, 9, 1, 1, BlockType.STONE); // a rock in the lake
                Dinghy boat = new Dinghy(g.world, new Vector3d(0.5, Y, 0.5), 270f);
                boat.setNetworkId(21);
                boat.setNetworkShadow(true);
                g.entities.addEntity(boat);
            }).go(0.3f, "").at(0.3f, g -> g.player.getRiding().requestBoard(boat(g))).go(0.3f, "").at(0.5f, g -> boat(g).applyNetworkState("0,0;p" + TraceGame.ME + ";-"))
                .go(2.5f, "W").go(1f, "WA").go(1f, "D").go(1f, "S").go(2f, "WD", 40f, -10f).go(3f, "W").go(0.5f, "").go(0.1f, "R")
                .at(12.2f, g -> boat(g).applyNetworkState("0,0;-;-")).go(2f, "WJ"),

            new Course("carried").from(0.5, Y, 0.5, 0f, 0f).blocks(g -> {
                DireVulture bird = new DireVulture(g.world, new Vector3d(0.5, Y + 2, 0.5));
                bird.setNetworkId(22);
                bird.setNetworkShadow(true);
                g.entities.addEntity(bird);
            }).each(g -> {
                for (var e : g.entities.getEntitiesByType(EntityType.DIRE_VULTURE)) { // rises and turns, as the server's would
                    e.setPosition(e.getPosition().add(0.02, 0.03, 0.01));
                    e.setYaw(e.getYaw() + 1.5f);
                }
            }).go(0.5f, "W").at(0.5f, g -> bird(g).applyNetworkState("fly;p" + TraceGame.ME)).go(3f, "WR", 30f, -20f).at(3.5f, g -> bird(g).applyNetworkState("fly;-")).go(2f, "W"));
    }

    /** Of this class from now on, with both its abilities. */
    private static void learn(TraceGame g, String classId) {
        CharacterStats stats = g.player.getCharacterStats();
        stats.setLevel(40);
        for (String key : List.copyOf(stats.getSpentAbilityCp().keySet())) while (stats.removeRank(key)) { }
        stats.selectClass(classId);
        for (int i = 0; i < 2; i++) {
            for (TalentPath path : ClassRegistry.pathsGranting(classId + ":" + i)) {
                if (!stats.hasAbility(classId + ":" + i)) stats.addRank(path.nodes().getFirst().key());
            }
        }
        g.player.updateDerivedStats();
    }

    private static void cantrip(TraceGame g, RuneType element) {
        g.player.getRunePouch().chooseCantrip(element);
        g.player.getArcanistAbilities().tryCastCantrip(g.player);
        g.player.getArcanistAbilities().setCantripHeld(true);
    }

    private static void put(TraceGame g, int slot) {
        g.player.getInventory().setSelectedHotbarSlotIndex(slot);
        g.player.placeBlock();
    }

    private static void strike(TraceGame g) {
        LivingEntity near = g.player.getRaycastEngine().raycastEntity(g.entities, Player::isCombatTarget);
        if (near != null && g.player.tryStartAttackSwing()) g.player.attackEntity(near);
    }

    private static Dinghy boat(TraceGame g) {
        return (Dinghy) g.entities.getEntitiesByType(EntityType.DINGHY).getFirst();
    }

    private static DireVulture bird(TraceGame g) {
        return (DireVulture) g.entities.getEntitiesByType(EntityType.DIRE_VULTURE).getFirst();
    }
}
