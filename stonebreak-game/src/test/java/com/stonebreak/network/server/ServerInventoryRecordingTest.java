package com.stonebreak.network.server;

import com.openmason.engine.net.ServerConnection;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.container.ChestRegistry;
import com.stonebreak.blocks.container.Containers;
import com.stonebreak.blocks.furnace.FurnaceState;
import com.stonebreak.blocks.furnace.FurnaceStateRegistry;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.crafting.SmeltingRecipeLoader;
import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemStackStateCodec;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.StackRow;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S.Action;
import com.stonebreak.network.packet.player.ContainerActionC2S.ContainerKind;
import com.stonebreak.network.packet.player.ContainerActionC2S.Region;
import com.stonebreak.network.server.handlers.ContainerActionProcessor;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@code inventory-steps.txt}: what thousands of random steps do to a player's inventory and to the chest or furnace he has open. The native server
 * replays the same file (native/tests/game/server_goods_test.cpp), so both follow the same rules.
 *
 * <p>A line is a step, {@code >}, its answer, and every place that is another one now: 0-35 the slots, 36 the cursor, 37-46 worn, 47 the selected slot,
 * 48 what is in hand, 49-51 the furnace's slots, 52-78 the chest's. Nothing is {@code -}. {@code -Dstonebreak.inventorySteps.record=true} writes the file anew.
 */
class ServerInventoryRecordingTest {

    private static final Path FILE = Path.of("src/test/resources/network/inventory-steps.txt");
    private static final int GAMES = 56, STEPS = 110;
    private static final BlockPos FURNACE = new BlockPos(1, 64, 1), CHEST = new BlockPos(3, 64, 1), NOTHING = new BlockPos(5, 64, 1);

    private final SmeltingManager smelting = new SmeltingManager();

    @Test
    void everyStepDoesWhatWasRecorded() throws IOException {
        SmeltingRecipeLoader.loadFromSBOs(smelting);
        if (Boolean.getBoolean("stonebreak.inventorySteps.record")) {
            Files.write(FILE, record());
        }
        List<String> lines = Files.readAllLines(FILE);
        Game game = null;
        for (int i = 0; i < lines.size(); i++) {
            String step = lines.get(i).substring(0, lines.get(i).indexOf(" >"));
            if (game == null || step.equals("new")) game = new Game();
            assertEquals(lines.get(i), step + " >" + game.run(step), "line " + (i + 1));
        }
    }

    // ---- one inventory, a furnace and a chest

    private final class Game {
        final ServerPlayer player = new ServerPlayer(mock(ServerConnection.class, withSettings().stubOnly()), 1);
        final ServerInventory inventory = player.inventory();
        final ServerWorldContext ctx = mock(ServerWorldContext.class, withSettings().stubOnly());
        final ContainerActionProcessor clicks = new ContainerActionProcessor(smelting);
        final FurnaceState furnace;
        final StackRow chest;
        List<String> places;

        Game() {
            Containers containers = new Containers(null, null);
            FurnaceStateRegistry furnaces = containers.furnaces();
            ChestRegistry chests = containers.chests();
            World world = mock(World.class, withSettings().stubOnly());
            when(world.getFurnaceRegistry()).thenReturn(furnaces);
            when(world.getChestRegistry()).thenReturn(chests);
            when(world.getBlockAt(FURNACE.x(), FURNACE.y(), FURNACE.z())).thenReturn(BlockType.FURNACE);
            when(world.getBlockAt(CHEST.x(), CHEST.y(), CHEST.z())).thenReturn(BlockType.CHEST);
            when(world.getBlockAt(NOTHING.x(), NOTHING.y(), NOTHING.z())).thenReturn(BlockType.STONE);
            when(ctx.world()).thenReturn(world);
            player.updateState(2, 64, 1, 0, 0);
            furnace = furnaces.getOrCreate(FURNACE);
            chest = chests.getOrCreate(CHEST).getSlots();
            places = places();
        }

        List<String> places() {
            List<String> out = new ArrayList<>(List.of(inventory.encode().split("\\|")));
            for (ItemStack s : List.of(furnace.getIngredient(), furnace.getFuel(), furnace.getOutput())) out.add(ItemStackStateCodec.encode(s));
            for (ItemStack s : chest) out.add(ItemStackStateCodec.encode(s));
            return out;
        }

        /** The answer and what is different. */
        String run(String step) {
            StringBuilder out = new StringBuilder(" ").append(answer(step.split(" ")));
            List<String> now = places();
            for (int i = 0; i < now.size(); i++) {
                if (!now.get(i).equals(places.get(i))) out.append(' ').append(i).append('=').append(now.get(i).equals(ItemStackStateCodec.EMPTY_TOKEN) ? "-" : now.get(i));
            }
            places = now;
            return out.toString();
        }

        private String answer(String[] s) {
            int[] n = new int[s.length];
            for (int i = 1; i < s.length; i++) n[i] = s[i].matches("-?\\d+") ? Integer.parseInt(s[i]) : 0;
            return switch (s[0]) {
                case "new" -> ".";
                case "slot" -> { inventory.setSlot(n[1], ItemStackStateCodec.decode(s[2])); yield "."; }
                case "worn" -> { inventory.setEquipment(EquipmentSlot.at(n[1]), ItemStackStateCodec.decode(s[2])); yield "."; }
                case "cursor" -> { inventory.setCarried(ItemStackStateCodec.decode(s[1])); yield "."; }
                case "furnace" -> {
                    ItemStack stack = ItemStackStateCodec.decode(s[2]);
                    if (n[1] == 0) furnace.setIngredient(stack);
                    else if (n[1] == 1) furnace.setFuel(stack);
                    else furnace.setOutput(stack);
                    yield ".";
                }
                case "chest" -> { chest.set(n[1], ItemStackStateCodec.decode(s[2])); yield "."; }
                case "select" -> yes(inventory.selectHotbarSlot(n[1]));
                case "count" -> "" + inventory.countOf(n[1]);
                case "debit" -> yes(inventory.debit(n[1], n[2]));
                case "toss" -> token(inventory.debitStack(n[1], n[2]));
                case "toss-state" -> token(inventory.debitStack(n[1], n[2], state(s[3])));
                case "eat" -> yes(inventory.consumeHeldFood(n[1]));
                case "place" -> token(inventory.debitOneWithAutoSwitch(n[1]));
                case "add" -> "" + inventory.add(n[1], n[2], state(s[3]));
                case "room" -> "" + inventory.roomFor(n[1], n[2], state(s[3]));
                case "refund" -> "" + inventory.addToSelectedFirst(n[1], state(s[2]));
                case "saved" -> {
                    StringBuilder out = new StringBuilder();
                    for (ItemStack stack : inventory.persistedSlots()) out.append(out.isEmpty() ? "" : "|").append(ItemStackStateCodec.encode(stack));
                    yield out.toString();
                }
                case "click" -> click(n);
                default -> throw new IllegalArgumentException(s[0]);
            };
        }

        private String click(int[] n) {
            BlockPos at = n[1] == 1 ? NOTHING : n[2] == ContainerKind.FURNACE ? FURNACE : CHEST;
            try {
                return yes(clicks.apply(player, new ContainerActionC2S(at.x(), at.y(), at.z(), (byte) n[2], (byte) n[3], (byte) n[4], (byte) n[5],
                    (byte) n[6], (byte) n[7], (short) n[8], false), ctx));
            } catch (RuntimeException e) {
                return "failed";
            }
        }
    }

    private static String yes(boolean v) {
        return v ? "yes" : "no";
    }

    private static String token(ItemStack s) {
        return s == null ? "none" : ItemStackStateCodec.encode(s);
    }

    private static String state(String word) {
        return word.equals("none") ? null : word.equals("blank") ? "" : word;
    }

    // ---- making it up

    private final Random random = new Random(482);

    private <T> T any(List<T> of) {
        return of.get(random.nextInt(of.size()));
    }

    private static final List<Item> ITEMS = List.of(BlockType.STONE, BlockType.DIRT, BlockType.WOOD, BlockType.SAND, ItemType.STICK, ItemType.WOODEN_BUCKET,
        ItemType.WOODEN_BUCKET, ItemType.BANANA, ItemType.RAW_BEEF, ItemType.TINKERING_TOOLS, ItemType.WOODEN_PICKAXE);

    private String state(Item item) {
        if (item != ItemType.WOODEN_BUCKET) return random.nextInt(30) == 0 ? any(List.of("odd", "blank")) : "none";
        return any(List.of("none", ItemType.BUCKET_STATE_EMPTY, ItemType.BUCKET_STATE_EMPTY, ItemType.BUCKET_STATE_WATER, "milk"));
    }

    private int count(Item item) {
        int most = item.getMaxStackSize();
        return switch (random.nextInt(8)) {
            case 0 -> most;
            case 1 -> Math.max(1, most - 1);
            case 2 -> most + 1 + random.nextInt(40);
            case 3 -> 1;
            default -> 1 + random.nextInt(most);
        };
    }

    private String stack() {
        if (random.nextInt(6) == 0) return ItemStackStateCodec.EMPTY_TOKEN;
        Item item = any(ITEMS);
        String state = state(item);
        return ItemStackStateCodec.encode(new ItemStack(item, count(item), state.equals("none") || state.equals("blank") ? null : state));
    }

    /** A number that is mostly an item's. */
    private int number(Item item) {
        return switch (random.nextInt(25)) {
            case 0 -> 0;
            case 1 -> 9999;
            default -> item.getId();
        };
    }

    private List<String> record() {
        List<String> lines = new ArrayList<>();
        for (int g = 0; g < GAMES; g++) {
            Game game = new Game();
            List<String> first = new ArrayList<>(List.of("new"));
            // From nearly empty to full.
            int filled = g % 4 == 0 ? 36 : random.nextInt(30);
            for (int i = 0; i < filled; i++) first.add("slot " + (filled == 36 ? i : random.nextInt(36)) + " " + stack());
            for (int i = 0; i < 6; i++) first.add("chest " + random.nextInt(27) + " " + stack());
            for (String step : first) lines.add(step + " >" + game.run(step));
            for (int i = 0; i < STEPS; i++) {
                String step = step(game);
                lines.add(step + " >" + game.run(step));
            }
        }
        return lines;
    }

    private String step(Game game) {
        ItemStack held = game.inventory.slot(game.inventory.selectedHotbarSlot());
        Item item = random.nextInt(2) == 0 && !held.isEmpty() ? held.getItem() : any(ITEMS);
        return switch (random.nextInt(40)) {
            case 0 -> "slot " + (random.nextInt(38) - 1) + " " + stack();
            case 1 -> "worn " + random.nextInt(10) + " " + (random.nextBoolean() ? "I:" + ItemType.TINKERING_TOOLS.getId() + ":1" : stack());
            case 2, 3 -> "cursor " + stack();
            case 4 -> {
                int at = random.nextInt(3);
                yield "furnace " + at + " " + (at == 2 ? "I:" + ItemType.STICK.getId() + ":" + (1 + random.nextInt(80)) : stack());
            }
            case 5 -> "chest " + random.nextInt(27) + " " + stack();
            case 6, 7 -> "select " + (random.nextInt(11) - 1);
            case 8 -> "debit " + number(item) + " " + (random.nextInt(50) - 1);
            case 9 -> "toss " + number(item) + " " + (random.nextInt(70) - 1);
            case 10 -> "toss-state " + number(item) + " " + (random.nextInt(40) - 1) + " " + state(item);
            case 11 -> "eat " + number(item);
            case 12, 13 -> "place " + number(item);
            case 14 -> "add " + number(item) + " " + (random.nextInt(150) - 1) + " " + state(item);
            case 15 -> "room " + number(item) + " " + (random.nextInt(300) - 1) + " " + state(item);
            case 16 -> "refund " + number(item) + " " + state(item);
            case 17 -> random.nextInt(6) == 0 ? "saved" : "count " + number(item);
            default -> click(game);
        };
    }

    private String click(Game game) {
        boolean carries = !game.inventory.carried().isEmpty();
        int kind = any(List.of((int) ContainerKind.FURNACE, (int) ContainerKind.INVENTORY, (int) ContainerKind.CHEST));
        int action = random.nextInt(20) == 0 ? random.nextInt(18) - 1 : carries
            ? any(List.of(Action.PUT_ALL, Action.MERGE, Action.MERGE, Action.SWAP, Action.SWAP, Action.DROP_ONE, Action.DROP_ONE, Action.TAKE_ONE, Action.TAKE_ONE,
                Action.GATHER, Action.QUICK_MOVE))
            : any(List.of(Action.TAKE_ALL, Action.TAKE_ALL, Action.SPLIT_HALF, Action.SPLIT_HALF, Action.TAKE_ONE, Action.QUICK_MOVE, Action.QUICK_MOVE, Action.QUICK_MOVE,
                Action.TAKE_OUTPUT, Action.SORT));
        if (action == Action.DEPOSIT_CARRIED || action == Action.DROP_CARRIED) action = Action.SORT; // those are about the world
        int region = region(kind, action);
        if (random.nextInt(25) == 0) region = random.nextInt(13) - 1;
        boolean origin = action == Action.SWAP && random.nextBoolean();
        int from = origin ? random.nextInt(15) == 0 ? random.nextInt(11) : random.nextInt(2) : Region.NONE;
        return "click " + (random.nextInt(25) == 0 ? 1 : 0) + " " + kind + " " + region + " " + slot(game, region, carries ? action == Action.SWAP ? Look.FULL : random.nextInt(3) == 0 ? Look.ANY : Look.SAME : Look.FULL) + " " + from + " " + slot(game, from, random.nextBoolean() ? Look.ANY : Look.EMPTY) + " "
            + action + " " + (random.nextInt(40) == 0 ? -1 : 0);
    }

    private int region(int kind, int action) {
        if (action == Action.TAKE_OUTPUT) return Region.FURNACE_OUT;
        if (random.nextInt(3) == 0) return random.nextBoolean() ? Region.PLAYER_HOTBAR : Region.PLAYER_MAIN;
        return switch (kind) {
            case ContainerKind.FURNACE -> Region.FURNACE_ING + random.nextInt(3);
            case ContainerKind.CHEST -> Region.CHEST_SLOTS;
            default -> random.nextInt(3) == 0 ? Region.EQUIPMENT : random.nextInt(2);
        };
    }

    private enum Look { ANY, FULL, EMPTY, SAME }

    /** A slot: any, or the next one of a kind if there is one; SAME has what the cursor has. */
    private int slot(Game game, int region, Look look) {
        int size = switch (region) {
            case Region.PLAYER_HOTBAR -> 9;
            case Region.EQUIPMENT -> 10;
            default -> 27;
        };
        if (random.nextInt(30) == 0) return random.nextInt(40) - 2;
        int at = random.nextInt(size);
        for (int i = 0; i < size; i++, at = (at + 1) % size) {
            ItemStack s = switch (region) {
                case Region.PLAYER_HOTBAR -> game.inventory.slot(at);
                case Region.PLAYER_MAIN -> game.inventory.slot(9 + at);
                case Region.EQUIPMENT -> game.inventory.equipment(EquipmentSlot.at(at));
                case Region.CHEST_SLOTS -> game.chest.get(at);
                default -> null;
            };
            if (s == null || switch (look) {
                case ANY -> true;
                case FULL -> !s.isEmpty();
                case EMPTY -> s.isEmpty();
                case SAME -> s.getItem() == game.inventory.carried().getItem();
            }) break;
        }
        return at;
    }
}
