package com.stonebreak.vehicles;

import com.stonebreak.abi.VehiclesAbi;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityHost;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Reference;
import java.util.List;

/** What a world's tick does about seats, for entities in no world. */
final class RiderSystem {

    static final float PLAYER_SIT_DROP = VehiclesAbi.SBG_SIT_DROP;

    private RiderSystem() {
    }

    private interface Call {
        int run(MemorySegment all, int count);
    }

    private static void with(List<? extends Entity> entities, Call call) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment all = arena.allocate(ValueLayout.ADDRESS, entities.size());
            for (int i = 0; i < entities.size(); i++) all.setAtIndex(ValueLayout.ADDRESS, i, entities.get(i).handle());
            EntityHost.check(call.run(all, entities.size()));
        } finally {
            Reference.reachabilityFence(entities);
        }
    }

    static void updateServer(List<? extends Entity> entities) {
        with(entities, VehiclesAbi::sbg_vehicles_serve);
    }

    static void updateClient(List<? extends Entity> entities, int localPlayerId) {
        with(entities, (all, count) -> VehiclesAbi.sbg_vehicles_follow(all, count, localPlayerId));
    }

    static float playerOffset(Entity vehicle) {
        return VehiclesAbi.sbg_vehicle_player_offset(vehicle.handle());
    }
}
