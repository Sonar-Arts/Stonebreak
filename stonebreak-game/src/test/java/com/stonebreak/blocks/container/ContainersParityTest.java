package com.stonebreak.blocks.container;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.ContainersAbi.sbg_containers_host;
import com.stonebreak.abi.ContainersAbi.sbg_fire_spot;
import com.stonebreak.abi.ContainersAbi.sbg_furnace;
import com.stonebreak.abi.ContainersAbi.sbg_held_at;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenCampAnchor;
import com.stonebreak.frozen.FrozenCampfireRegistry;
import com.stonebreak.frozen.FrozenCampfireState;
import com.stonebreak.frozen.FrozenChestRegistry;
import com.stonebreak.frozen.FrozenFurnaceState;
import com.stonebreak.frozen.FrozenFurnaceStateRegistry;
import com.stonebreak.frozen.FrozenItemStack;
import com.stonebreak.frozen.FrozenItemStackStateCodec;
import com.stonebreak.frozen.FrozenKeeperWorld;
import com.stonebreak.frozen.FrozenMeatRackRegistry;
import com.stonebreak.frozen.FrozenMeatRackState;
import com.stonebreak.frozen.FrozenSlotGridRegistry;
import com.stonebreak.frozen.FrozenSlotGridState;
import com.stonebreak.frozen.FrozenSmeltingManager;
import com.stonebreak.frozen.FrozenSmeltingRecipeLoader;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3dc;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Furnaces, fires, chests and racks in libstonebreak against the Java before it (#480): the same random things happen to both, and after each the
 * states in the world, what every block holds, and all that the rest of the game was told are the same.
 */
class ContainersParityTest {

    private static final int FURNACE = ContainersAbi.SBG_FURNACE, CHEST = ContainersAbi.SBG_CHEST, RACK = ContainersAbi.SBG_MEAT_RACK, FIRE = ContainersAbi.SBG_CAMPFIRE;
    private static final BlockType[] BLOCKS = {BlockType.FURNACE, BlockType.CHEST, BlockType.MEAT_RACK, BlockType.CAMPFIRE};
    private static final CubePos[] CUBES = {new CubePos(0, 0, 0), new CubePos(-1, 0, 0), new CubePos(0, 1, -1)};
    /** The last one is where nothing is loaded. */
    private static final BlockPos[] PLACES = {new BlockPos(3, 5, 7), new BlockPos(4, 5, 7), new BlockPos(3, 5, 8), new BlockPos(31, 31, 31), new BlockPos(0, 6, 0), new BlockPos(-1, 5, 7),
        new BlockPos(-32, 0, 31), new BlockPos(9, 33, -2), new BlockPos(0, 63, -32), new BlockPos(500, 5, 500)};
    private static final int LOADED = PLACES.length - 1;
    private static final Item[] ITEMS = {BlockType.IRON_ORE, BlockType.SAND, BlockType.COBBLESTONE, BlockType.STONE, BlockType.WOOD, BlockType.WOOD_PLANKS, ItemType.RAW_BEEF, ItemType.RAW_CHICKEN,
        ItemType.COOKED_BEEF, ItemType.BANANA, ItemType.STICK, ItemType.WOODEN_BUCKET, ItemType.getByObjectId("stonebreak:coal_chunk"), BlockType.AIR};
    private static final String[] STATES = {null, null, null, null, ItemType.BUCKET_STATE_WATER, "a:b", " "};

    private static FrozenSmeltingManager oldRecipes;
    private static MemorySegment recipes;

    @BeforeAll
    static void recipes() {
        BlockType.values();
        oldRecipes = new FrozenSmeltingManager();
        FrozenSmeltingRecipeLoader.loadFromSBOs(oldRecipes);
        recipes = ContainersAbi.sbg_smelter_create(GameContent.handle());
        GameLibrary.check(ContainersAbi.sbg_smelter_load(recipes, MemorySegment.NULL));
    }

    private final Random random = new Random(480);
    private final World world = World.createDetached(new WorldConfiguration(), 1L);
    private final Arena arena = Arena.ofConfined();
    private final List<String> was = new ArrayList<>(), is = new ArrayList<>();
    private final Map<String, Integer> reached = new TreeMap<>();

    private final OldWorld oldWorld = new OldWorld();
    private final FrozenFurnaceStateRegistry furnaces = new FrozenFurnaceStateRegistry(oldRecipes);
    private final FrozenChestRegistry chests = new FrozenChestRegistry();
    private final FrozenMeatRackRegistry racks = new FrozenMeatRackRegistry();
    private final FrozenCampfireRegistry fires = new FrozenCampfireRegistry(oldRecipes);
    private MemorySegment containers;

    @AfterEach
    void close() {
        if (containers != null) ContainersAbi.sbg_containers_destroy(containers);
        world.cleanup();
        arena.close();
    }

    /** The states the old registries wrote; the blocks are the real world's. */
    private final class OldWorld implements FrozenKeeperWorld {
        final TreeMap<BlockPos, String> raw = new TreeMap<>(BlockPos.ORDER);

        private BlockPos at(long x, long y, long z) {
            return new BlockPos((int) x, (int) y, (int) z);
        }

        void put(BlockPos p, String state) {
            if (state == null) raw.remove(p);
            else raw.put(p, state);
        }

        @Override
        public boolean isLoaded(long x, long y, long z) {
            return world.isLoaded(x, y, z);
        }

        @Override
        public BlockType getBlockAt(long x, long y, long z) {
            return world.getBlockAt(x, y, z);
        }

        @Override
        public String getBlockStateAt(long x, long y, long z) {
            return BlockMeta.payload(raw.get(at(x, y, z)));
        }

        @Override
        public void setBlockStateAt(long x, long y, long z, String state) {
            BlockPos p = at(x, y, z);
            if (!BlockMeta.hasMeta(state)) {
                String meta = BlockMeta.meta(raw.get(p));
                if (meta != null) state = BlockMeta.compose(state == null || state.isBlank() ? null : state, meta);
            }
            put(p, state == null || state.isBlank() ? null : BlockMeta.compose(BlockMeta.payload(state), BlockMeta.meta(state)));
        }

        @Override
        public void setBlockAnimState(long x, long y, long z, String anim) {
            BlockPos p = at(x, y, z);
            put(p, BlockMeta.withAnim(raw.get(p), anim));
        }

        @Override
        public boolean isAuthoritative() {
            return true;
        }

        @Override
        public void scheduleChunkRemeshAt(long x, long y, long z) {
        }

        @Override
        public void drop(Vector3dc position, FrozenItemStack stack, Vector3dc near) {
            if (stack == null || stack.isEmpty()) return;
            was.add("drop " + position.x() + " " + position.y() + " " + position.z() + " " + stack.getItem().getId() + " x" + stack.getCount() + " " + stack.getState() + " near "
                + (near == null ? null : near.x() + " " + near.y() + " " + near.z()));
        }
    }

    private record OldPiece(OldWorld world, CubePos pos) implements FrozenKeeperWorld.Piece {
        @Override
        public boolean contains(long x, long y, long z) {
            return x >> 5 == pos.x() && y >> 5 == pos.y() && z >> 5 == pos.z();
        }

        @Override
        public void forEachState(FrozenKeeperWorld.Visitor visitor) {
            new TreeMap<>(world.raw).forEach((p, raw) -> {
                if (contains(p.x(), p.y(), p.z()) && BlockMeta.payload(raw) != null) visitor.accept(p.x(), p.y(), p.z(), BlockMeta.payload(raw));
            });
        }

        @Override
        public void forEachRawState(FrozenKeeperWorld.Visitor visitor) {
            new TreeMap<>(world.raw).forEach((p, raw) -> {
                if (contains(p.x(), p.y(), p.z())) visitor.accept(p.x(), p.y(), p.z(), raw);
            });
        }
    }

    private static String at(long x, long y, long z) {
        return x + " " + y + " " + z;
    }

    private void listen() {
        furnaces.setStateChangeListener((p, s) -> was.add("changed " + FURNACE + " " + at(p.x(), p.y(), p.z()) + " " + s));
        chests.setStateChangeListener((p, s) -> was.add("changed " + CHEST + " " + at(p.x(), p.y(), p.z()) + " " + s));
        racks.setStateChangeListener((p, s) -> was.add("changed " + RACK + " " + at(p.x(), p.y(), p.z()) + " " + s));
        fires.setStateChangeListener((p, s) -> was.add("changed " + FIRE + " " + at(p.x(), p.y(), p.z()) + " " + s));
        fires.setAnchor(new FrozenCampAnchor() {
            private void cube(int what, FrozenKeeperWorld.Piece cube) {
                CubePos p = ((OldPiece) cube).pos;
                was.add("camps " + what + " " + at(p.x(), p.y(), p.z()));
            }

            @Override
            public void cubeInstalled(FrozenKeeperWorld.Piece cube) {
                cube(ContainersAbi.SBG_CAMPS_COME, cube);
            }

            @Override
            public void legacyCamp(BlockPos fire, String campData) {
                was.add("camp " + at(fire.x(), fire.y(), fire.z()) + " " + campData);
            }

            @Override
            public void cubeUnloading(FrozenKeeperWorld.Piece cube) {
                cube(ContainersAbi.SBG_CAMPS_LEAVE, cube);
            }

            @Override
            public void cubeSaving(FrozenKeeperWorld.Piece cube) {
                cube(ContainersAbi.SBG_CAMPS_SAVE, cube);
            }

            @Override
            public void extinguished(BlockPos fire) {
                was.add("camp " + at(fire.x(), fire.y(), fire.z()) + " null");
            }
        });
        MemorySegment host = sbg_containers_host.allocate(arena);
        sbg_containers_host.set_changed(host, ContainersAbi.sbg_containers_host_changed.pointer((user, kind, x, y, z, state) ->
            is.add("changed " + kind + " " + at(x, y, z) + " " + NativeApi.text(state)), arena));
        sbg_containers_host.set_drop(host, ContainersAbi.sbg_containers_host_drop.pointer((user, x, y, z, stack, near) -> {
            MemorySegment s = stack.reinterpret(sbg_stack.BYTES);
            MemorySegment n = near.reinterpret(24);
            is.add("drop " + x + " " + y + " " + z + " " + sbg_stack.get_item(s) + " x" + sbg_stack.get_count(s) + " " + NativeApi.text(sbg_stack.get_state(s)) + " near "
                + (near.address() == 0 ? null : n.get(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 0) + " " + n.get(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 8) + " "
                    + n.get(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 16)));
        }, arena));
        sbg_containers_host.set_camps(host, ContainersAbi.sbg_containers_host_camps.pointer((user, what, x, y, z) -> is.add("camps " + what + " " + at(x, y, z)), arena));
        sbg_containers_host.set_camp(host, ContainersAbi.sbg_containers_host_camp.pointer((user, x, y, z, old) -> is.add("camp " + at(x, y, z) + " " + NativeApi.text(old)), arena));
        containers = ContainersAbi.sbg_containers_create(GameContent.handle(), world.handle(), recipes, host);
        assertTrue(containers.address() != 0, GameLibrary::error);
    }

    // ---- the same done to both ----------------------------------------------------------------------------------------------------------------

    private void check(int result) {
        GameLibrary.check(result);
    }

    private void count(String what) {
        reached.merge(what, 1, Integer::sum);
    }

    private FrozenSlotGridRegistry<? extends FrozenSlotGridState> grids(int kind) {
        return kind == CHEST ? chests : racks;
    }

    private FrozenItemStack stack() {
        Item item = ITEMS[random.nextInt(ITEMS.length)];
        return new FrozenItemStack(item, random.nextInt(6) == 0 ? random.nextInt(130) : random.nextInt(1, 9), STATES[random.nextInt(STATES.length)]);
    }

    private static MemorySegment in(Scratch s, FrozenItemStack stack) {
        MemorySegment to = s.bytes(sbg_stack.BYTES);
        boolean none = stack == null || stack.isEmpty();
        sbg_stack.set_item(to, none ? 0 : stack.getItem().getId());
        sbg_stack.set_count(to, none ? 0 : stack.getCount());
        sbg_stack.set_state(to, none ? MemorySegment.NULL : s.of(stack.getState()));
        return to;
    }

    private String text() {
        StringBuilder out = new StringBuilder();
        String token = FrozenItemStackStateCodec.encode(stack());
        switch (random.nextInt(6)) {
            case 0 -> out.append("furnace:state=Lit;ing=").append(token).append(";fuel=").append(FrozenItemStackStateCodec.encode(stack())).append(";out=").append(FrozenItemStackStateCodec.encode(stack()))
                .append(";burn=").append(random.nextInt(-5, 300)).append(";burnTotal=").append(random.nextInt(-1, 300)).append(";cook=").append(random.nextInt(10) == 0 ? Integer.MAX_VALUE : random.nextInt(205));
            case 1 -> {
                out.append("chest:grid=");
                for (int i = random.nextInt(30); i > 0; i--) out.append(FrozenItemStackStateCodec.encode(random.nextBoolean() ? null : stack())).append('|');
            }
            case 2 -> out.append("meat_rack:grid=").append(token).append("|B:0:0|").append(FrozenItemStackStateCodec.encode(stack()));
            case 3, 4 -> {
                out.append("campfire:state=Lit;cook=");
                String[] seconds = {"1.5", "7.95", "0", "-3", "NaN", "1e2", "8", " 2 ", "", "x", "3f", "Infinity", "7.9500003"};
                for (int i = random.nextInt(6); i >= 0; i--) out.append(random.nextInt(4) == 0 ? "0" : ITEMS[random.nextInt(ITEMS.length)].getId()).append('@').append(seconds[random.nextInt(seconds.length)]).append(',');
                if (random.nextInt(3) == 0) out.append(";camp=abc-").append(random.nextInt(99));
            }
            default -> out.append("workbench:grid=").append(token);
        }
        // Damaged in some place.
        if (random.nextInt(3) == 0) {
            String bits = ":;=|@,0919-BI ";
            for (int i = random.nextInt(3); i >= 0; i--) {
                int p = random.nextInt(out.length());
                if (random.nextBoolean()) out.deleteCharAt(p);
                else out.insert(p, bits.charAt(random.nextInt(bits.length())));
            }
            count("damaged");
        }
        return out.toString();
    }

    private String did = "";

    private void step() {
        int place = random.nextInt(PLACES.length);
        BlockPos p = PLACES[place];
        int kind = random.nextInt(4);
        if (place == LOADED && kind == FIRE) kind = CHEST; // writing a fire's state would make the cube
        int x = p.x(), y = p.y(), z = p.z();
        try (Scratch s = Scratch.open()) {
            int what = random.nextInt(22);
            did = what + " at " + place + " kind " + kind;
            switch (what) {
                case 0, 1 -> {
                    if (place != LOADED) block(p, BLOCKS[kind]);
                    switch (kind) {
                        case FURNACE -> furnaces.onBlockPlaced(oldWorld, x, y, z, BlockType.FURNACE);
                        case FIRE -> fires.onBlockPlaced(oldWorld, x, y, z);
                        default -> grids(kind).onBlockPlaced(oldWorld, x, y, z);
                    }
                    check(ContainersAbi.sbg_containers_placed(containers, kind, x, y, z));
                }
                case 2 -> {
                    Vector3d near = random.nextBoolean() ? new Vector3d(random.nextDouble(), 7, -3) : null;
                    switch (kind) {
                        case FURNACE -> furnaces.onBlockBroken(oldWorld, x, y, z);
                        case FIRE -> fires.onBlockBroken(oldWorld, x, y, z);
                        default -> grids(kind).onBlockBroken(oldWorld, x, y, z, near);
                    }
                    MemorySegment n = MemorySegment.NULL;
                    if (near != null) {
                        n = s.bytes(24);
                        n.set(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 0, near.x);
                        n.set(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 8, near.y);
                        n.set(java.lang.foreign.ValueLayout.JAVA_DOUBLE, 16, near.z);
                    }
                    check(ContainersAbi.sbg_containers_broken(containers, kind, x, y, z, n));
                }
                case 3 -> {
                    if (place != LOADED) block(p, random.nextBoolean() ? BlockType.AIR : BLOCKS[random.nextInt(4)]);
                }
                case 4, 5 -> { // an old or damaged state in the world
                    if (place == LOADED) return;
                    String state = text() + (random.nextInt(4) == 0 ? "^facing=EAST,anim=Open" : "");
                    oldWorld.setBlockStateAt(x, y, z, state);
                    world.setBlockStateAt(x, y, z, state);
                }
                case 6, 7 -> ticks(random.nextInt(12) == 0 ? 210 : random.nextInt(1, 12), random.nextInt(9) == 0 ? 3.1f : 0.05f);
                case 8 -> {
                    if (kind == FIRE) {
                        Item item = ITEMS[random.nextInt(ITEMS.length)];
                        boolean went = fires.cook(oldWorld, p, item);
                        assertEquals(went ? 1 : 0, GameLibrary.check(ContainersAbi.sbg_containers_cook(containers, x, y, z, item.getId())));
                        if (went) count("cooks");
                    } else if (kind == FURNACE) {
                        furnaces.persist(oldWorld, p);
                        check(ContainersAbi.sbg_containers_persist(containers, kind, x, y, z));
                    } else {
                        grids(kind).persist(oldWorld, p);
                        check(ContainersAbi.sbg_containers_persist(containers, kind, x, y, z));
                    }
                }
                case 9, 10, 11, 12 -> {
                    if (kind == FIRE) kind = FURNACE;
                    MemorySegment holder = ContainersAbi.sbg_containers_get(containers, kind, x, y, z, 1);
                    FrozenItemStack stack = stack();
                    if (kind == FURNACE) {
                        FrozenFurnaceState f = furnaces.getOrCreate(p);
                        int slot = random.nextInt(3);
                        if (slot == 0) f.setIngredient(stack);
                        if (slot == 1) f.setFuel(stack);
                        if (slot == 2) f.setOutput(stack);
                        check(ContainersAbi.sbg_holder_set(holder, slot, in(s, stack)));
                    } else {
                        FrozenSlotGridState g = grids(kind).getOrCreate(p);
                        if (random.nextBoolean()) {
                            int slot = random.nextInt(g.slotCount());
                            g.getSlots()[slot] = stack.isEmpty() ? FrozenItemStackStateCodec.empty() : stack;
                            check(ContainersAbi.sbg_holder_set(holder, slot, in(s, stack)));
                        } else {
                            MemorySegment from = in(s, stack);
                            if (kind == RACK) {
                                FrozenMeatRackState r = racks.getOrCreate(p);
                                assertEquals(r.roomFor(stack), stack.isEmpty() ? 0 : stack.getCount() - ContainersAbi.sbg_holder_fill(holder, from, 0), () -> stack + " into " + r.toStateString());
                                int before = stack.isEmpty() ? 0 : stack.getCount(), hung = r.hang(stack);
                                assertEquals(before - hung, ContainersAbi.sbg_holder_fill(holder, from, 1));
                                assertEquals(r.lastFilledHook(), Math.max(-1, ContainersAbi.sbg_holder_last(holder)));
                                if (hung > 0) count("hung");
                            } else if (!stack.isEmpty()) {
                                FrozenSlotGridState.fill(g.getSlots(), stack);
                                assertEquals(stack.getCount(), ContainersAbi.sbg_holder_fill(holder, from, 1));
                            }
                        }
                    }
                    ContainersAbi.sbg_holder_drop(holder);
                }
                case 13 -> {
                    if (kind == FIRE) kind = CHEST;
                    int number = random.nextInt(1, 6);
                    if (kind == FURNACE) furnaces.getOrCreate(p).markSent(number);
                    else grids(kind).getOrCreate(p).markSent(number);
                    MemorySegment holder = ContainersAbi.sbg_containers_get(containers, kind, x, y, z, 1);
                    ContainersAbi.sbg_holder_sent(holder, number);
                    ContainersAbi.sbg_holder_drop(holder);
                }
                case 14 -> {
                    if (kind == FIRE) kind = FURNACE;
                    String state = random.nextInt(20) == 0 ? null : text();
                    int ack = random.nextInt(7);
                    if (kind == FURNACE) furnaces.applyAuthoritativeState(p, state, ack);
                    else grids(kind).applyAuthoritativeState(p, state, ack);
                    check(ContainersAbi.sbg_containers_echo(containers, kind, x, y, z, s.of(state), ack));
                }
                case 15, 16 -> { // food on a fire that is there
                    BlockPos at = PLACES[random.nextInt(LOADED)];
                    if (fires.get(at) == null) return;
                    Item food = random.nextBoolean() ? ItemType.RAW_BEEF : ItemType.RAW_CHICKEN;
                    boolean went = fires.cook(oldWorld, at, food);
                    assertEquals(went ? 1 : 0, GameLibrary.check(ContainersAbi.sbg_containers_cook(containers, at.x(), at.y(), at.z(), food.getId())));
                    if (went) count("cooks");
                }
                case 17 -> { // a furnace that gets to finish something
                    BlockPos at = PLACES[random.nextInt(LOADED)];
                    FrozenFurnaceState f = furnaces.getOrCreate(at);
                    MemorySegment holder = ContainersAbi.sbg_containers_get(containers, FURNACE, at.x(), at.y(), at.z(), 1);
                    FrozenItemStack ore = new FrozenItemStack(random.nextBoolean() ? BlockType.SAND : ItemType.RAW_BEEF, 2), wood = new FrozenItemStack(BlockType.WOOD, 3);
                    f.setIngredient(ore);
                    f.setFuel(wood);
                    check(ContainersAbi.sbg_holder_set(holder, 0, in(s, ore)));
                    check(ContainersAbi.sbg_holder_set(holder, 1, in(s, wood)));
                    ContainersAbi.sbg_holder_drop(holder);
                    ticks(random.nextInt(150, 210), 0.05f);
                }
                case 18 -> {
                    int player = random.nextInt(3);
                    boolean open = random.nextBoolean();
                    if (random.nextInt(5) == 0) {
                        chests.stopViewingAll(oldWorld, player);
                        check(ContainersAbi.sbg_chest_leave(containers, player));
                    } else {
                        chests.setViewing(oldWorld, p, player, open);
                        check(ContainersAbi.sbg_chest_view(containers, x, y, z, player, open ? 1 : 0));
                    }
                }
                default -> cube(CUBES[random.nextInt(CUBES.length)]);
            }
        }
    }

    private void block(BlockPos p, BlockType type) {
        if (world.getBlockAt(p.x(), p.y(), p.z()) != type) oldWorld.raw.remove(p);
        world.setBlockAt(p.x(), p.y(), p.z(), type);
    }

    private void ticks(int n, float seconds) {
        String before = outputs();
        for (int i = 0; i < n; i++) {
            furnaces.tick(oldWorld, seconds);
            fires.tick(oldWorld, seconds);
            check(ContainersAbi.sbg_containers_tick(containers, seconds));
        }
        if (!before.equals(outputs())) count("smelted");
    }

    private String outputs() {
        StringBuilder out = new StringBuilder();
        for (BlockPos p : furnaces.positions()) out.append(furnaces.get(p).getOutput());
        return out.toString();
    }

    private void cube(CubePos pos) {
        OldPiece piece = new OldPiece(oldWorld, pos);
        int what = List.of(WorldAbi.SBG_CUBE_INSTALLED, WorldAbi.SBG_CUBE_LEAVING, WorldAbi.SBG_CUBE_STAYS, WorldAbi.SBG_CUBE_GONE, WorldAbi.SBG_CUBE_SAVING).get(random.nextInt(5));
        switch (what) {
            case WorldAbi.SBG_CUBE_INSTALLED -> {
                fires.onCubeInstalled(piece);
                furnaces.onCubeInstalled(piece);
                chests.onCubeInstalled(piece);
                racks.onCubeInstalled(piece);
            }
            case WorldAbi.SBG_CUBE_LEAVING -> {
                fires.freezeCamps(oldWorld, piece);
                furnaces.onCubeUnloadPending(piece);
                chests.onCubeUnloadPending(piece);
                racks.onCubeUnloadPending(piece);
            }
            case WorldAbi.SBG_CUBE_STAYS -> fires.onCubeInstalled(piece);
            case WorldAbi.SBG_CUBE_GONE -> {
                fires.onCubeUnloaded(piece);
                furnaces.onCubeUnloaded(piece);
                chests.onCubeUnloaded(piece);
                racks.onCubeUnloaded(piece);
            }
            default -> {
                furnaces.flushToWorld(piece);
                chests.flushToWorld(piece);
                racks.flushToWorld(piece);
                fires.flushToWorld(oldWorld, piece);
            }
        }
        check(ContainersAbi.sbg_containers_cube(containers, what, pos.x(), pos.y(), pos.z()));
    }

    // ---- and compared ---------------------------------------------------------------------------------------------------------------------------

    private String oldState() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < LOADED; i++) out.append(oldWorld.raw.get(PLACES[i])).append('\n');
        for (BlockPos p : furnaces.positions()) {
            FrozenFurnaceState f = furnaces.get(p);
            out.append("0 ").append(at(p.x(), p.y(), p.z())).append(' ').append(f.toStateString()).append(' ').append(f.isCooking()).append(f.isLit()).append(f.getCookProgressRatio()).append(' ')
                .append(f.getFuelRatio()).append('\n');
        }
        for (FrozenSlotGridState g : chests.all()) out.append("1 ").append(at(g.getPos().x(), g.getPos().y(), g.getPos().z())).append(' ').append(g.toStateString()).append('\n');
        for (FrozenSlotGridState g : racks.all()) out.append("2 ").append(at(g.getPos().x(), g.getPos().y(), g.getPos().z())).append(' ').append(g.toStateString()).append('\n');
        for (BlockPos p : new java.util.TreeSet<>(BlockPos.ORDER) {{ addAll(List.of(PLACES)); }}) {
            FrozenCampfireState f = fires.get(p);
            if (f == null) continue;
            out.append("3 ").append(at(p.x(), p.y(), p.z())).append(' ').append(f.toStateString());
            for (int i = 0; i < 4; i++) out.append(' ').append(f.itemAt(i)).append('@').append(f.progressAt(i));
            out.append('\n');
        }
        for (BlockPos p : PLACES) out.append(chests.viewerCount(p));
        return out.toString();
    }

    private String newState() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < LOADED; i++) out.append(world.getRawBlockStateAt(PLACES[i].x(), PLACES[i].y(), PLACES[i].z())).append('\n');
        try (Scratch s = Scratch.open()) {
            for (int kind = 0; kind < 4; kind++) {
                MemorySegment all = s.bytes(sbg_held_at.BYTES * PLACES.length);
                int n = GameLibrary.check(ContainersAbi.sbg_containers_list(containers, kind, all, PLACES.length));
                for (int i = 0; i < n; i++) {
                    long a = sbg_held_at.BYTES * i;
                    MemorySegment holder = sbg_held_at.get_holder(all, a);
                    out.append(kind).append(' ').append(at(sbg_held_at.get_x(all, a), sbg_held_at.get_y(all, a), sbg_held_at.get_z(all, a))).append(' ')
                        .append(s.text((to, cap) -> ContainersAbi.sbg_holder_state(holder, to, cap)));
                    if (kind == FURNACE) {
                        MemorySegment f = ContainersAbi.sbg_holder_furnace(holder).reinterpret(sbg_furnace.BYTES);
                        out.append(' ').append(sbg_furnace.get_cooking(f) != 0).append(sbg_furnace.get_burning(f) > 0).append(sbg_furnace.get_progress(f)).append(' ').append(sbg_furnace.get_fuel(f));
                    } else if (kind == FIRE) {
                        MemorySegment f = ContainersAbi.sbg_holder_fire(holder).reinterpret(4 * sbg_fire_spot.BYTES);
                        for (int k = 0; k < 4; k++) out.append(' ').append(sbg_fire_spot.get_item(f, k * sbg_fire_spot.BYTES)).append('@').append(sbg_fire_spot.get_seconds(f, k * sbg_fire_spot.BYTES));
                    }
                    out.append('\n');
                }
            }
        }
        for (BlockPos p : PLACES) out.append(ContainersAbi.sbg_chest_viewers(containers, p.x(), p.y(), p.z()));
        return out.toString();
    }

    private void compareCorrections() {
        for (BlockPos p : PLACES) {
            for (int kind : new int[] {FURNACE, CHEST, RACK}) {
                MemorySegment holder = ContainersAbi.sbg_containers_get(containers, kind, p.x(), p.y(), p.z(), 0);
                if (holder.address() == 0) continue;
                String before = kind == FURNACE ? furnaces.get(p).consumePreEchoSlots() : grids(kind).get(p).consumePreEchoSlots();
                try (Scratch s = Scratch.open()) {
                    // Asked once: a text that does not fit is gone.
                    MemorySegment to = s.bytes(8192);
                    int n = ContainersAbi.sbg_holder_corrected(holder, to, 8192);
                    assertEquals(before, n < 0 ? null : NativeApi.text(to));
                    if (before != null) count("corrected");
                }
                ContainersAbi.sbg_holder_drop(holder);
            }
        }
    }

    @Test
    void theSameHappensAsInJava() {
        for (CubePos c : CUBES) GameLibrary.check(WorldAbi.sbg_world_need_cube(world.handle(), c.x(), c.y(), c.z()));
        listen();
        for (int i = 0; i < 6000; i++) {
            String before = oldState();
            step();
            int step = i;
            assertEquals(String.join("\n", was), String.join("\n", is), () -> did + ", told at step " + step + " from\n" + before);
            assertEquals(oldState(), newState(), () -> did + ", step " + step + " from\n" + before);
            if (i % 7 == 0) compareCorrections();
            for (String w : was) {
                if (w.startsWith("drop") && w.split(" ")[2].endsWith(".6")) count("done");
                count(w.substring(0, w.startsWith("changed") || w.startsWith("camps") ? w.indexOf(' ') + 2 : 4) + (w.contains("near null") ? "" : w.startsWith("drop") ? " near" : ""));
            }
            if (oldState().contains("state=Lit;ing=")) count("lit");
            was.clear();
            is.clear();
        }
        for (String what : List.of("changed 0", "changed 1", "changed 2", "changed 3", "drop", "drop near", "camps 0", "camps 1", "camps 2", "camp", "cooks", "done", "smelted", "hung", "corrected", "damaged", "lit")) {
            assertTrue(reached.getOrDefault(what, 0) > 20, what + " came up too rarely: " + reached);
        }
    }
}
