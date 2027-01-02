package com.stonebreak.network.server.recording;

import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.ProtocolVersion;
import com.stonebreak.network.packet.entity.EntityResyncC2S;
import com.stonebreak.network.packet.handshake.KeepAliveC2S;
import com.stonebreak.network.packet.player.CharacterCreationC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.ContainerViewC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.InventoryResyncC2S;
import com.stonebreak.network.packet.player.PlayerAppearanceC2S;
import com.stonebreak.network.packet.player.PlayerLifeC2S;
import com.stonebreak.network.packet.player.PlayerStateC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.player.ViewDistanceC2S;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.CubeAckC2S;
import com.stonebreak.network.packet.world.CubeHashesC2S;
import com.stonebreak.network.packet.world.CubeRequestC2S;
import com.stonebreak.network.packet.world.CubeUnloadC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.network.server.HarnessClient;
import com.stonebreak.network.server.handlers.ServerChunkHandler;
import com.stonebreak.player.appearance.PlayerAppearance;
import com.stonebreak.world.operations.WorldConfiguration;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.UnaryOperator;

/** Who comes and goes, as whom, and what a guest is held to: names, secrets, new characters, silence, the ways he walks and the land he asks for. */
final class GuestScenes {

    static final List<Scene> ALL = List.of(new Callers(), new Newcomers(), new Returns(), new Silence(), new Walks(), new Asks(), new Again());

    private GuestScenes() {
    }

    private static String creation() {
        return new String(HarnessClient.creationJson(), StandardCharsets.UTF_8);
    }

    private static void create(Stage who, String json) {
        who.send(new CharacterCreationC2S(json.getBytes(StandardCharsets.UTF_8)));
    }

    /** More than two: a third and a fourth come in the middle of it. */
    private abstract static class Visited extends Steps {
        protected Stage a, b;

        Visited(String name, int players) { super(name, players); }

        /** {@code a} comes as this one and makes a character, unless there is one for the name. */
        protected final void come(String name) {
            step(() -> {
                a = s.another(true);
                a.greet(name);
            });
            pause(1);
            step(() -> {
                if (a.self().waitingForCharacterCreation()) create(a, creation());
            });
            step(() -> a.arrive());
        }
    }

    /** Callers who are not let in, or not as whom they say: an old client, bad names, the host's name, one that is online, a second handshake; and those who may take a name over. */
    private static final class Callers extends Visited {
        private static final List<String> NAMES = List.of("", " Ann", "Ann ", "An  n", "An/n", "\u00c4nn", "Annabelle_the_very_very_long");

        Callers() { super("callers", 2); }

        @Override
        protected void write() {
            step(() -> begin(10, false));
            step(() -> {
                a = s.another(true);
                a.greet(ProtocolVersion.CURRENT - 1, "Ann", "");
            });
            for (String name : NAMES) step(() -> {
                a = s.another(true);
                a.greet(name);
            });
            pause(3);
            step(() -> {
                a = s.another(true);
                a.greet("Recorder"); // the host's own
            });
            pause(2);
            step(() -> {
                a = s.another(true);
                a.greet(ProtocolVersion.CURRENT, "Second", ""); // he is there, and this one cannot say how he would know
            }, () -> {
                a = s.another(true);
                a.greet(ProtocolVersion.CURRENT, "Second", "not what you gave me");
            });
            pause(3);
            // the same one from another place: the old one is out, and what he still sends counts no more
            step(() -> s.set(x + 1, y, z + 2, BlockType.CHEST), () -> o.slot(0, some(BlockType.DIRT, 30)),
                () -> o.send(new ContainerViewC2S(x + 1, y, z + 2, ContainerActionC2S.ContainerKind.CHEST, true)),
                () -> o.send(new ContainerActionC2S(0, 0, 0, ContainerActionC2S.ContainerKind.INVENTORY, ContainerActionC2S.Region.PLAYER_HOTBAR, (byte) 0, ContainerActionC2S.Action.SPLIT_HALF, (short) 0, false)), () -> {
                    a = s.another(true);
                    a.greet("Second");
                    o.place(x - 1, y, z + 2, BlockType.DIRT);
                    o.say("am I still here");
                });
            pause(2);
            step(() -> a.arrive(), () -> a.place(x - 1, y, z + 2, BlockType.DIRT));
            pause(10);
            // he is hardly in when he is there once more; what he says of his name after the first time nobody hears
            step(() -> a.leave());
            pause(2);
            step(() -> {
                a = s.another(true);
                a.greet("Second");
                a.greet("Third");
            }, () -> {
                b = s.another(true);
                b.greet("Second");
            });
            pause(4);
            step(() -> b.leave());
            pause(3);
            step(() -> {
                a = s.another(true);
                a.greet("Second");
            }, () -> a.hangUp()); // while it is looked up who he is
            pause(5);
            // one whose own line is dead already lets another have his name, secret or not
            come("Ida");
            step(() -> {
                b = s.another(true);
                b.greet(ProtocolVersion.CURRENT, "Ida", "");
                a.hangUp();
            });
            pause(3);
            step(() -> b.hangUp());
            pause(3);
            // inside this process somebody takes a guest's name, and needs no secret; before his handshake nobody listens to him
            come("Cleo");
            pause(5);
            step(() -> {
                b = s.another(false);
                b.say("is anybody there");
                b.stand(x + 3, y, z, 0f);
            }, () -> b.greet("Cleo"), () -> create(b, creation()), () -> b.arrive(), () -> b.say("I am Cleo"), () -> b.greet("Dora"));
            pause(5);
            step(() -> b.leave());
            pause(5);
            // what cannot be read ends it, and what comes after it is nothing
            come("Emil");
            step(() -> a.send(new CubeAckC2S(3, 10, Float.NaN)));
            pause(5);
        }
    }

    /** New characters: what a guest may begin with, and every reason to send him away; a host is not sent away. */
    private static final class Newcomers extends Visited {
        private int number;

        Newcomers() { super("newcomers", 1); }

        private void with(String json, boolean welcome) {
            step(() -> {
                a = s.another(true);
                a.greet("Guest" + number++);
            });
            pause(1);
            step(() -> create(a, json));
            if (!welcome) {
                step(() -> {
                    if (a.isOpen()) a.hangUp(); // why he is refused can be too long to be sent: then he is not sent away either
                });
                return;
            }
            step(() -> a.arrive());
            pause(1);
            step(() -> a.leave());
        }

        private void with(UnaryOperator<String> change, boolean welcome) { with(change.apply(creation()), welcome); }

        private static UnaryOperator<String> field(String name, String value) {
            return json -> json.replaceFirst("\"" + name + "\":(\\[[^\\]]*\\]|\\{[^}]*\\}|\"[^\"]*\"|-?[0-9]+)", "\"" + name + "\":" + value);
        }

        private static UnaryOperator<String> both(UnaryOperator<String> first, UnaryOperator<String> then) { return json -> then.apply(first.apply(json)); }

        @Override
        protected void write() {
            step(() -> {
                number = 1;
                begin(8, false);
            });
            for (String background : List.of("adventurer", "arcane_associate", "mercenary", "tinkerer")) with(field("background", "\"" + background + "\""), true);
            with(both(field("characterClass", "null"), both(field("spentAbilityCp", "{}"), field("classOrder", "[]"))), true);
            with("{\"inventory\":[],\"abilityScores\":[10,10,10,10,10,10]}", true);
            with("{\"abilityScores\":[10,10,10,10,10,10]}", false);
            with("{\"inventory\":[],\"abilityScores\":[8,8,8,8,8,1],\"remainingAp\":40,\"skillLevels\":{\"stealth\":2,\"history\":1},\"acquiredFeats\":[\"double_jump\"]}", true);
            with(json -> json.substring(0, json.length() - 1) + ",\"appearance\":{\"format\":\"omlook\",\"version\":1,\"hat\":\"TOP_HAT\"}}", true);
            with(json -> json.substring(0, json.length() - 1) + ",\"appearance\":" + PlayerAppearance.defaults().withItem("hat", "TOP_HAT").toJson() + "}", true);
            with("", false);
            with("{", false);
            with("{}", false);
            with(field("abilityScores", "[10,10,10,10,10]"), false);
            with(field("abilityScores", "[10,10,10,10,10,ten]"), false);
            with(field("abilityScores", "[10,10,10,10,10,0]"), false);
            with(field("abilityScores", "[10,10,10,10,10,83]"), false);
            with(field("abilityScores", "[30,30,10,10,10,10]"), false);
            with(field("remainingAp", "-1"), false);
            with(field("remainingAp", "82"), false);
            with(field("remainingAp", "1"), false); // one more than there are
            with(field("remainingAp", "99999999999"), false);
            for (String points : List.of("remainingCp", "remainingSp", "remainingFp")) {
                with(field(points, "-1"), false);
                with(field(points, "1001"), false);
                with(field(points, "1000"), true); // that is not for him to say
            }
            with(field("characterClass", "\"wizard\""), false);
            with(field("background", "\"prince\""), false);
            with(field("acquiredFeats", "[\"flying\"]"), false);
            with(field("spentAbilityCp", "{\"berserker:p0:0\":5}"), false);
            with(field("spentAbilityCp", "{\"berserker:p0:0\":-1}"), false);
            with(field("spentAbilityCp", "{\"berserker:p9:0\":1}"), false);
            with(field("classOrder", "[\"monk\"]"), true);
            with(field("skillLevels", "{\"stealth\":4}"), false);
            with(field("skillLevels", "{\"proficiency.ranged\":1}"), true);
            with(field("skillLevels", "{\"proficiency.ranged\":2}"), false);
            // one that says something else while he is asked for a character, and one that goes
            step(() -> {
                a = s.another(true);
                a.greet("Slowpoke");
            });
            pause(1);
            step(() -> a.say("wait for me"), () -> a.stand(x, y, z, 0f), () -> a.hangUp());
            // inside this process: whatever it is, he gets in
            step(() -> {
                a = s.another(false);
                a.greet("Visitor");
            }, () -> create(a, "{\"abilityScores\":[90]}"), () -> a.arrive(), () -> create(a, creation()));
            pause(5);
        }
    }

    /** A guest who leaves in all kinds of states and finds himself as he was. */
    private static final class Returns extends Visited {

        Returns() { super("returns", 1); }

        private void pick(byte action, byte region, int slot) {
            a.send(new ContainerActionC2S(0, 0, 0, ContainerActionC2S.ContainerKind.INVENTORY, region, (byte) slot, action, (short) 0, false));
        }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                s.pond(4, 4, 10, 10, 2);
                s.set(x - 3, y, z + 2, BlockType.BED);
                s.send(new TimeSetC2S(14_000));
            });
            come("Bea");
            // with a stack in the hand, something worn, another slot, hurt, dressed otherwise, somewhere else
            step(() -> bag(a, some(ItemType.TINKERING_TOOLS, 1), some(ItemType.WOODEN_BUCKET, 3, ItemType.BUCKET_STATE_WATER), some(BlockType.DIRT, 64), some(BlockType.DIRT, 9)), () -> pick(ContainerActionC2S.Action.QUICK_MOVE, ContainerActionC2S.Region.PLAYER_HOTBAR, 0),
                () -> a.send(new HotbarSelectC2S(3)), () -> a.say("/level 6"), () -> a.bite(a.at(3, 0, 0), 7.25f, 1f),
                () -> a.send(new PlayerAppearanceC2S(a.self().appearance().withItem("hat", "PIRATE_HAT").toBinary(), false)),
                () -> a.stand(x - 4.25, y, z - 3.5, 77f), () -> pick(ContainerActionC2S.Action.SPLIT_HALF, ContainerActionC2S.Region.PLAYER_HOTBAR, 2),
                () -> a.say("/invincible on"), () -> a.leave());
            pause(4);
            come("Bea");
            // a stack in the hand and no place for it
            step(() -> {
                pick(ContainerActionC2S.Action.TAKE_ALL, ContainerActionC2S.Region.PLAYER_HOTBAR, 2);
                for (int i = 0; i < 36; i++) a.slot(i, some(ItemType.SWORD, 1));
            }, () -> a.hangUp());
            pause(20);
            come("Bea");
            // in a boat
            step(() -> s.dinghy(s.at(7, 0.5, 7), 0f));
            pause(5);
            step(() -> a.stand(x + 7.8, y, z + 7, 0f),
                () -> a.send(VehicleActionC2S.on(VehicleActionC2S.BOARD, s.entities().getAllEntities().stream().filter(e -> e instanceof com.stonebreak.vehicles.Dinghy).findFirst().orElseThrow().getNetworkId())), () -> a.leave());
            pause(4);
            come("Bea");
            // asleep, and by the time he is back it is a new day
            step(() -> a.stand(x - 2.5, y + 0.5, z + 2.5, 0f), () -> a.send(new BlockToggleC2S(x - 3, y, z + 2, a.seq())), () -> a.hangUp());
            pause(4);
            come("Bea");
            // dead: he is alive again where everybody begins
            step(() -> a.stand(x - 5, y, z - 5, 0f), () -> a.send(new PlayerLifeC2S(true, 0, 0, 0)), () -> a.leave());
            pause(4);
            come("Bea");
            pause(5);
            // two who leave in the same tick, and one who is back in the tick after
            step(() -> {
                b = s.another(true);
                b.greet("Carl");
            });
            pause(1);
            step(() -> create(b, creation()), () -> b.arrive(), () -> {
                a.leave();
                b.leave();
            }, () -> {
                a = s.another(true);
                a.greet("Bea");
            });
            pause(5);
        }
    }

    /** One who says nothing any more is thrown out; the host may be as silent as he likes. What he answers before that are the wrong numbers. */
    private static final class Silence extends Steps {

        Silence() { super("silence", 2); }

        @Override
        protected boolean answers() { return false; }

        @Override
        protected void write() {
            step(() -> begin(6, false), () -> o.send(new KeepAliveC2S(4711)));
            pause(100);
            step(() -> o.send(new KeepAliveC2S(0)), () -> o.answer(), () -> o.send(new KeepAliveC2S(1)));
            pause(740);
        }
    }

    /** How a guest may move: walking, running, falling, and too far, too fast, too high, nowhere; with cheats, and as the host. */
    private static final class Walks extends Visited {
        private double wx, wy;

        Walks() { super("walks", 2); }

        private void go(double dx, double dy, int flags) {
            wx += dx;
            wy += dy;
            o.move(x + 1.5 + wx, y + wy, z + 0.5, 0f, 0f, flags);
        }

        /** Where the server left him. */
        private void back() {
            wx = o.self().x() - (x + 1.5);
            wy = o.self().y() - y;
        }

        private void odd(double px, double py, double pz, float yaw, float pitch) {
            o.send(new PlayerStateC2S(px, py, pz, yaw, pitch, (short) PlayerStateFlags.ON_GROUND, (byte) 0, 77));
        }

        @Override
        protected void write() {
            step(() -> {
                wx = wy = 0;
                begin(10, false);
            });
            during(10, i -> go(0.22, 0, PlayerStateFlags.ON_GROUND));
            during(10, i -> go(-0.4, 0, PlayerStateFlags.ON_GROUND | PlayerStateFlags.SPRINTING | (i == 5 ? PlayerStateFlags.DODGE_NOISE : 0)));
            during(10, i -> go(0.1, 0, PlayerStateFlags.ON_GROUND | PlayerStateFlags.STEALTHED));
            during(30, i -> go(i < 15 ? 2 : -2, 0, PlayerStateFlags.ON_GROUND)); // as fast as anybody ever is
            during(30, i -> { // and faster, until he may not
                go(i % 20 < 10 ? 4 : -4, 0, PlayerStateFlags.ON_GROUND);
            });
            step(this::back);
            pause(20);
            during(14, i -> go(i == 0 ? 50 : 0.1, 0, PlayerStateFlags.ON_GROUND)); // far away at once, and on from there
            step(this::back);
            pause(20);
            during(16, i -> go(0, 6, PlayerStateFlags.AIRBORNE));
            step(this::back);
            during(4, i -> go(0, -11, PlayerStateFlags.AIRBORNE)); // a fall may be as fast as it likes
            step(() -> go(0, -wy, PlayerStateFlags.ON_GROUND), () -> odd(Double.NaN, y, z, 0f, 0f), () -> odd(x, Double.POSITIVE_INFINITY, z, 0f, 0f),
                () -> odd(x, WorldConfiguration.MIN_Y - 65, z, 0f, 0f), () -> odd(x, 9_500, z, 0f, 0f),
                () -> odd(x, y, z, Float.NaN, 0f), () -> odd(x, y, z, 0f, Float.NEGATIVE_INFINITY), () -> odd(x, y, z, 1e9f, -400f));
            // his life is given back elsewhere, and from there he may go on at once
            step(this::back, () -> o.send(new PlayerLifeC2S(true, 0, 0, 0)), () -> o.send(new PlayerLifeC2S(false, 0, 0, 0)), this::back,
                () -> go(20, 0, PlayerStateFlags.ON_GROUND));
            // with cheats anything goes, and for the host without them
            step(() -> s.send(new CheatsSetC2S(true)), () -> go(40, 30, PlayerStateFlags.FLYING), () -> go(-40, -30, PlayerStateFlags.ON_GROUND),
                () -> s.send(new CheatsSetC2S(false)), () -> s.at(60, 20, -50, 0f), () -> s.at(0.5, 0, 0.5, 0f));
            // somebody who begins far from where he is
            step(() -> {
                a = s.another(true);
                a.greet("Farah");
            });
            pause(1);
            step(() -> create(a, creation()), () -> o.send(new EntityResyncC2S()), () -> a.stand(x + 90, y, z, 0f), () -> a.stand(x + 90, y, z + 1, 0f));
            pause(12);
            step(() -> a.stand(x + 91, y, z, 0f), () -> a.stand(x + 50, y, z, 0f), () -> a.stand(x + 20, y, z, 0f));
            // how far he sees, at the limits
            step(() -> o.send(new ViewDistanceC2S(0, 0)), () -> o.send(new ViewDistanceC2S(100_000, 100_000)), () -> o.send(new ViewDistanceC2S(-3, -3)),
                () -> s.drop(s.at(0, 1, 40), some(ItemType.STICK, 1), null));
            pause(5);
            step(() -> o.send(new ViewDistanceC2S(SceneRecorder.VIEW_CHUNKS, SceneRecorder.VIEW_BLOCKS_UP)));
            pause(10);
        }
    }

    /** The land a guest asks for: again too soon and in time, what he lost, what is air, what is too far, more than he may; slowly; and whether his is still the same. */
    private static final class Asks extends Steps {
        private long cx, cy, cz;

        Asks() { super("asks", 2); }

        private void ask(long... offsets) {
            o.send(new CubeRequestC2S(around(offsets)));
        }

        /** Cubes by where they are from the one the scene is in. */
        private long[] around(long... offsets) {
            long[] out = offsets.clone();
            for (int i = 0; i + 2 < out.length; i += 3) {
                out[i] += cx;
                out[i + 1] += cy;
                out[i + 2] += cz;
            }
            return out;
        }

        private int hash(long dx, long dy, long dz) {
            byte[] bytes = s.world().voxels().encode(cx + dx, cy + dy, cz + dz, CubeWorld.PARTS_NETWORK);
            return bytes == null ? 0 : ServerChunkHandler.crc32c(bytes);
        }

        private void hashes(boolean right) {
            long[] cubes = new long[27 * 3];
            int[] hashes = new int[27];
            for (int i = 0; i < 27; i++) {
                int dx = i % 3 - 1, dz = i / 3 % 3 - 1, dy = i / 9 - 1;
                cubes[i * 3] = dx;
                cubes[i * 3 + 1] = dy;
                cubes[i * 3 + 2] = dz;
                hashes[i] = hash(dx, dy, dz) + (right ? 0 : 1);
            }
            o.send(new CubeHashesC2S(around(cubes), hashes));
        }

        @Override
        protected void write() {
            step(() -> {
                cx = (long) s.x0 >> 5;
                cy = (long) s.y0 >> 5;
                cz = (long) s.z0 >> 5;
                begin(4, false);
            });
            step(() -> ask(0, 0, 0, 1, 0, 0), () -> hashes(false), () -> o.send(new CubeUnloadC2S(around(0, 0, 0, 1, 0, 0, 9, 9, 9))),
                () -> ask(0, 0, 0, 1, 0, 0), () -> ask(0, 0, 0));
            // all of a column is given back: with the first cube comes its record again
            step(() -> o.send(new CubeUnloadC2S(around(0, -1, 0, 0, 0, 0, 0, 1, 0))), () -> ask(0, 0, 0));
            // air high up, twice, and later again; too far, out of the world
            step(() -> ask(0, 9, 0, 2, 9, 0), () -> ask(0, 9, 0), () -> ask(30, 0, 0), () -> ask(0, 1_000, 0, 0, -1_000, 0), () -> ask(2, 0, 0, 2, 0, 1, -2, 0, 0));
            pause(45);
            step(() -> ask(0, 9, 0));
            // what he has taken in, and how much he wants at a time: one is the least
            step(() -> o.send(new CubeAckC2S(40, 900, 0.01f)), () -> ask(2, -1, 0, 2, -1, 1, -2, -1, 0, 2, 1, 0, 2, 1, 1, -2, 1, 0));
            pause(10);
            step(() -> o.send(new CubeAckC2S(3, 10, 1e9f)), () -> o.send(new CubeAckC2S(0, 0, 32f)));
            pause(180);
            // long after: what he says he lost comes again; then whether his land is the server's
            step(() -> ask(0, 0, 0, 1, 0, 0), () -> hashes(true));
            pause(60);
            step(() -> hashes(true), () -> hashes(false));
            pause(45);
            step(() -> hashes(false)); // more than he may have again
            pause(5);
            step(() -> s.set(x, y + 1, z + 2, BlockType.STONE), () -> hashes(false));
            pause(5);
            // lost that his own world differs: everything that lives and lies there, and who there is
            step(() -> s.drop(s.at(2, 1, 2), some(ItemType.STICK, 2), null));
            pause(220);
            step(() -> {
                for (int i = 0; i < 40; i++) o.send(new EntityResyncC2S());
            }, () -> s.send(new EntityResyncC2S()), () -> s.send(new InventoryResyncC2S()));
            // far off and back: what he had of the columns there is forgotten
            step(() -> s.send(new CheatsSetC2S(true)), () -> ask(4, 0, 2, -4, 0, 2, 4, 0, 2), () -> ask(4, 0, 2),
                () -> o.send(new CubeUnloadC2S(around(-4, 0, 2))), () -> o.stand(x + 2_000, y, z, 0f));
            pause(130);
            step(() -> o.at(1.5, 0, 0.5, 0f), () -> ask(0, 0, 0, 1, 1, 1));
            pause(20);
            // thousands that nobody has
            step(() -> o.send(new CubeUnloadC2S(around(0, 0, 0))), () -> o.send(new ViewDistanceC2S(100_000, 64)), () -> {
                for (int p = 0; p < 9; p++) {
                    long[] cubes = new long[1024 * 3];
                    for (int i = 0; i < 1024; i++) {
                        int n = p * 1024 + i;
                        cubes[i * 3] = n % 12 < 6 ? n % 12 + 7 : -n % 12 - 1; // beyond the land there is
                        cubes[i * 3 + 1] = n / 12 / 24 - 14;
                        cubes[i * 3 + 2] = n / 12 % 24 - 12;
                    }
                    ask(cubes);
                }
            }, () -> ask(0, 0, 0));
            pause(230);
            step(() -> ask(0, 0, 0));
            pause(5);
        }
    }

    /** The server is closed and opened again: the blocks, what is in them and on fire, what lies about, the boat, and both players with all they have. */
    private static final class Again extends Steps {

        Again() { super("again", 2); }

        @Override
        protected void write() {
            step(() -> {
                begin(10, true);
                s.send(new TimeSetC2S(24_000L * 3 + 7_000));
                s.say("/pvp on");
                bag(s, some(BlockType.CHEST, 1), some(BlockType.FURNACE, 1), some(BlockType.CAMPFIRE, 1), some(BlockType.MEAT_RACK, 1), some(BlockType.OAK_DOOR, 1), some(ItemType.RAW_BEEF, 9), some(BlockType.WOOD, 9), some(ItemType.BASS, 3), some(BlockType.SNOW, 2));
                bag(o, some(ItemType.SWORD, 1), some(ItemType.WOODEN_BUCKET, 2, ItemType.BUCKET_STATE_WATER));
            }, () -> s.place(x + 1, y, z + 3, BlockType.CHEST), () -> s.place(x + 2, y, z + 3, BlockType.FURNACE),
            () -> s.place(x + 3, y, z + 3, BlockType.CAMPFIRE), () -> s.place(x - 1, y, z + 3, BlockType.MEAT_RACK),
                () -> s.place(x - 2, y, z + 3, BlockType.OAK_DOOR), () -> s.place(x - 3, y, z + 3, BlockType.SNOW));
            step(() -> click(ContainerActionC2S.ContainerKind.CHEST, 1, ContainerActionC2S.Region.PLAYER_HOTBAR, 5, ContainerActionC2S.Action.SPLIT_HALF),
                () -> click(ContainerActionC2S.ContainerKind.CHEST, 1, ContainerActionC2S.Region.CHEST_SLOTS, 11, ContainerActionC2S.Action.PUT_ALL),
                () -> click(ContainerActionC2S.ContainerKind.FURNACE, 2, ContainerActionC2S.Region.PLAYER_HOTBAR, 5, ContainerActionC2S.Action.SPLIT_HALF),
                () -> click(ContainerActionC2S.ContainerKind.FURNACE, 2, ContainerActionC2S.Region.FURNACE_ING, 0, ContainerActionC2S.Action.PUT_ALL),
                () -> click(ContainerActionC2S.ContainerKind.FURNACE, 2, ContainerActionC2S.Region.PLAYER_HOTBAR, 6, ContainerActionC2S.Action.TAKE_ALL),
                () -> click(ContainerActionC2S.ContainerKind.FURNACE, 2, ContainerActionC2S.Region.FURNACE_FUEL, 0, ContainerActionC2S.Action.PUT_ALL),
                () -> s.send(new HotbarSelectC2S(5)), () -> use(3), () -> s.send(new HotbarSelectC2S(7)), () -> use(-1), () -> use(-2));
            step(() -> s.dinghy(s.at(-4, 0.5, -4), 30f), () -> s.drop(s.at(4, 1, -4), some(ItemType.BONE, 5), null),
                () -> s.drop(s.at(5, 1, -2), some(BlockType.DIRT, 1), null), () -> o.at(-4.2, 0, -4.1, 30f), () -> s.bite(s.at(3, 0, 0), 4f, 0f),
                () -> o.say("/level 3"));
            pause(30);
            step(() -> s.restart());
            pause(40);
            step(() -> use(-2), () -> look(), () -> s.at(0.5, 0, 1.5, 90f));
            pause(40);
        }

        private void look() { s.send(new ContainerViewC2S(x + 1, y, z + 3, ContainerActionC2S.ContainerKind.CHEST, true)); }

        private void use(int dx) { s.send(new BlockToggleC2S(x + dx, y, z + 3, s.seq())); }

        private void click(byte kind, int dx, byte region, int slot, byte action) {
            s.send(new ContainerActionC2S(x + dx, y, z + 3, kind, region, (byte) slot, ContainerActionC2S.Region.NONE, (byte) -1, action, (short) 0, false, s.seq()));
        }
    }
}
