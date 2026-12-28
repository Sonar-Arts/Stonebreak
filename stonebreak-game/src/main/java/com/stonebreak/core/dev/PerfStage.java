package com.stonebreak.core.dev;

import com.openmason.engine.model.Facing;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.blocks.campfire.CampfireState;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.core.Game;
import com.stonebreak.crafting.SmeltingRecipe;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.world.SimBlockEdits;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A stage of blocks for {@link PerfBench}: {@code -Dstonebreak.perf.stage=<block>,<block>...:<across>x<deep>[:<spacing>
 * [:<below>]]} has the integrated server lay a stone floor {@code below} blocks (default 5) under the camera, starting
 * 3 blocks ahead of it, and stand {@code across x deep} blocks on it, {@code spacing} cells apart (default 2), going
 * through the list in turn. Blocks with a front face the camera; a chest and a furnace get their server records, so
 * they behave as placed ones; a campfire has food on every stone, a meat rack on every hook. A name with an @ is a mob (@cow), spawned there. {@code wall} instead of a spacing stacks the grid as a solid wall 6 blocks ahead.
 */
final class PerfStage {

    private static final String SPEC = System.getProperty("stonebreak.perf.stage");
    private static boolean asked, stocked;
    /** Campfires and meat racks, which get their food once the client has them. */
    private static final List<BlockPos> larders = new CopyOnWriteArrayList<>();
    private static volatile boolean laid;
    private static volatile boolean built = SPEC == null || SPEC.isBlank();

    private PerfStage() {
    }

    /** Asks the server for the stage once; true when it stands (or there is none). */
    static boolean build(World client) {
        if (built) return true;
        var server = MultiplayerSession.getServer();
        if (laid && !stocked && larders.stream().allMatch(p -> client.getBlockAt(p.x(), p.y(), p.z()) != BlockType.AIR)) {
            stocked = true;
            server.executeOnTick(() -> {
                larders.forEach(p -> stock(server.worldContext().world(), p));
                built = true;
            });
        }
        if (asked) return false;
        var player = Game.getPlayer();
        if (server == null || player == null) return false;
        Vector3d eye = new Vector3d(player.getCamera().getPosition());
        if (!client.isColumnReadyAt((long) Math.floor(eye.x), (long) Math.floor(eye.z))) return false;
        asked = true;
        Vector3f front = new Vector3f(player.getCamera().getFront());
        server.executeOnTick(() -> {
            World world = server.worldContext().world();
            if (world != null) lay(world, server.worldContext().entityManager(), eye, front);
            laid = true;
        });
        return false;
    }

    private static void lay(World world, EntityManager mobs, Vector3d eye, Vector3f front) {
        String[] p = SPEC.split(":");
        String[] names = p[0].split(",");
        BlockType[] types = new BlockType[names.length];
        EntityType[] mobTypes = new EntityType[names.length];
        for (int i = 0; i < names.length; i++) {
            String name = names[i].trim().toUpperCase(java.util.Locale.ROOT);
            if (name.startsWith("@")) mobTypes[i] = EntityType.valueOf(name.substring(1));
            else types[i] = BlockType.valueOf(name);
        }
        String[] grid = p[1].split("x");
        int across = Integer.parseInt(grid[0]), deep = Integer.parseInt(grid[1]);
        boolean wall = p.length > 2 && "wall".equals(p[2]);
        int spacing = wall || p.length < 3 ? (wall ? 1 : 2) : Integer.parseInt(p[2]);
        int below = p.length > 3 ? Integer.parseInt(p[3]) : 5;
        Facing look = Facing.fromLook(front.x, front.z);
        int ax = look.dx(), az = look.dz(), rx = -az, rz = ax; // ahead, and to the right
        int x0 = (int) Math.floor(eye.x), z0 = (int) Math.floor(eye.z);
        int floor = (int) Math.floor(eye.y) - below - 1;
        Facing toCamera = SboFacing.placedFacing(front.x, front.z);
        int placed = 0;
        if (wall) {
            for (int h = 0; h < deep; h++) {
                for (int i = 0; i < across; i++) {
                    int side = i - across / 2;
                    place(world, x0 + ax * 6 + rx * side, floor + 1 + h, z0 + az * 6 + rz * side,
                            types[placed++ % types.length], toCamera);
                }
            }
        } else {
            int half = across * spacing / 2 + 2;
            for (int d = 1; d <= deep * spacing + 4; d++) {
                for (int side = -half; side <= half; side++) {
                    SimBlockEdits.set(world, x0 + ax * d + rx * side, floor, z0 + az * d + rz * side, BlockType.STONE);
                }
            }
            for (int d = 0; d < deep; d++) {
                for (int i = 0; i < across; i++) {
                    int side = (i - across / 2) * spacing, ahead = 3 + d * spacing;
                    int x = x0 + ax * ahead + rx * side, z = z0 + az * ahead + rz * side;
                    int which = placed++ % types.length;
                    if (mobTypes[which] != null) mobs.spawnEntity(mobTypes[which], new Vector3d(x + 0.5, floor + 2.5, z + 0.5));
                    else place(world, x, floor + 1, z, types[which], toCamera);
                }
            }
        }
        System.out.println("[perf] stage: " + placed + " things (" + p[0] + ") at y " + (floor + 1));
    }

    private static void place(World world, int x, int y, int z, BlockType type, Facing toCamera) {
        if (type == TorchBlock.block()) {
            SimBlockEdits.set(world, x, y, z, type, TorchState.ground().toStateString());
            return;
        }
        // An animated block has its state from the start: that is how a client finds it.
        String state = type == BlockType.CAMPFIRE ? new CampfireState(new BlockPos(x, y, z)).toStateString() : null;
        if (!SimBlockEdits.set(world, x, y, z, type, state)) {
            System.err.println("[perf] stage cell " + x + "," + y + "," + z + " is not loaded");
            return;
        }
        if (type == BlockType.CHEST) world.getChestRegistry().onBlockPlaced(world, x, y, z);
        if (type == BlockType.FURNACE && world.getFurnaceRegistry() != null) {
            world.getFurnaceRegistry().onBlockPlaced(world, x, y, z, type);
        }
        if (type == BlockType.CAMPFIRE || type == BlockType.MEAT_RACK) larders.add(new BlockPos(x, y, z));
        if (type == BlockType.CHEST || type == BlockType.FURNACE || type == BlockType.BEDROLL) {
            world.setBlockFacing(x, y, z, toCamera);
        }
    }

    private static void stock(World world, BlockPos at) {
        if (world.getBlockAt(at.x(), at.y(), at.z()) == BlockType.CAMPFIRE) {
            world.setBlockStateAt(at.x(), at.y(), at.z(), cookingState());
            world.serverSinks().states().onServerStateChange(at.x(), at.y(), at.z());
            return;
        }
        var racks = world.getMeatRackRegistry();
        racks.onBlockPlaced(world, at.x(), at.y(), at.z());
        for (ItemType food : foods()) racks.get(at).hang(new ItemStack(food, 1));
        racks.persist(world, at);
    }

    /**
     * A fire only its viewers know of: the server has no record of it, so nothing on it is ever done and hops off. Each
     * stone's food began 4 seconds after the one before.
     */
    private static String cookingState() {
        List<ItemType> foods = foods();
        StringJoiner cook = new StringJoiner(",", CampfireState.PREFIX + "state=" + CampfireState.LIT + ";cook=", "");
        for (int i = 0; i < CampfireState.SLOTS; i++) cook.add(foods.get(i % foods.size()).getId() + "@" + -4 * i);
        return cook.toString();
    }

    /** What can be cooked and eaten. */
    private static List<ItemType> foods() {
        List<ItemType> foods = new ArrayList<>();
        for (SmeltingRecipe recipe : Game.getInstance().getSmeltingManager().getAllRecipes()) {
            for (ItemType type : ItemType.values()) {
                if (type.isFood() && recipe.matches(new ItemStack(type, 1))) foods.add(type);
            }
        }
        return foods;
    }
}
