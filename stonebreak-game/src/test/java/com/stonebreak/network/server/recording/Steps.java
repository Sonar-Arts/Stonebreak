package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.network.packet.world.CheatsSetC2S;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * A quiet scene written as what happens one after the other: {@link #write} says it with {@link #step}, {@link #pause} and {@link #during}, and the
 * ticks are counted here. The second player is a guest, over TCP. What a step does is looked up when it is its turn, so it may use the stages.
 */
abstract class Steps implements Scene {

    /** The host and the guest; null before the first tick, and the guest in a scene for one. */
    protected Stage s, o;
    /** The scene's ground. */
    protected int x, y, z;

    private final String name;
    private final int players;
    private final List<List<Runnable>> plan = new ArrayList<>();
    private int now;

    Steps(String name, int players) {
        this.name = name;
        this.players = players;
    }

    /** What happens. Called once, before anybody is there. */
    protected abstract void write();

    /** These, one tick after the other. */
    protected final void step(Runnable... each) {
        for (Runnable what : each) at(now++, what);
    }

    protected final void pause(int ticks) {
        now += ticks;
    }

    /** In each of the next ticks, with its number from 0. */
    protected final void during(int ticks, IntConsumer what) {
        for (int i = 0; i < ticks; i++) {
            int n = i;
            step(() -> what.accept(n));
        }
    }

    private void at(int tick, Runnable what) {
        while (plan.size() <= tick) plan.add(new ArrayList<>());
        plan.get(tick).add(what);
    }

    private List<List<Runnable>> plan() {
        if (plan.isEmpty()) write();
        return plan;
    }

    @Override
    public final String name() { return name; }

    @Override
    public final boolean quiet() { return true; }

    @Override
    public final int players() { return players; }

    @Override
    public boolean remote(int player) { return player == 1; }

    @Override
    public final int ticks() {
        plan();
        return Math.max(now, plan.size());
    }

    @Override
    public final void play(int tick, Stage stage) {
        if (tick == 0) {
            s = stage;
            o = stage.other();
            x = s.x0;
            y = s.y0;
            z = s.z0;
        }
        if (answers()) for (Stage who : new Stage[] {s, o}) if (who != null) who.answer();
        if (tick < plan().size()) plan().get(tick).forEach(Runnable::run);
    }

    /** Whether the two say that they are there when the server asks, as every client does; a guest who never does is thrown out after half a minute. */
    protected boolean answers() { return true; }

    // ---- Short words for what most scenes need

    /** A floor of stone with cheats on or off, and both players on it, side by side. */
    protected final void begin(int half, boolean cheats) {
        s.floor(half, BlockType.STONE);
        s.send(new CheatsSetC2S(cheats));
        s.at(0.5, 0, 0.5, 90f);
        if (o != null) o.at(1.5, 0, 0.5, 90f);
    }

    /** The bag holds these from slot 0 on and nothing else. */
    protected static void bag(Stage who, ItemStack... stacks) {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = i < stacks.length ? stacks[i] : null;
            if (stack != null || !who.self().inventory().slot(i).isEmpty()) who.slot(i, stack);
        }
    }

    protected static ItemStack some(com.stonebreak.items.Item item, int count) {
        return new ItemStack(item, count);
    }

    protected static ItemStack some(com.stonebreak.items.Item item, int count, String state) {
        return new ItemStack(item, count, state);
    }

    /** A block by its name, for those that have no constant. */
    protected static BlockType block(String name) {
        for (BlockType b : BlockType.values()) if (b.name().equals(name)) return b;
        throw new IllegalArgumentException("no block " + name);
    }
}
