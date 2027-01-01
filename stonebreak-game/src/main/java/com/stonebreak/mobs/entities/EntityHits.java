package com.stonebreak.mobs.entities;

import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_crossing;
import com.stonebreak.abi.Scratch;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongFunction;

/**
 * Which creatures a ray enters, by the boxes around their models ({@code sbg_entities_cross}). What the ray is (a shot's way, a swing) and who may be
 * hit by it is for the callers ({@link ProjectileSweep}).
 */
final class EntityHits {

    private static final int ROOM = 64;

    private EntityHits() {
    }

    /** Those of {@code em} that {@code origin + t * direction} enters at {@code t <= maxT}, their boxes grown by {@code margin}, the nearest first. */
    static List<ProjectileSweep.Crossing> along(EntityManager em, double ox, double oy, double oz, double dx, double dy, double dz, float maxT, float margin) {
        MemorySegment all = em.handle();
        if (all != null) {
            List<ProjectileSweep.Crossing> found = ask((from, way, out, cap) -> LivingAbi.sbg_entities_cross(all, from, way, maxT, margin, out, cap),
                EntityHost::of, ox, oy, oz, dx, dy, dz);
            Reference.reachabilityFence(em); // it is asked for the models' boxes meanwhile
            return found;
        }
        // A stub that only names its creatures.
        List<LivingEntity> some = em.getLivingEntities();
        some.forEach(LivingEntity::tellHitBox);
        try (Scratch s = Scratch.open()) {
            MemorySegment handles = s.bytes(8L * Math.max(1, some.size()));
            for (int i = 0; i < some.size(); i++) handles.setAtIndex(ValueLayout.ADDRESS, i, some.get(i).handle());
            return ask((from, way, out, cap) -> LivingAbi.sbg_living_cross(handles, some.size(), from, way, maxT, margin, out, cap), i -> some.get((int) i),
                ox, oy, oz, dx, dy, dz);
        }
    }

    private interface Question {
        int ask(MemorySegment from, MemorySegment way, MemorySegment out, int cap);
    }

    private static List<ProjectileSweep.Crossing> ask(Question question, LongFunction<Entity> named, double ox, double oy, double oz, double dx, double dy, double dz) {
        try (Scratch s = Scratch.open()) {
            MemorySegment from = doubles(s, ox, oy, oz), way = doubles(s, dx, dy, dz);
            int room = ROOM;
            MemorySegment out = s.bytes(room * sbg_crossing.BYTES);
            int n = EntityHost.check(question.ask(from, way, out, room));
            if (n > room) {
                room = n;
                out = s.bytes(room * sbg_crossing.BYTES);
                n = Math.min(room, EntityHost.check(question.ask(from, way, out, room)));
            }
            if (n == 0) return List.of();
            List<ProjectileSweep.Crossing> found = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                long at = i * sbg_crossing.BYTES;
                if (named.apply(sbg_crossing.get_who(out, at)) instanceof LivingEntity living) {
                    found.add(new ProjectileSweep.Crossing(living, sbg_crossing.get_at(out, at)));
                }
            }
            return found;
        }
    }

    private static MemorySegment doubles(Scratch s, double x, double y, double z) {
        MemorySegment to = s.bytes(24);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 0, x);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 1, y);
        to.setAtIndex(ValueLayout.JAVA_DOUBLE, 2, z);
        return to;
    }
}
