package com.stonebreak.mobs.entities;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.LivingAbi.sbg_blow;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_around;
import com.stonebreak.abi.ThingsAbi.sbg_in_area;
import com.stonebreak.abi.ThingsAbi.sbg_thing_host;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.core.Game;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What libstonebreak's drops, shots and areas ({@code stonebreak/things.h}) ask of this side and tell it: who is around them, what a player takes, what
 * a spell does to whom it reaches, and what is seen of it all.
 */
final class ThingHost {

    private static final DamageSource[] SOURCES = DamageSource.values();
    static final MemorySegment FUNCTIONS = functions();

    /** The creatures a stub of a manager named last: libstonebreak reads them at once. */
    private static final ThreadLocal<MemorySegment> NAMED = new ThreadLocal<>();

    /** Somebody in an area, and how far the nearest part of its model is from the middle. */
    record Reached(LivingEntity entity, double distance) {
    }

    /** Who steers a thing that follows a view. */
    interface Watched {
        /** Writes the eye and the way it looks; {@code SBG_SEES*}. */
        int sees(Vector3d eye, Vector3f look);
    }

    private ThingHost() {
    }

    /** One tick of a thing, as its list does it. */
    static void tick(Entity thing, float seconds) {
        try {
            EntityHost.check(com.stonebreak.abi.LivingAbi.sbg_entity_tick(thing.handle(), seconds));
        } finally {
            Reference.reachabilityFence(thing);
        }
    }

    /** The values of a kind of its own, which stay where they are as long as the entity does. */
    static MemorySegment values(Entity thing, MemorySegment at, long bytes) {
        if (at.address() == 0) throw new IllegalStateException(thing.getType() + " is not what it was made as");
        return at.reinterpret(bytes);
    }

    @FunctionalInterface
    private interface Ask {
        int of(Entity thing);
    }

    private static int ask(long who, Ask what) {
        return EntityHost.answer(() -> {
            Entity thing = EntityHost.of(who);
            if (thing == null) throw new IllegalStateException("entity " + who + " is gone");
            return what.of(thing);
        });
    }

    private interface Tell {
        void of(Entity thing);
    }

    private static int tell(long who, Tell what) {
        return ask(who, e -> {
            what.of(e);
            return GameAbi.SBG_OK;
        });
    }

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment host = sbg_thing_host.allocate(forever);
        sbg_thing_host.set_around(host, ThingsAbi.sbg_thing_host_around.pointer((user, who, out) ->
            tell(who, e -> around(e, out.reinterpret(sbg_around.BYTES))), forever));
        sbg_thing_host.set_block(host, ThingsAbi.sbg_thing_host_block.pointer((user, who, x, y, z) -> ask(who, e -> {
            BlockType block = e.world == null ? null : e.world.getBlockAt(x, y, z);
            return block == null ? GameAbi.SBG_NONE : block.getId();
        }), forever));
        sbg_thing_host.set_showed(host, ThingsAbi.sbg_thing_host_showed.pointer((user, who, what, seconds) -> tell(who, e -> {
            switch (e) {
                case FireBolt bolt when what == ThingsAbi.SBG_SHOWED_BURST -> bolt.showBurst();
                case FireBolt bolt -> bolt.showFlight();
                case LightOrb orb -> orb.updateClientVisuals(seconds);
                default -> { }
            }
        }), forever));
        sbg_thing_host.set_take(host, ThingsAbi.sbg_thing_host_take.pointer((user, who, count) -> ask(who, e -> ((Drop) e).taken(count)), forever));
        sbg_thing_host.set_spares(host, ThingsAbi.sbg_thing_host_spares.pointer((user, who, creature) ->
            ask(who, e -> ((Arrow) e).spares((LivingEntity) EntityHost.of(creature)) ? 1 : 0), forever));
        sbg_thing_host.set_hit_local(host, ThingsAbi.sbg_thing_host_hit_local.pointer((user, who, amount) ->
            tell(who, e -> Game.getPlayer().damage(amount)), forever));
        sbg_thing_host.set_dealt(host, ThingsAbi.sbg_thing_host_dealt.pointer((user, victim, owner, blow, cost, killed, here) -> tell(victim, e ->
            dealt((LivingEntity) e, owner, blow.reinterpret(sbg_blow.BYTES), cost, killed != 0, here != 0)), forever));
        sbg_thing_host.set_sees(host, ThingsAbi.sbg_thing_host_sees.pointer((user, who, eye, look) -> ask(who, e -> {
            Vector3d from = new Vector3d();
            Vector3f way = new Vector3f();
            int sees = ((Watched) e).sees(from, way);
            put(eye, from.x, from.y, from.z);
            MemorySegment to = look.reinterpret(12);
            to.setAtIndex(ValueLayout.JAVA_FLOAT, 0, way.x);
            to.setAtIndex(ValueLayout.JAVA_FLOAT, 1, way.y);
            to.setAtIndex(ValueLayout.JAVA_FLOAT, 2, way.z);
            return sees;
        }), forever));
        sbg_thing_host.set_meets(host, ThingsAbi.sbg_thing_host_meets.pointer((user, who, creature) ->
            ask(who, e -> ((RuneBolt) e).meets((LivingEntity) EntityHost.of(creature)) ? 1 : 0), forever));
        sbg_thing_host.set_pierced(host, ThingsAbi.sbg_thing_host_pierced.pointer((user, who, creature, flown) ->
            tell(who, e -> ((RuneBolt) e).pierced((LivingEntity) EntityHost.of(creature), flown)), forever));
        sbg_thing_host.set_landed(host, ThingsAbi.sbg_thing_host_landed.pointer((user, who, creature, flown, in, count) ->
            tell(who, e -> ((RuneBolt) e).landed(creature == GameAbi.SBG_NONE ? null : (LivingEntity) EntityHost.of(creature), flown, reached(in, count))), forever));
        sbg_thing_host.set_pulsed(host, ThingsAbi.sbg_thing_host_pulsed.pointer((user, who, strike, in, count) ->
            tell(who, e -> ((RuneZone) e).strike(strike == ThingsAbi.SBG_STRIKE_ARRIVAL, reached(in, count))), forever));
        sbg_thing_host.set_ended(host, ThingsAbi.sbg_thing_host_ended.pointer((user, who) -> tell(who, e -> ((RuneZone) e).ended()), forever));
        return host;
    }

    // ---- Who is there -----------------------------------------------------------------------------------------------------------------------

    private static void around(Entity e, MemorySegment out) {
        World world = e.world;
        EntityManager em = e instanceof Drop ? (world == null ? null : world.getEntityManager()) : OwningEntityManager.of(e);
        if (em != null && em.handle() != null) {
            sbg_around.set_all(out, em.handle());
        } else if (em != null) {
            // A stub that only names its entities.
            name(em, out);
        }
        sbg_around.set_here(out, Game.getWorld() == world ? 1 : 0);
        if (e instanceof Arrow && (world == null || world.getPlayerLocator() == null || world.getPlayerLocator() == PlayerLocator.NONE)) {
            Player player = Game.getPlayer();
            if (player == null || player.isDead()) return;
            Vector3d feet = player.getPosition();
            sbg_around.set_local(out, 1);
            sbg_around.set_feet(out, 0, feet.x);
            sbg_around.set_feet(out, 1, feet.y);
            sbg_around.set_feet(out, 2, feet.z);
        }
    }

    private static void name(EntityManager stub, MemorySegment out) {
        Set<Entity> named = new LinkedHashSet<>(stub.getAllEntities());
        named.addAll(stub.getLivingEntities());
        sbg_around.set_some(out, handles(List.copyOf(named)));
        sbg_around.set_count(out, named.size());
    }

    /** Their {@code sbg_entity*}, as good as this thread's next call of this. */
    static MemorySegment handles(List<? extends Entity> some) {
        MemorySegment handles = Arena.ofAuto().allocate(ValueLayout.ADDRESS, Math.max(1, some.size()));
        for (int i = 0; i < some.size(); i++) {
            if (some.get(i) instanceof LivingEntity living) living.tellHitBox();
            handles.setAtIndex(ValueLayout.ADDRESS, i, some.get(i).handle());
        }
        NAMED.set(handles);
        return handles;
    }

    private static List<Reached> reached(MemorySegment in, int count) {
        if (count == GameAbi.SBG_NONE) return null;
        MemorySegment rows = in.reinterpret(count * sbg_in_area.BYTES);
        List<Reached> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long at = i * sbg_in_area.BYTES;
            out.add(new Reached((LivingEntity) EntityHost.of(sbg_in_area.get_who(rows, at)), sbg_in_area.get_distance(rows, at)));
        }
        return out;
    }

    /**
     * Who gets the credit for a shot. Where there is no server to send it, the player here shot it: his stats are counted with the blow already, and an
     * arrow's Quarry and Study begin now. A server tells the player who shot it, and never counts it for its host.
     */
    private static void dealt(LivingEntity victim, int owner, MemorySegment blow, float cost, boolean killed, boolean here) {
        if (!(cost > 0f)) return;
        DamageSource source = SOURCES[sbg_blow.get_source(blow)];
        if (here) {
            Player player = Game.getPlayer();
            if (player != null && source == DamageSource.ARROW) player.getRangerAbilities().onPlayerArrowHit(player, victim);
        } else if (owner >= 0) {
            MultiplayerSession.sendKillCredit(owner, victim, cost, killed, source,
                new DamageRoll(sbg_blow.get_amount(blow), sbg_blow.get_crit(blow) != 0, sbg_blow.get_saved(blow) != 0));
        }
    }

    // ---- Values ----------------------------------------------------------------------------------------------------------------------------

    private static void put(MemorySegment at, double x, double y, double z) {
        MemorySegment to = at.reinterpret(24);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 0, x);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 1, y);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 2, z);
    }
}
