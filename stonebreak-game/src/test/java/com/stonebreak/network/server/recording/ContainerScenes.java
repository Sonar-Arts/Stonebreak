package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.network.packet.NetItemStack;
import com.stonebreak.network.packet.player.ConsumeHeldC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S.Action;
import com.stonebreak.network.packet.player.ContainerActionC2S.ContainerKind;
import com.stonebreak.network.packet.player.ContainerActionC2S.Region;
import com.stonebreak.network.packet.player.ContainerViewC2S;
import com.stonebreak.network.packet.player.DropItemC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.InventoryResyncC2S;
import com.stonebreak.network.packet.world.BlockToggleC2S;

import org.joml.Vector3f;

import java.util.List;

/** What players do with things: in chests, furnaces and their own bags, on fires and racks, and with what lies about. */
final class ContainerScenes {

    static final List<Scene> ALL = List.of(new Clicks(), new Chests(), new Furnaces(), new Bags(), new Crumbs(), new Hearth());

    private ContainerScenes() {
    }

    /** One player's clicks in one container. Those of a chest or a furnace are numbered, as a client's are. */
    private record Hands(Stage who, byte kind, int x, int y, int z) {

        static Hands own(Stage who) {
            return new Hands(who, ContainerKind.INVENTORY, 0, 0, 0);
        }

        static Hands chest(Stage who, int dx, int dz) {
            return new Hands(who, ContainerKind.CHEST, who.x0 + dx, who.y0, who.z0 + dz);
        }

        static Hands furnace(Stage who, int dx, int dz) {
            return new Hands(who, ContainerKind.FURNACE, who.x0 + dx, who.y0, who.z0 + dz);
        }

        void send(byte action, byte region, int slot, byte from, int fromSlot, int count, int seq) {
            who.send(new ContainerActionC2S(x, y, z, kind, region, (byte) slot, from, (byte) fromSlot, action, (short) count, action == Action.QUICK_MOVE, seq));
        }

        void click(byte action, byte region, int slot) {
            send(action, region, slot, Region.NONE, -1, 0, kind == ContainerKind.INVENTORY ? 0 : who.seq());
        }

        /** Picks up from one slot and does {@code action} with it in another. */
        void carry(byte from, int fromSlot, byte action, byte to, int toSlot) {
            click(Action.TAKE_ALL, from, fromSlot);
            send(action, to, toSlot, from == Region.PLAYER_HOTBAR || from == Region.PLAYER_MAIN ? from : Region.NONE, fromSlot, 0, kind == ContainerKind.INVENTORY ? 0 : who.seq());
        }

        void toss(int count) {
            send(Action.DROP_CARRIED, Region.PLAYER_HOTBAR, 0, Region.NONE, -1, count, 0);
        }

        void putBack() {
            click(Action.DEPOSIT_CARRIED, Region.PLAYER_HOTBAR, 0);
        }

        void view(boolean open) {
            who.send(new ContainerViewC2S(x, y, z, kind, open));
        }
    }

    /** What a click can name, and a little beyond: every action in every region of every screen, mostly nonsense. */
    private static final class Clicks extends Steps {
        private static final byte[] REGIONS = {-2, Region.NONE, Region.PLAYER_HOTBAR, Region.PLAYER_MAIN, Region.FURNACE_ING, Region.FURNACE_FUEL, Region.FURNACE_OUT, 5, 7, Region.CHEST_SLOTS, Region.EQUIPMENT, 11};

        Clicks() { super("clicks", 1); }

        @Override
        protected void write() {
            step(() -> {
                begin(8, true);
                s.set(x + 2, y, z + 2, BlockType.CHEST);
                s.set(x - 2, y, z + 2, BlockType.FURNACE);
                bag(s, some(BlockType.SAND, 40), some(BlockType.WOOD, 20), some(ItemType.TINKERING_TOOLS, 1), some(ItemType.SWORD, 1), some(ItemType.RAW_BEEF, 9), some(ItemType.STICK, 64),
                    some(ItemType.WOODEN_BUCKET, 3), null, some(BlockType.DIRT, 64), some(BlockType.DIRT, 30), some(ItemType.STICK, 5), some(ItemType.TINKERING_TOOLS, 1));
            });
            for (byte kind : new byte[] {ContainerKind.INVENTORY, ContainerKind.CHEST, ContainerKind.FURNACE, ContainerKind.WORKBENCH}) {
                during(REGIONS.length * 2, i -> {
                    int at = kind == ContainerKind.FURNACE ? x - 2 : x + 2;
                    for (byte action = -1; action <= 15; action++) {
                        int slot = (i * 5 + action * 3 + 3) % 13 - (i == 7 ? 4 : 0);
                        boolean from = (i + action) % 3 == 0;
                        new Hands(s, kind, at, y, z + 2).send(action, REGIONS[i % REGIONS.length], slot, from ? (byte) (i % 2) : Region.NONE, from ? (slot + 4) % 9 : -1,
                            action == 7 && i == 9 ? -1 : action == Action.DROP_CARRIED ? 1 : 0, (i + action) % 5 == 0 ? 0 : s.seq());
                    }
                });
            }
            pause(20);
        }
    }

    /** Two at one chest and one beside it: stacks that go in and out in all ways, lids, and the chest broken while both look into it. */
    private static final class Chests extends Steps {
        private static final byte BAR = Region.PLAYER_HOTBAR, BAG = Region.PLAYER_MAIN, BOX = Region.CHEST_SLOTS;

        Chests() { super("chests", 2); }

        private Hands mine() { return Hands.chest(s, 2, 2); }

        private Hands his() { return Hands.chest(o, 2, 2); }

        @Override
        protected void write() {
            step(() -> {
                begin(14, true);
                s.set(x + 2, y, z + 2, BlockType.CHEST);
                s.set(x - 2, y, z + 2, BlockType.CHEST);
                s.set(x, y, z + 3, BlockType.WORKBENCH);
                bag(s, some(BlockType.COBBLESTONE, 64), some(BlockType.COBBLESTONE, 6), some(ItemType.STICK, 10), some(ItemType.SWORD, 1), some(ItemType.WOODEN_BUCKET, 1, ItemType.BUCKET_STATE_WATER),
                    some(ItemType.WOODEN_BUCKET, 3));
                bag(o, some(ItemType.ARROW, 50), some(ItemType.ARROW, 30), some(BlockType.DIRT, 64));
            });
            step(() -> mine().view(true), () -> his().view(true), () -> Hands.chest(s, -2, 2).view(true), () -> his().view(true), () -> mine().view(false),
                () -> Hands.chest(s, -2, 2).view(false));
            step(() -> new Hands(s, ContainerKind.FURNACE, x + 2, y, z + 2).view(true), () -> new Hands(s, ContainerKind.WORKBENCH, x, y, z + 3).view(true),
                () -> new Hands(s, ContainerKind.CHEST, x, y, z + 3).view(true), () -> new Hands(s, ContainerKind.WORKBENCH, x, y, z + 3).view(false));
            // whole stacks, and what does not fit
            step(() -> mine().carry(BAR, 0, Action.PUT_ALL, BOX, 0), () -> mine().carry(BAR, 1, Action.MERGE, BOX, 0), () -> mine().click(Action.PUT_ALL, BOX, 0),
                () -> mine().click(Action.DROP_ONE, BOX, 1), () -> mine().click(Action.DROP_ONE, BOX, 1), () -> mine().click(Action.DROP_ONE, BOX, 0),
                () -> mine().click(Action.MERGE, BOX, 1),
                () -> mine().click(Action.MERGE, BOX, 1));
            step(() -> mine().click(Action.SPLIT_HALF, BOX, 1), () -> mine().click(Action.SPLIT_HALF, BOX, 1), () -> mine().click(Action.TAKE_ONE, BOX, 1),
                () -> mine().click(Action.TAKE_ONE, BOX, 0),
                () -> mine().click(Action.TAKE_ONE, BOX, 9), () -> mine().click(Action.MERGE, BAG, 3), () -> mine().click(Action.SPLIT_HALF, BAG, 5),
                () -> mine().click(Action.SPLIT_HALF, BAG, 3),
                () -> mine().click(Action.MERGE, BOX, 1));
            // changing places: back to where it came from, where that is taken, and like with like
            step(() -> mine().carry(BAR, 2, Action.SWAP, BOX, 0), () -> {
                mine().click(Action.SPLIT_HALF, BOX, 0);
                mine().send(Action.SWAP, BOX, 1, BAR, 2, 0, s.seq());
            }, () -> mine().click(Action.SWAP, BOX, 1), () -> mine().click(Action.SWAP, BOX, 7), () -> mine().click(Action.SWAP, BAG, 3), () -> mine().putBack());
            // buckets with and without water are two kinds
            step(() -> mine().carry(BAR, 4, Action.MERGE, BAR, 5), () -> mine().click(Action.SWAP, BAR, 5), () -> mine().putBack());
            // two at once, in one tick: who comes first has it
            step(() -> {
                his().carry(BAR, 0, Action.PUT_ALL, BOX, 20);
                mine().click(Action.TAKE_ALL, BOX, 20);
                his().click(Action.TAKE_ALL, BOX, 20);
            }, () -> mine().putBack(), () -> {
                mine().click(Action.QUICK_MOVE, BOX, 0);
                his().click(Action.QUICK_MOVE, BOX, 0);
            });
            step(() -> his().click(Action.QUICK_MOVE, BAR, 1), () -> his().click(Action.QUICK_MOVE, BAR, 2), () -> his().click(Action.QUICK_MOVE, BAR, 7),
                () -> his().click(Action.QUICK_MOVE, BOX, 13));
            // a full one takes what fits and no more
            during(14, i -> {
                s.slot(0, some(BlockType.DIRT, 64));
                s.slot(9, some(BlockType.STONE, 60));
                mine().click(Action.QUICK_MOVE, BAR, 0);
                mine().click(Action.QUICK_MOVE, BAG, 0);
            });
            step(() -> mine().click(Action.QUICK_MOVE, BOX, 2), () -> s.slot(1, some(BlockType.DIRT, 64)), () -> mine().click(Action.QUICK_MOVE, BAR, 1));
            // as much as fits, and nothing where nothing does
            step(() -> bag(s, some(ItemType.STICK, 40), some(ItemType.STICK, 50)), () -> mine().carry(BAR, 0, Action.MERGE, BAR, 1), () -> mine().putBack(), () -> {
                for (int i = 1; i < 36; i++) s.slot(i, i == 30 ? some(BlockType.DIRT, 10) : some(ItemType.SWORD, 1));
                s.slot(0, some(BlockType.DIRT, 64));
            }, () -> mine().click(Action.QUICK_MOVE, BOX, 2), () -> mine().click(Action.QUICK_MOVE, BOX, 2), () -> Hands.own(s).click(Action.QUICK_MOVE, BAR, 0),
            () -> s.slot(30, some(BlockType.DIRT, 10)), () -> Hands.own(s).click(Action.QUICK_MOVE, BAR, 0),
                () -> Hands.own(s).click(Action.QUICK_MOVE, BAR, 0), () -> Hands.own(s).click(Action.QUICK_MOVE, BAR, 3), () -> bag(s, some(ItemType.STICK, 3)));
            // not his to touch: too far, not a chest, out of the world, a slot or a region there is not
            step(() -> Hands.chest(s, 2, 9).click(Action.TAKE_ALL, BOX, 0), () -> new Hands(s, ContainerKind.CHEST, x, y, z + 3).click(Action.TAKE_ALL, BOX, 0),
                () -> new Hands(s, ContainerKind.CHEST, x + 2, 5000, z + 2).click(Action.TAKE_ALL, BOX, 0),
                () -> new Hands(s, ContainerKind.CHEST, x + 2, -5000, z + 2).click(Action.QUICK_MOVE, BAR, 0),
                () -> mine().click(Action.TAKE_ALL, BOX, 27), () -> mine().click(Action.TAKE_ALL, BOX, -1), () -> mine().click(Action.TAKE_ALL, Region.EQUIPMENT, 8),
                () -> mine().click(Action.TAKE_ALL, Region.FURNACE_ING, 0), () -> mine().send(Action.TAKE_ALL, BOX, 3, BOX, 4, 0, s.seq()));
            step(() -> o.at(1.5, 0, 12.5, 90f), () -> his().view(true), () -> his().click(Action.TAKE_ALL, BOX, 1), () -> his().view(false),
                () -> o.at(1.5, 0, 0.5, 90f));
            // old and missing numbers
            step(() -> mine().send(Action.TAKE_ALL, BOX, 1, Region.NONE, -1, 0, 3), () -> mine().send(Action.PUT_ALL, BOX, 25, Region.NONE, -1, 0, 0),
                () -> mine().send(Action.MERGE, BOX, 1, Region.NONE, -1, 0, 0),
                () -> mine().putBack());
            // broken while both look into it, one with something in the hand
            step(() -> mine().view(true), () -> his().view(true), () -> his().click(Action.TAKE_ALL, BOX, 1), () -> s.startBreak(x + 2, y, z + 2));
            pause(40);
            step(() -> s.finishBreak(x + 2, y, z + 2), () -> his().click(Action.PUT_ALL, BOX, 1), () -> mine().view(false), () -> his().putBack());
            pause(30);
            step(() -> o.at(2.5, 0, 2.5, 90f)); // takes what fell out
            pause(60);
            step(() -> o.leave()); // its last look ends with it
            step(() -> Hands.chest(s, -2, 2).view(true));
            pause(10);
        }
    }

    /** Furnaces that are fed, watched, robbed, and broken while they burn. */
    private static final class Furnaces extends Steps {
        private static final byte BAR = Region.PLAYER_HOTBAR, ING = Region.FURNACE_ING, FUEL = Region.FURNACE_FUEL, OUT = Region.FURNACE_OUT;

        Furnaces() { super("furnaces", 2); }

        private Hands one() { return Hands.furnace(s, 2, 2); }

        private Hands two() { return Hands.furnace(s, -2, 2); }

        private Hands his() { return Hands.furnace(o, 2, 2); }

        @Override
        protected void write() {
            step(() -> {
                begin(10, true);
                bag(s, some(BlockType.FURNACE, 2), some(BlockType.SAND, 8), some(BlockType.WOOD, 5), some(BlockType.DIRT, 5), some(ItemType.STICK, 3), some(ItemType.RAW_BEEF, 2), some(BlockType.COBBLESTONE, 3));
                bag(o, some(ItemType.STICK, 9), some(BlockType.SAND, 64), some(BlockType.DIRT, 1));
            }, () -> s.place(x + 2, y, z + 2, BlockType.FURNACE), () -> s.place(x - 2, y, z + 2, BlockType.FURNACE));
            // nothing but fuel burns, nothing but what melts goes in
            step(() -> one().carry(BAR, 3, Action.PUT_ALL, FUEL, 0), () -> one().click(Action.MERGE, ING, 0), () -> one().click(Action.DROP_ONE, FUEL, 0),
                () -> one().click(Action.PUT_ALL, OUT, 0),
                () -> one().click(Action.DROP_ONE, OUT, 0), () -> one().click(Action.SWAP, OUT, 0), () -> one().putBack());
            step(() -> one().carry(BAR, 1, Action.DROP_ONE, ING, 0), () -> one().click(Action.DROP_ONE, ING, 0), () -> one().click(Action.DROP_ONE, ING, 0),
                () -> one().putBack(),
                () -> one().click(Action.TAKE_OUTPUT, OUT, 0), () -> one().click(Action.TAKE_OUTPUT, FUEL, 0));
            step(() -> one().carry(BAR, 2, Action.DROP_ONE, FUEL, 0)); // lit
            pause(3);
            step(() -> one().click(Action.DROP_ONE, FUEL, 0), () -> one().putBack());
            step(() -> his().carry(BAR, 0, Action.SWAP, FUEL, 0), () -> his().putBack(), () -> his().carry(BAR, 2, Action.SWAP, ING, 0), () -> his().putBack());
            step(() -> two().carry(BAR, 5, Action.PUT_ALL, ING, 0), () -> two().carry(BAR, 4, Action.PUT_ALL, FUEL, 0),
                () -> two().click(Action.SPLIT_HALF, FUEL, 0), () -> two().putBack());
            pause(40);
            // somebody who is still making his character hears nothing of it
            Stage[] late = new Stage[1];
            step(() -> {
                late[0] = s.another(true);
                late[0].greet("Late");
            });
            pause(30);
            step(() -> late[0].hangUp());
            pause(120);
            step(() -> one().click(Action.TAKE_OUTPUT, OUT, 0), () -> his().click(Action.TAKE_OUTPUT, OUT, 0), () -> one().click(Action.SWAP, FUEL, 0),
                () -> one().click(Action.TAKE_OUTPUT, OUT, 0),
                () -> one().putBack());
            pause(220);
            step(() -> his().click(Action.TAKE_ONE, OUT, 0), () -> one().click(Action.QUICK_MOVE, OUT, 0), () -> one().click(Action.QUICK_MOVE, OUT, 0),
                () -> his().putBack());
            step(() -> two().click(Action.SPLIT_HALF, OUT, 0), () -> two().putBack(), () -> two().click(Action.QUICK_MOVE, FUEL, 0),
                () -> two().click(Action.QUICK_MOVE, ING, 0), () -> two().click(Action.QUICK_MOVE, BAR, 1));
            step(() -> his().click(Action.QUICK_MOVE, BAR, 1), () -> his().click(Action.TAKE_ALL, ING, 0), () -> his().putBack());
            step(() -> o.at(1.5, 0, 12.5, 90f), () -> Hands.furnace(o, -2, 2).click(Action.TAKE_ALL, ING, 0),
                () -> Hands.furnace(o, -2, 2).carry(BAR, 0, Action.PUT_ALL, FUEL, 0), () -> Hands.furnace(o, -2, 2).putBack());
            step(() -> new Hands(s, ContainerKind.FURNACE, x, y - 1, z).click(Action.TAKE_ALL, FUEL, 0),
                () -> new Hands(s, ContainerKind.FURNACE, x, 9000, z).carry(BAR, 2, Action.PUT_ALL, FUEL, 0), () -> one().putBack());
            // broken while it burns
            step(() -> s.slot(8, some(ItemType.RAW_CHICKEN, 3)), () -> s.slot(7, some(BlockType.WOOD, 3)), () -> two().carry(BAR, 8, Action.PUT_ALL, ING, 0),
                () -> two().carry(BAR, 7, Action.PUT_ALL, FUEL, 0));
            pause(20);
            step(() -> s.startBreak(x - 2, y, z + 2));
            pause(40);
            step(() -> s.finishBreak(x - 2, y, z + 2), () -> two().click(Action.TAKE_ALL, FUEL, 0));
            pause(40);
        }
    }

    /** One's own bag: what is worn, sorted, halved and gathered; given until it is full; thrown away, selected and eaten. */
    private static final class Bags extends Steps {
        private static final byte BAR = Region.PLAYER_HOTBAR, BAG = Region.PLAYER_MAIN, WORN = Region.EQUIPMENT;
        private static final int TRINKET = 8;

        Bags() { super("bags", 2); }

        private Hands mine() { return Hands.own(s); }

        private void eat(Item item) { s.send(new ConsumeHeldC2S(item.getId(), s.seq())); }

        private void drop(Item item, int count) { s.send(new DropItemC2S(item.getId(), count, s.seq())); }

        @Override
        protected void write() {
            step(() -> {
                begin(10, true);
                bag(s, some(ItemType.TINKERING_TOOLS, 1), some(ItemType.SWORD, 1), some(ItemType.TINKERING_TOOLS, 1), some(ItemType.TINKERING_TOOLS, 1), some(BlockType.DIRT, 30), some(BlockType.DIRT, 50),
                    some(ItemType.STICK, 7));
            });
            // trinkets go where trinkets go
            step(() -> mine().click(Action.QUICK_MOVE, BAR, 0), () -> mine().click(Action.QUICK_MOVE, BAR, 2), () -> mine().click(Action.QUICK_MOVE, BAR, 3),
                () -> mine().click(Action.QUICK_MOVE, WORN, TRINKET),
                () -> mine().click(Action.QUICK_MOVE, WORN, TRINKET), () -> mine().carry(BAR, 1, Action.PUT_ALL, WORN, TRINKET),
                () -> mine().click(Action.SWAP, WORN, TRINKET + 1), () -> mine().putBack(),
                () -> mine().click(Action.TAKE_ALL, WORN, TRINKET + 1), () -> mine().click(Action.PUT_ALL, WORN, 0),
                () -> mine().click(Action.PUT_ALL, WORN, TRINKET), () -> mine().click(Action.PUT_ALL, WORN, 12),
                () -> mine().click(Action.PUT_ALL, WORN, TRINKET), () -> mine().click(Action.DROP_ONE, WORN, TRINKET + 1),
                () -> mine().click(Action.SPLIT_HALF, WORN, TRINKET), () -> mine().putBack());
            // gather, sort, move between the two halves of the bag
            step(() -> mine().click(Action.GATHER, BAR, 4), () -> {
                mine().click(Action.TAKE_ALL, BAR, 4);
                mine().click(Action.GATHER, BAR, 4);
                mine().click(Action.GATHER, BAR, 4);
            }, () -> mine().putBack(), () -> mine().putBack(), () -> mine().click(Action.SORT, BAR, 0), () -> mine().click(Action.SORT, BAR, 0));
            step(() -> mine().click(Action.QUICK_MOVE, BAR, 0), () -> mine().click(Action.QUICK_MOVE, BAG, 0), () -> mine().click(Action.QUICK_MOVE, BAG, 26),
                () -> mine().click(Action.QUICK_MOVE, BAR, 9));
            // thrown from the cursor
            step(() -> mine().toss(0), () -> {
                mine().click(Action.TAKE_ALL, BAR, 1);
                mine().toss(2);
            }, () -> mine().toss(0), () -> mine().send(Action.DROP_CARRIED, BAR, 0, Region.NONE, -1, -1, 0), () -> mine().toss(99));
            // hotbar, resync, food: none when full, one that is no food, one not held
            step(() -> s.send(new HotbarSelectC2S(-1)), () -> s.send(new HotbarSelectC2S(9)), () -> s.send(new HotbarSelectC2S(3)),
                () -> s.send(new HotbarSelectC2S(3)), () -> {
                for (int i = 0; i < 9; i++) s.send(new HotbarSelectC2S(i));
            }, () -> s.send(new HotbarSelectC2S(0)), () -> {
                for (int i = 0; i < 5; i++) s.send(new InventoryResyncC2S());
            });
            step(() -> bag(s, some(ItemType.BANANA, 1), some(ItemType.SWORD, 1), some(ItemType.BANANA, 2), some(ItemType.COOKED_BEEF, 5)),
                () -> eat(ItemType.BANANA), () -> s.bite(s.at(4, 0, 0), 12f, 0f),
                () -> eat(ItemType.COOKED_BEEF), () -> eat(ItemType.BANANA), () -> eat(ItemType.BANANA), () -> eat(ItemType.BANANA), () -> eat(ItemType.BANANA),
                () -> s.send(new HotbarSelectC2S(1)),
                () -> eat(ItemType.SWORD), () -> s.send(new HotbarSelectC2S(3)), () -> eat(ItemType.COOKED_BEEF), () -> eat(ItemType.COOKED_BEEF));
            // thrown from the hand: too many, none, unknown, by state
            step(() -> bag(s, some(BlockType.DIRT, 64), some(BlockType.DIRT, 64), some(ItemType.WOODEN_BUCKET, 2), some(ItemType.WOODEN_BUCKET, 1, ItemType.BUCKET_STATE_WATER), some(ItemType.ARROW, 5)),
                () -> drop(BlockType.DIRT, 100), () -> drop(BlockType.DIRT, 65), () -> drop(BlockType.DIRT, 64), () -> drop(BlockType.DIRT, 1),
                () -> drop(ItemType.ARROW, 0), () -> drop(ItemType.ARROW, 6),
                () -> s.send(new DropItemC2S(30_000, 1, s.seq())), () -> s.send(new DropItemC2S(0, 1, s.seq())),
                () -> s.send(new DropItemC2S(new NetItemStack(ItemType.WOODEN_BUCKET.getId(), 1, ItemType.BUCKET_STATE_WATER), s.seq())),
                () -> s.send(new DropItemC2S(new NetItemStack(ItemType.WOODEN_BUCKET.getId(), 1, ItemType.BUCKET_STATE_WATER), s.seq())),
                () -> drop(ItemType.WOODEN_BUCKET, 2));
            step(() -> s.slot(0, some(ItemType.STICK, 64)));
            during(15, i -> drop(ItemType.STICK, 1)); // more than he may in ten seconds
            // given more than there is room for
            step(() -> s.say("/obtain stonebreak:cobblestone 999"), () -> s.say("/obtain stonebreak:sword 40"), () -> s.say("/obtain stonebreak:sword 1"),
                () -> s.say("/obtain stonebreak:cobblestone 999"),
                () -> mine().click(Action.TAKE_ALL, BAR, 2), () -> s.say("/obtain stonebreak:dirt 64"), () -> mine().putBack()); // no place to go back to: it falls
            pause(60);
            step(() -> s.at(2, 0, 0.5, 90f));
            pause(40);
            step(() -> mine().click(Action.SORT, BAR, 0));
            step(() -> Hands.own(o).click(Action.QUICK_MOVE, BAR, 0), () -> Hands.own(o).click(Action.QUICK_MOVE, BAR, 1), () -> o.send(new InventoryResyncC2S()));
            pause(100);
        }
    }

    /** Things on the ground and two who want them: who is nearer, whose bag is full, a stack that only half fits, and one that was thrown just now. */
    private static final class Crumbs extends Steps {

        Crumbs() { super("crumbs", 2); }

        private void lay(double dx, double dz, Item item, int count) {
            s.drop(s.at(dx, 0.2, dz), some(item, count), new Vector3f());
        }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                bag(s);
                bag(o);
                s.at(-5.5, 0, 0.5, 0f);
                o.at(5.5, 0, 0.5, 180f);
            }, () -> lay(0, 0.5, ItemType.STICK, 5), () -> lay(0, 4.5, ItemType.ARROW, 5), () -> lay(0, 8.5, BlockType.DIRT, 1));
            pause(40);
            // both come to the same spot in the same tick
            during(8, i -> {
                s.at(-3.5 + i * 0.5, 0, 0.5, 0f);
                o.at(3.5 - i * 0.5, 0, 0.5, 180f);
            });
            during(8, i -> {
                o.at(3.5 - i * 0.5, 0, 4.5, 180f);
                s.at(-3.5 + i * 0.5, 0, 4.5, 0f);
            });
            // a bag without room, and one with room for three
            step(() -> {
                for (int i = 0; i < 36; i++) s.slot(i, some(ItemType.SWORD, 1));
                for (int i = 0; i < 36; i++) o.slot(i, i == 20 ? some(ItemType.STICK, 61) : some(ItemType.SWORD, 1));
                lay(-6, -6, ItemType.STICK, 5);
            });
            pause(30);
            step(() -> s.at(-6, 0, -6, 0f));
            pause(10);
            step(() -> s.at(0, 0, 0, 0f), () -> o.at(-6, 0, -6, 0f));
            pause(10);
            step(() -> s.slot(4, null), () -> s.at(-6, 0, -6.2, 0f));
            pause(10);
            // one's own throw comes back only after a while; the other one may not have it sooner either
            step(() -> s.slot(4, some(ItemType.BONE, 9)), () -> s.at(0, 0, 0, 0f), () -> o.slot(3, null), () -> o.at(1.5, 0, 0, 0f),
                () -> s.send(new DropItemC2S(ItemType.BONE.getId(), 9, s.seq())));
            during(50, i -> o.at(1.5 + i * 0.06, 0, 0, 0f));
            // one that is dead takes nothing
            step(() -> o.slot(5, null), () -> o.at(8, 0, 0, 0f), () -> o.send(new com.stonebreak.network.packet.player.PlayerLifeC2S(true, o.x(), o.y(), o.z())));
            pause(60);
            step(() -> o.send(new com.stonebreak.network.packet.player.PlayerLifeC2S(false, o.x(), o.y(), o.z())), () -> o.at(8, 0, 0, 0f));
            pause(30);
            step(() -> {
                for (Entity e : List.copyOf(s.entities().getAllEntities())) if (e instanceof ItemDrop d) s.timeLeft(d, 0.2f);
            });
            pause(20);
        }
    }

    /** What is used by a click on the block: fires to cook on, racks to hang food on, ripe and unripe bushes. */
    private static final class Hearth extends Steps {

        Hearth() { super("hearth", 2); }

        private void use(Stage who, int dx, int dz) {
            who.send(new BlockToggleC2S(x + dx, y, z + dz, who.seq()));
        }

        private void hold(Item item, int count) {
            s.slot(0, item == null ? null : some(item, count));
        }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                bag(s, null, some(BlockType.CAMPFIRE, 1), some(BlockType.MEAT_RACK, 1), some(ItemType.BLUEBERRY, 2));
                s.set(x + 1, y - 1, z + 4, BlockType.GRASS);
            }, () -> s.place(x + 2, y, z + 2, BlockType.CAMPFIRE), () -> s.place(x - 2, y, z + 2, BlockType.MEAT_RACK),
            () -> s.place(x + 1, y, z + 4, BlockType.BLUEBERRY_BUSH));
            // cooking: empty-handed, no food, food, until there is no place left
            step(() -> use(s, 2, 2), () -> hold(ItemType.STICK, 3), () -> use(s, 2, 2), () -> hold(ItemType.COOKED_BEEF, 3), () -> use(s, 2, 2),
                () -> hold(ItemType.RAW_BEEF, 2), () -> use(s, 2, 2),
                () -> use(s, 2, 2), () -> hold(ItemType.RAW_CHICKEN, 9), () -> use(s, 2, 2), () -> use(s, 2, 2), () -> use(s, 2, 2), () -> use(s, 2, 2));
            step(() -> o.slot(0, some(ItemType.RAW_MUTTON, 1)), () -> use(o, 2, 2));
            // the rack: whole stacks as far as they fit, and back by one hook
            during(6, i -> {
                hold(ItemType.COOKED_BEEF, i == 2 ? 30 : 64);
                use(s, -2, 2);
            });
            step(() -> hold(null, 0), () -> use(s, -2, 2), () -> use(s, -2, 2), () -> hold(ItemType.STICK, 1), () -> use(s, -2, 2), () -> hold(ItemType.BASS, 1),
                () -> use(s, -2, 2),
                () -> hold(null, 0), () -> use(s, -2, 2), () -> s.slot(0, null), () -> use(s, -2, 2), () -> use(s, -2, 2), () -> s.slot(0, null),
                () -> use(s, -2, 2));
            step(() -> {
                for (int i = 1; i < 36; i++) s.slot(i, some(ItemType.SWORD, 1));
                hold(ItemType.BASS, 9);
            }, () -> use(s, -2, 2), () -> s.slot(20, some(ItemType.BASS, 62)), () -> s.slot(0, some(ItemType.SWORD, 1)), () -> s.send(new HotbarSelectC2S(1)),
            () -> s.slot(1, null), () -> use(s, -2, 2),
                () -> o.slot(0, null), () -> use(o, -2, 2));
            // the bush
            step(() -> use(s, 1, 4),
                () -> s.state(x + 1, y, z + 4, new com.stonebreak.blocks.blueberrybush.BlueberryBushState(com.stonebreak.blocks.blueberrybush.BlueberryBushState.Stage.BERRIES_RIPE, 0).toStateString()),
                () -> use(s, 1, 4), () -> use(o, 1, 4));
            // nothing to use, out of reach, out of the world
            step(() -> use(s, 0, 5), () -> use(s, 1, 11), () -> s.send(new BlockToggleC2S(x, 4000, z, s.seq())));
            pause(200); // some of it is done
            step(() -> s.startBreak(x + 2, y, z + 2), () -> o.slot(1, some(ItemType.BASS, 3)), () -> o.send(new HotbarSelectC2S(1)), () -> use(o, -2, 2));
            pause(40);
            step(() -> s.finishBreak(x + 2, y, z + 2), () -> use(s, 2, 2), () -> s.startBreak(x - 2, y, z + 2));
            pause(40);
            step(() -> s.finishBreak(x - 2, y, z + 2));
            pause(60);
        }
    }
}
