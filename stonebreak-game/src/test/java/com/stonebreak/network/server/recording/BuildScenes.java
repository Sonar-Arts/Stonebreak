package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.door.DoorState;
import com.stonebreak.blocks.palisade.PalisadeState;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.SnowLayerC2S;
import com.stonebreak.world.operations.WorldConfiguration;

import java.util.List;

/** What players do to blocks: put down in every way that leaves a mark on them, broken sooner or later, used, filled and emptied, by one and by two at once. */
final class BuildScenes {

    static final List<Scene> ALL = List.of(new Placed(), new Halves(), new Broken(), new Used(), new Buckets(), new Layers(), new AtOdds(), new Floods());

    private BuildScenes() {
    }

    /** An edit as a client sends it: the block, what it saw there before, and how it says the block stands. */
    private static void edit(Stage who, int x, int y, int z, BlockType now, BlockType before, String state) {
        who.send(new BlockChangeC2S(x, y, z, (short) now.getId(), (short) before.getId(), state, who.seq()));
    }

    private static void put(Stage who, int x, int y, int z, BlockType block, String state) {
        edit(who, x, y, z, block, BlockType.AIR, state);
    }

    private static void toggle(Stage who, int x, int y, int z) {
        who.send(new BlockToggleC2S(x, y, z, who.seq()));
    }

    /** One of each kind that stands somehow, from all four sides, with what the client says of it and without; what has to have the right ground; and what is refused. */
    private static final class Placed extends Steps {
        private static final List<String> FACING = List.of("OAK_STAIRS", "FURNACE", "CHEST", "BEDROLL", "STONE_BRICK_CORNER_WALL", "OAK_DOOR", "PALISADE", "LIMESTONE_STALAGMITE");

        Placed() { super("placed", 2); }

        /** With so many in the hand, whatever it is. */
        private void put(int dx, int dy, int dz, BlockType block, String state) {
            s.slot(0, some(block, 2));
            BuildScenes.put(s, x + dx, y + dy, z + dz, block, state);
        }

        @Override
        protected void write() {
            step(() -> {
                begin(14, true);
                s.fill(-8, -1, -8, 8, -1, -6, BlockType.GRASS);
                s.fill(-8, -1, -5, 8, -1, -5, BlockType.TILLED_DIRT);
                s.fill(-8, -1, -4, 8, -1, -4, BlockType.SAND);
                bag(s);
            });
            // by how the placer looks: nothing is said
            during(FACING.size() * 4, i -> {
                s.at(0.5, 0, 0.5, i % 4 * 90f + 5f);
                put(-4 + i / 4, 0, 2 + i % 4, block(FACING.get(i / 4)), "");
            });
            // the client says it, rightly or not
            step(() -> put(5, 0, 2, BlockType.OAK_STAIRS, "^facing=WEST"), () -> put(5, 0, 3, BlockType.OAK_STAIRS, "^facing=UPWARD"),
                () -> put(5, 0, 4, BlockType.OAK_DOOR, new DoorState("Closed", com.openmason.engine.model.Facing.EAST).toStateString()),
                () -> put(5, 0, 5, BlockType.OAK_DOOR, new DoorState("Open", com.openmason.engine.model.Facing.SOUTH).toStateString()),
                () -> put(6, 0, 2, BlockType.PALISADE, new PalisadeState(com.openmason.engine.model.Facing.EAST).toStateString()),
                () -> put(6, 0, 3, BlockType.PALISADE, "palisade:nonsense"),
                () -> put(6, 0, 4, BlockType.LIMESTONE_STALAGMITE, "stalagmite:size=3;hanging=true;facing=WEST"),
                () -> put(6, 0, 5, BlockType.LIMESTONE_STALAGMITE, "Stalagmite2"),
                () -> put(4, 0, 2, BlockType.DIRT, "^facing=WEST"), () -> put(4, 0, 3, BlockType.LEAVES, ""), () -> put(4, 0, 4, BlockType.WOOD, "a word"));
            // a door stands on the side its placer came from
            List<int[]> around = List.of(new int[] {2, 0}, new int[] {-2, 0}, new int[] {0, 2}, new int[] {0, -2});
            during(around.size(), i -> {
                s.at(0.5, 0, -1.5, 0f);
                put(around.get(i)[0], 0, -2 + around.get(i)[1], BlockType.OAK_DOOR, "");
            });
            step(() -> {
                s.fill(-2, 0, -4, 2, 0, 0, BlockType.AIR);
                s.at(0.5, 0, 0.5, 90f);
            });
            // torches: on the floor, on all sides of a block, on nothing, on what holds none, without a word
            step(() -> s.set(x - 5, y + 1, z + 4, BlockType.STONE));
            List<int[]> sides = List.of(new int[] {0, 1, 0}, new int[] {1, 0, 0}, new int[] {-1, 0, 0}, new int[] {0, 0, 1}, new int[] {0, 0, -1}, new int[] {0, -1, 0});
            during(sides.size(), i -> {
                int[] n = sides.get(i);
                put(-5 + n[0], 1 + n[1], 4 + n[2], BlockType.TORCH_PLACED, i == 5 ? "torch:down" : TorchState.forPlacementNormal(n[0], n[1], n[2]).toStateString());
            });
            step(() -> put(-3, 2, 0, BlockType.TORCH_PLACED, TorchState.forPlacementNormal(0, 1, 0).toStateString()),
                () -> put(-2, 0, 0, BlockType.TORCH_PLACED, ""), () -> put(-1, 0, 1, BlockType.TORCH_PLACED, TorchState.forPlacementNormal(0, 1, 0).toStateString()),
                () -> s.slot(0, some(com.stonebreak.blocks.torch.TorchBlock.item(), 2)),
                () -> BuildScenes.put(s, x + 1, y, z + 1, BlockType.TORCH_PLACED, TorchState.forPlacementNormal(0, 1, 0).toStateString()),
                () -> s.slot(1, some(com.stonebreak.blocks.torch.TorchBlock.item(), 2)), () -> s.slot(0, some(BlockType.TORCH_PLACED, 1)),
                () -> BuildScenes.put(s, x + 2, y, z + 1, BlockType.TORCH_PLACED, TorchState.forPlacementNormal(0, 1, 0).toStateString()),
                () -> BuildScenes.put(s, x + 3, y, z + 1, BlockType.TORCH_PLACED, TorchState.forPlacementNormal(0, 1, 0).toStateString()),
                () -> s.slot(1, null));
            // what grows, on right and wrong ground; seeds and berries are another thing than what they become
            step(() -> s.at(0.5, 0, -2.5, 270f));
            List<BlockType> plants = List.of(BlockType.OAK_SAPLING, BlockType.PINE_SAPLING, BlockType.BLUEBERRY_BUSH, BlockType.WHEAT_CROP, BlockType.ROSE, BlockType.CACTUS, BlockType.KELP, BlockType.SEAWEED);
            during(plants.size() * 3, i -> put(-4 + i / 3, 0, -4 - i % 3, plants.get(i / 3), ""));
            step(() -> s.slot(0, some(ItemType.BLUEBERRY, 1)), () -> BuildScenes.put(s, x + 5, y, z - 6, BlockType.BLUEBERRY_BUSH, ""),
                () -> BuildScenes.put(s, x + 5, y, z - 7, BlockType.BLUEBERRY_BUSH, ""),
                () -> s.slot(0, some(ItemType.WHEAT_SEEDS, 2)), () -> BuildScenes.put(s, x + 5, y, z - 5, BlockType.WHEAT_CROP, ""),
                () -> BuildScenes.put(s, x + 5, y, z - 6, BlockType.WHEAT_CROP, ""));
            // kinds of things that have more to them
            step(() -> put(-2, 0, 0, BlockType.BED, ""), () -> put(-3, 0, 0, BlockType.CAMPFIRE, ""), () -> put(-4, 0, 0, BlockType.MEAT_RACK, ""),
                () -> put(-5, 0, 0, BlockType.WORKBENCH, ""), () -> put(-5, 0, -1, BlockType.SNOW, ""));
            // refused: where something is, out of reach, out of the world, no such block, none in the bag, none at all
            step(() -> put(-5, 0, 0, BlockType.DIRT, ""), () -> put(9, 0, -2, BlockType.DIRT, ""),
                () -> BuildScenes.put(s, x, WorldConfiguration.MAX_Y, z, BlockType.DIRT, ""),
                () -> BuildScenes.put(s, x, WorldConfiguration.MIN_Y - 1, z, BlockType.DIRT, ""),
                () -> s.send(new BlockChangeC2S(x, y, z - 2, (short) 999, (short) 0, "", s.seq())),
                () -> s.send(new BlockChangeC2S(x, y, z - 2, (short) -1, (short) 0, "", s.seq())),
                () -> bag(s, some(BlockType.DIRT, 1)), () -> BuildScenes.put(s, x, y, z - 2, BlockType.STONE, ""),
                () -> BuildScenes.put(s, x, y + 3, z - 2, BlockType.DIRT, ""), () -> BuildScenes.put(s, x, y + 4, z - 2, BlockType.DIRT, ""));
            // the server asks nobody whether somebody stands there: in himself, in the other one
            step(() -> put(0, 0, -3, BlockType.DIRT, ""), () -> o.at(2.5, 0, -2.5, 0f), () -> put(2, 1, -3, BlockType.STONE, ""));
            // the next stack of a kind comes into the hand when one is used up
            step(() -> bag(s, some(BlockType.DIRT, 1), some(ItemType.STICK, 1), null, some(BlockType.DIRT, 3)),
                () -> BuildScenes.put(s, x + 1, y, z - 2, BlockType.DIRT, ""), () -> s.send(new HotbarSelectC2S(1)),
                () -> BuildScenes.put(s, x + 1, y + 1, z - 2, BlockType.DIRT, ""));
            pause(60);
        }
    }

    /** Slabs and walls alone, two in a cell, like and unlike, and one of two taken away. */
    private static final class Halves extends Steps {

        Halves() { super("halves", 2); }

        private void half(Stage who, int dx, int dy, int dz, HalfCell before, HalfCell after) {
            BlockType block = before.isFull() ? BlockType.AIR : new HalfEdit(before, after).block();
            edit(who, x + dx, y + dy, z + dz, block, before.block(), new HalfEdit(before, after).toString());
        }

        @Override
        protected void write() {
            BlockType oak = block("OAK_SLAB"), brick = block("BRICK_SLAB"), wall = block("OAK_WALL"), stone = block("STONE_BRICK_WALL"), corner = block("OAK_CORNER_WALL");
            HalfCell low = HalfCell.slabs(oak, null), high = HalfCell.slabs(null, oak);
            step(() -> {
                begin(8, true);
                bag(s, some(oak, 20), some(brick, 20), some(wall, 20), some(stone, 20), some(corner, 4));
                bag(o, some(oak, 5), some(brick, 5));
            });
            // the low one, the high one, and the other half to each
            step(() -> put(s, x - 3, y, z + 2, oak, ""), () -> put(s, x - 2, y, z + 2, oak, HalfCell.UPPER_ONLY),
                () -> half(s, -3, 0, 2, low, low.filledBy(oak)), () -> half(s, -2, 0, 2, high, high.filledBy(brick)),
                () -> put(s, x - 1, y, z + 2, brick, "half=middle"));
            // not as the client saw it: another got there first
            step(() -> half(s, -3, 0, 2, low, low.filledBy(brick)), () -> {
                half(o, -1, 0, 2, HalfCell.slabs(brick, null), HalfCell.slabs(brick, oak));
                half(s, -1, 0, 2, HalfCell.slabs(brick, null), HalfCell.slabs(brick, brick));
            }, () -> half(s, 0, 0, 4, low, low.filledBy(oak)));
            // walls stand as their placer looks; one behind the other fills the cell
            step(() -> put(s, x + 1, y, z + 2, wall, ""), () -> {
                HalfCell there = HalfCell.at(s.world(), x + 1, y, z + 2);
                half(s, 1, 0, 2, there, there.filledBy(stone));
            }, () -> put(s, x + 2, y, z + 2, stone, "^facing=EAST"), () -> {
                HalfCell there = HalfCell.at(s.world(), x + 2, y, z + 2);
                half(s, 2, 0, 2, there, there.filledBy(stone));
            }, () -> put(s, x + 3, y, z + 2, corner, ""), () -> s.place(x + 1, y + 1, z + 2, BlockType.TORCH_PLACED));
            // what does not go together, and words that say nothing
            step(() -> edit(s, x + 3, y, z + 2, oak, corner, "half:Y:0,0>" + oak.getId() + ",0"),
                () -> edit(s, x, y, z + 3, oak, BlockType.AIR, "half:Q:1,2>3,4"),
                () -> edit(s, x - 3, y, z + 3, oak, BlockType.AIR, "half:Y:" + oak.getId() + ",0>" + oak.getId() + "," + wall.getId()));
            // one has none of it
            step(() -> put(o, x - 3, y, z + 4, oak, ""),
                () -> half(o, -3, 0, 4, low, low.filledBy(wall) == null ? low.filledBy(stone) == null ? low.filledBy(brick) : low : low), () -> bag(o),
                () -> half(o, 0, 0, 2, low, low.filledBy(oak)),
                () -> put(s, x - 1, y, z + 4, oak, ""), () -> half(o, -1, 0, 4, low, low.filledBy(oak)));
            // one of two unlike ones is taken: as long as that one takes; the whole cell cannot be
            step(() -> s.startBreak(x - 2, y, z + 2), () -> edit(s, x - 2, y, z + 2, BlockType.AIR, oak, ""),
                () -> half(s, -2, 0, 2, HalfCell.slabs(brick, oak), HalfCell.slabs(null, oak)));
            pause(30);
            step(() -> s.startBreak(x + 1, y, z + 2));
            pause(70);
            step(() -> {
                HalfCell there = HalfCell.at(s.world(), x + 1, y, z + 2);
                half(s, 1, 0, 2, there, there.broken(false));
            }, () -> {
                HalfCell there = HalfCell.at(s.world(), x + 1, y, z + 2);
                half(s, 1, 0, 2, new HalfCell(there.axis(), wall, stone), new HalfCell(there.axis(), wall, null));
            });
            // without having begun; begun, too early, and by then another was there
            step(() -> half(s, -1, 0, 2, HalfCell.slabs(brick, oak), HalfCell.slabs(brick, null)), () -> s.startBreak(x - 1, y, z + 2),
                () -> half(s, -1, 0, 2, HalfCell.slabs(brick, oak), HalfCell.slabs(null, oak)),
                () -> s.set(x - 1, y, z + 2, BlockType.DIRT));
            pause(30);
            // two alike come off together
            step(() -> s.startBreak(x - 3, y, z + 2));
            pause(70);
            step(() -> edit(s, x - 3, y, z + 2, BlockType.AIR, oak, ""),
                () -> edit(s, x + 12, y, z + 2, oak, BlockType.AIR, "half:Y:" + oak.getId() + ",0>" + oak.getId() + "," + oak.getId()));
            pause(40);
        }
    }

    /** Breaking: in its time, too early, too many at once, without a beginning, given up, with the right and the wrong thing in the hand, heard by the other one. */
    private static final class Broken extends Steps {

        Broken() { super("broken", 2); }

        private void begin(Stage who, int dx, int dz) { who.send(new BlockBreakStartC2S(x + dx, y, z + dz)); }

        private void end(Stage who, int dx, int dz, BlockType was) { edit(who, x + dx, y, z + dz, BlockType.AIR, was, ""); }

        private void mining(Stage who, boolean on) { who.move(who.x(), who.y(), who.z(), who.yaw(), 0f, PlayerStateFlags.ON_GROUND | (on ? PlayerStateFlags.MINING : 0)); }

        @Override
        protected void write() {
            step(() -> {
                begin(10, true);
                for (int i = 0; i < 12; i++) s.set(x - 5 + i, y, z + 3, i % 2 == 0 ? BlockType.DIRT : BlockType.STONE);
                for (int i = 0; i < 8; i++) s.set(x - 4 + i, y, z - 3, BlockType.ROSE);
                s.set(x - 5, y, z - 4, BlockType.BEDROCK);
                s.set(x - 4, y, z - 4, BlockType.COAL_ORE);
                s.set(x - 3, y, z - 4, BlockType.CRYSTAL);
                bag(s, null, some(ItemType.STONE_PICKAXE, 1), some(ItemType.WOODEN_PICKAXE, 1), some(ItemType.STONE_SHOVEL, 1), some(ItemType.SWORD, 1));
                bag(o, some(ItemType.STONE_PICKAXE, 1));
            });
            // by hand, from first to last, with the sound of it for the other one
            step(() -> begin(s, -5, 3), () -> mining(s, true));
            pause(45);
            step(() -> end(s, -5, 3, BlockType.DIRT), () -> mining(s, false));
            // early: waits for its time; then four wait and the fifth may not
            step(() -> begin(s, -3, 3), () -> end(s, -3, 3, BlockType.DIRT));
            during(6, i -> {
                begin(s, i % 2 == 0 ? -1 : 1, 3);
                end(s, i % 2 == 0 ? -1 : 1, 3, BlockType.DIRT);
            });
            pause(200);
            // not begun, begun elsewhere, never to be broken
            step(() -> end(s, 3, 3, BlockType.DIRT), () -> begin(s, 3, 3), () -> end(s, 5, 3, BlockType.DIRT), () -> begin(s, -5, -4),
                () -> end(s, -5, -4, BlockType.BEDROCK));
            // given up, and begun again
            step(() -> begin(s, 3, 3), () -> mining(s, true));
            pause(20);
            step(() -> mining(s, false));
            pause(30);
            step(() -> begin(s, 3, 3));
            pause(45);
            step(() -> end(s, 3, 3, BlockType.DIRT));
            // at once, and when it was gone already or was something else
            during(4, i -> end(s, -4 + i, -3, BlockType.ROSE));
            step(() -> end(s, -4, -3, BlockType.ROSE), () -> end(s, 0, -3, BlockType.DANDELION), () -> end(s, 0, -3, BlockType.AIR),
                () -> end(s, 1, -3, BlockType.STONE));
            // tools: stone with each, ore that only a good one gives
            for (int tool : new int[] {1, 2, 4}) {
                int at = tool == 1 ? -4 : tool == 2 ? -2 : 0;
                step(() -> s.send(new HotbarSelectC2S(tool)), () -> begin(s, at, 3));
                pause(85);
                step(() -> end(s, at, 3, BlockType.STONE));
            }
            step(() -> s.send(new HotbarSelectC2S(1)), () -> begin(s, -4, -4));
            pause(80);
            step(() -> end(s, -4, -4, BlockType.COAL_ORE), () -> begin(s, 2, 3), () -> s.send(new HotbarSelectC2S(0)), () -> end(s, 2, 3, BlockType.STONE));
            pause(90);
            // both on one block: who is first has it
            step(() -> begin(s, 4, 3), () -> begin(o, 4, 3), () -> mining(o, true));
            pause(85);
            step(() -> {
                end(o, 4, 3, BlockType.STONE);
                end(s, 4, 3, BlockType.STONE);
            });
            // early, and something else is there by the time it is due; and two whose breaks wait beside each other
            step(() -> s.set(x - 1, y, z - 4, BlockType.DIRT), () -> s.set(x + 1, y, z - 4, BlockType.DIRT), () -> begin(s, -1, -4), () -> begin(o, 1, -4), () -> {
                end(s, -1, -4, BlockType.DIRT);
                end(o, 1, -4, BlockType.DIRT);
            }, () -> s.set(x - 1, y, z - 4, BlockType.STONE));
            pause(60);
            // he goes on striking at what he walked away from, and at what is no more
            step(() -> s.set(x - 1, y, z - 4, BlockType.DIRT), () -> begin(s, -1, -4), () -> mining(s, true),
                () -> s.move(x + 0.5, y, z + 9.5, 90f, 0f, PlayerStateFlags.ON_GROUND | PlayerStateFlags.MINING));
            pause(12);
            step(() -> s.move(x + 0.5, y, z + 0.5, 90f, 0f, PlayerStateFlags.ON_GROUND | PlayerStateFlags.MINING), () -> s.set(x - 1, y, z - 4, BlockType.AIR));
            pause(12);
            step(() -> mining(s, false));
            // out of reach, out of the world, and somebody who goes while his waits
            step(() -> begin(s, 12, 3), () -> end(s, 12, 3, BlockType.STONE), () -> s.send(new BlockBreakStartC2S(x, 7000, z)), () -> begin(o, 6, 3),
                () -> end(o, 6, 3, BlockType.STONE), () -> o.leave());
            pause(90);
        }
    }

    /** Blocks that are used: doors with and without a torch on them, soil under a hoe, stalagmites that are watered; and plain ones, which are not. */
    private static final class Used extends Steps {

        Used() { super("used", 2); }

        @Override
        protected void write() {
            ItemStack water = some(ItemType.WOODEN_BUCKET, 1, ItemType.BUCKET_STATE_WATER);
            step(() -> {
                begin(10, true);
                s.fill(-4, -1, -4, 4, -1, -3, BlockType.GRASS);
                s.fill(-4, -1, -5, 4, -1, -5, BlockType.DIRT);
                s.set(x - 1, y, z - 4, BlockType.STONE);
                bag(s, some(BlockType.OAK_DOOR, 2), some(BlockType.LIMESTONE_STALAGMITE, 3), some(ItemType.WOODEN_HOE, 1), some(ItemType.STONE_HOE, 1), water, some(ItemType.WOODEN_BUCKET, 3, ItemType.BUCKET_STATE_WATER), some(ItemType.WOODEN_BUCKET, 1));
            });
            step(() -> put(s, x + 2, y, z + 2, BlockType.OAK_DOOR, ""), () -> toggle(s, x + 2, y, z + 2), () -> toggle(o, x + 2, y, z + 2), () -> {
                s.set(x + 2, y + 1, z + 2, BlockType.TORCH_PLACED);
                s.state(x + 2, y + 1, z + 2, TorchState.forPlacementNormal(0, 1, 0).toStateString());
            }, () -> toggle(s, x + 2, y, z + 2), () -> toggle(s, x + 2, y, z + 2), () -> toggle(s, x, y - 1, z), () -> toggle(s, x + 2, y, z + 12),
            () -> toggle(s, x, -9000, z));
            pause(10);
            // hoes: grass, dirt, under a stone, stone, twice
            step(() -> s.send(new HotbarSelectC2S(2)), () -> toggle(s, x, y - 1, z - 3), () -> toggle(s, x, y - 1, z - 3), () -> toggle(s, x, y - 1, z - 5),
                () -> toggle(s, x - 1, y - 1, z - 4), () -> toggle(s, x, y - 1, z),
                () -> s.send(new HotbarSelectC2S(3)), () -> toggle(s, x + 2, y - 1, z - 4), () -> s.send(new HotbarSelectC2S(0)),
                () -> toggle(s, x + 3, y - 1, z - 4));
            // stalagmites: up, down from a ceiling, no room, full grown, no water, too far
            step(() -> s.set(x - 3, y + 4, z + 2, BlockType.STONE), () -> s.set(x - 4, y + 1, z + 2, BlockType.STONE));
            step(() -> put(s, x - 2, y, z + 2, BlockType.LIMESTONE_STALAGMITE, ""),
                () -> put(s, x - 3, y + 3, z + 2, BlockType.LIMESTONE_STALAGMITE, "stalagmite:size=1;hanging=true;facing=EAST"),
                () -> put(s, x - 4, y, z + 2, BlockType.LIMESTONE_STALAGMITE, ""),
                () -> toggle(s, x - 2, y, z + 2), () -> s.send(new HotbarSelectC2S(4)), () -> toggle(s, x - 2, y, z + 2), () -> toggle(s, x - 2, y, z + 2),
                () -> s.send(new HotbarSelectC2S(5)), () -> toggle(s, x - 2, y + 1, z + 2),
                () -> toggle(s, x - 2, y, z + 2), () -> toggle(s, x - 3, y + 3, z + 2), () -> toggle(s, x - 4, y, z + 2), () -> s.at(0.5, 0, -8.5, 0f),
                () -> toggle(s, x - 2, y, z + 2), () -> s.at(0.5, 0, 0.5, 90f));
            // and broken: in the middle, and the ground under one
            step(() -> s.startBreak(x - 2, y + 1, z + 2));
            pause(25);
            step(() -> s.finishBreak(x - 2, y + 1, z + 2), () -> s.set(x - 3, y + 4, z + 2, BlockType.AIR), () -> s.set(x - 4, y - 1, z + 2, BlockType.DIRT),
                () -> s.startBreak(x - 4, y - 1, z + 2));
            pause(45);
            step(() -> s.finishBreak(x - 4, y - 1, z + 2));
            // a door that is broken with a torch on it
            step(() -> s.startBreak(x + 2, y, z + 2));
            pause(25);
            step(() -> s.finishBreak(x + 2, y, z + 2));
            pause(40);
        }
    }

    /** Buckets: filled from a source and not from what flows, emptied on the ground and into water, from a stack, with a bag that has no room; and water without a bucket. */
    private static final class Buckets extends Steps {

        Buckets() { super("buckets", 2); }

        private void scoop(int dx, int dy, int dz) { edit(s, x + dx, y + dy, z + dz, BlockType.AIR, BlockType.WATER, ""); }

        private void pour(int dx, int dy, int dz) { put(s, x + dx, y + dy, z + dz, BlockType.WATER, ""); }

        private static ItemStack full(int count) { return some(ItemType.WOODEN_BUCKET, count, ItemType.BUCKET_STATE_WATER); }

        @Override
        protected void write() {
            step(() -> {
                begin(12, true);
                s.pond(-3, 3, 3, 6, 1);
                bag(s, some(ItemType.WOODEN_BUCKET, 1));
            });
            step(() -> scoop(0, -1, 3), () -> scoop(1, -1, 3), () -> pour(0, 0, -3));
            pause(40);
            step(() -> scoop(1, 0, -3), () -> scoop(0, 0, -3)); // what flows; then the source
            pause(40);
            // from a stack; full ones do not go with empty ones
            step(() -> bag(s, some(ItemType.WOODEN_BUCKET, 3)), () -> scoop(0, -1, 3), () -> scoop(1, -1, 4), () -> s.send(new HotbarSelectC2S(1)),
                () -> pour(-3, 0, -3), () -> pour(3, 0, -3));
            pause(20);
            step(() -> {
                for (int i = 0; i < 36; i++) s.slot(i, i == 0 ? some(ItemType.WOODEN_BUCKET, 3) : some(ItemType.SWORD, 1));
                s.send(new HotbarSelectC2S(0));
            }, () -> scoop(-1, -1, 4), () -> s.slot(0, full(2)), () -> pour(0, 0, -5)); // the other one falls at his feet
            // into flowing water: first away with it, then the source
            step(() -> bag(s, full(1)), () -> s.set(x + 5, y + 2, z, BlockType.WATER));
            pause(40);
            step(() -> {
                scoop(5, 0, 0);
                pour(5, 0, 0);
            }, () -> s.set(x + 5, y + 2, z, BlockType.AIR));
            pause(20);
            // refused: nothing to pour, into a stone, too far; water as a block goes by itself; the scoop that finds nothing
            step(() -> bag(s, some(ItemType.WOODEN_BUCKET, 1)), () -> pour(-5, 0, 0), () -> bag(s, full(1)), () -> pour(0, -1, 0), () -> pour(0, 0, 12),
                () -> bag(s, some(BlockType.WATER, 2)), () -> pour(-5, 0, 1), () -> bag(s, some(ItemType.WOODEN_BUCKET, 1)),
                () -> scoop(-5, 0, 5), () -> scoop(0, -1, 12));
            pause(30);
            // both take the same water
            step(() -> bag(o, some(ItemType.WOODEN_BUCKET, 1)), () -> {
                scoop(2, -1, 5);
                edit(o, x + 2, y - 1, z + 5, BlockType.AIR, BlockType.WATER, "");
            });
            // without a bucket in the hand; plants under water leave it behind
            step(() -> bag(s, some(ItemType.STICK, 1), some(BlockType.KELP, 2)), () -> scoop(1, -1, 5), () -> s.send(new HotbarSelectC2S(1)),
                () -> put(s, x, y - 1, z + 5, BlockType.KELP, ""), () -> s.startBreak(x, y - 1, z + 5));
            pause(5);
            step(() -> edit(s, x, y - 1, z + 5, BlockType.AIR, BlockType.KELP, ""));
            pause(60);
        }
    }

    /** Snow in layers: put on, more at once than one, more than one has, over another's, taken away, and where no snow is. */
    private static final class Layers extends Steps {

        Layers() { super("layers", 2); }

        private void layer(Stage who, int dx, int dz, int layers) {
            who.send(new SnowLayerC2S(x + dx, y, z + dz, (byte) layers, who.seq()));
        }

        @Override
        protected void write() {
            step(() -> {
                begin(8, true);
                bag(s, some(BlockType.SNOW, 3), null, some(BlockType.SNOW, 20));
                bag(o, some(BlockType.SNOW, 4));
            }, () -> put(s, x, y, z + 2, BlockType.SNOW, ""), () -> layer(s, 0, 2, 2), () -> layer(s, 0, 2, 3), () -> layer(s, 0, 2, 4), () -> layer(o, 0, 2, 4),
            () -> layer(o, 0, 2, 3), () -> layer(o, 0, 2, 8), () -> layer(s, 0, 2, 8),
                () -> layer(s, 0, 2, 9), () -> layer(s, 0, 2, -1), () -> layer(s, 1, 2, 2), () -> layer(s, 0, 12, 2),
                () -> s.send(new SnowLayerC2S(x, 20_000, z, (byte) 2, s.seq())));
            step(() -> {
                put(s, x + 1, y, z + 2, BlockType.SNOW, "");
                layer(s, 1, 2, 2);
                layer(o, 1, 2, 2);
            }, () -> layer(o, 1, 2, 0), () -> layer(s, 3, 2, 0));
            // none left, and fewer than he would need
            step(() -> put(s, x + 2, y, z + 2, BlockType.SNOW, ""), () -> bag(o), () -> layer(o, 2, 2, 2), () -> bag(o, some(BlockType.SNOW, 2)),
                () -> layer(o, 2, 2, 5), () -> layer(o, 2, 2, 3));
            // a pile is broken: a block of snow for each layer
            step(() -> s.startBreak(x, y, z + 2));
            pause(5);
            step(() -> edit(s, x, y, z + 2, BlockType.AIR, BlockType.SNOW, ""), () -> edit(s, x + 1, y, z + 2, BlockType.AIR, BlockType.SNOW, ""));
            pause(60);
        }
    }

    /** Two at the same cells, and edits of land that is not there: kept for a while, then given back. */
    private static final class AtOdds extends Steps {

        AtOdds() { super("at_odds", 2); }

        @Override
        protected void write() {
            step(() -> {
                begin(10, true);
                bag(s, some(BlockType.DIRT, 60), some(BlockType.CHEST, 2), some(ItemType.WOODEN_BUCKET, 1, ItemType.BUCKET_STATE_WATER), some(BlockType.ROSE, 5));
                bag(o, some(BlockType.STONE, 60), some(ItemType.WOODEN_BUCKET, 2));
            });
            during(8, i -> { // now one is first, now the other
                Stage first = i % 2 == 0 ? s : o, second = i % 2 == 0 ? o : s;
                put(first, x - 4 + i, y, z + 2, first == s ? BlockType.DIRT : BlockType.STONE, "");
                put(second, x - 4 + i, y, z + 2, second == s ? BlockType.DIRT : BlockType.STONE, "");
            });
            // both build and break all over the place in one tick
            step(() -> {
                for (int i = 0; i < 40; i++) put(i % 2 == 0 ? s : o, x - 4 + i % 8, y + 1 + i / 8, z + 2, i % 2 == 0 ? BlockType.DIRT : BlockType.STONE, "");
            });
            // a flower that is put, taken and put again in one tick
            step(() -> s.send(new HotbarSelectC2S(3)), () -> {
                for (int i = 0; i < 3; i++) {
                    put(s, x, y, z + 1, BlockType.ROSE, "");
                    edit(s, x, y, z + 1, BlockType.AIR, BlockType.ROSE, "");
                }
                put(s, x, y, z + 1, BlockType.ROSE, "");
            }, () -> put(s, x + 1, y, z + 1, BlockType.CHEST, ""));
            pause(5);
            // over the edge of the land
            step(() -> s.stand(x + 140.5, y + 0.0, z + 0.5, 0f), () -> {
                s.send(new HotbarSelectC2S(0));
                put(s, x + 142, y - 30, z, BlockType.DIRT, ""); // out of reach
                put(s, x + 142, y, z, BlockType.DIRT, "");
                put(s, x + 142, y, z, BlockType.DIRT, "");
                put(s, x + 143, y - 2, z, BlockType.ROSE, "");
            }, () -> {
                s.send(new HotbarSelectC2S(2));
                put(s, x + 141, y - 1, z + 2, BlockType.WATER, "");
            }, () -> {
                s.startBreak(x + 142, y - 3, z);
                edit(s, x + 142, y - 3, z, BlockType.AIR, BlockType.STONE, "");
            }, () -> toggle(s, x + 142, y, z));
            pause(110);
            // what it took goes back where there is room by then, and to his feet where there is none
            step(() -> bag(s, some(ItemType.WOODEN_BUCKET, 1, ItemType.BUCKET_STATE_WATER), some(ItemType.STICK, 1)), () -> s.send(new HotbarSelectC2S(0)),
                () -> put(s, x + 141, y - 1, z + 2, BlockType.WATER, ""), () -> s.send(new HotbarSelectC2S(1)));
            pause(105);
            step(() -> s.send(new HotbarSelectC2S(0)), () -> put(s, x + 141, y - 1, z + 2, BlockType.WATER, ""), () -> s.slot(0, null),
                () -> s.slot(2, some(BlockType.DIRT, 1)), () -> s.send(new HotbarSelectC2S(2)), () -> put(s, x + 142, y, z, BlockType.DIRT, ""), () -> {
                for (int i = 0; i < 36; i++) s.slot(i, some(ItemType.SWORD, 1));
            });
            pause(105);
            step(() -> s.at(0.5, 0, 0.5, 90f));
            pause(10);
        }
    }

    /** Thousands of cells in one tick, by the scene and by water. */
    private static final class Floods extends Steps {

        Floods() { super("floods", 2); }

        @Override
        protected void write() {
            step(() -> begin(15, true));
            step(() -> s.fill(-4, 0, 4, 4, 0, 12, BlockType.DIRT), () -> s.fill(-4, 0, 4, 4, 0, 12, BlockType.AIR));
            step(() -> s.fill(-12, 2, -12, 12, 5, 12, BlockType.DIRT)); // 2500
            pause(5);
            step(() -> s.fill(-12, 2, -12, 12, 5, 12, BlockType.AIR));
            pause(5);
            step(() -> {
                s.fill(-12, 6, -12, 12, 6, 12, BlockType.WATER);
                s.fill(-12, 0, -3, 12, 0, -3, BlockType.DIRT);
            });
            pause(60);
            step(() -> s.fill(-12, 6, -12, 12, 6, 12, BlockType.AIR));
            pause(60);
        }
    }
}
