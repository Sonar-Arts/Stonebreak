package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_model_choice;
import com.stonebreak.abi.TerrainModelAbi.sbg_model_ref;
import com.stonebreak.abi.TerrainModelAbi.sbg_setup;
import com.stonebreak.abi.TerrainModelAbi.sbg_setup_step;
import com.stonebreak.world.generation.TerrainModelRef;
import com.stonebreak.world.generation.diffusion.NativeTiles;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoublePredicate;

/** A {@code sbg_model} of its own on a made-up machine, for tests. */
public final class NativeModel implements AutoCloseable {

    /** The model new worlds get. */
    static final String DEFAULT_MODEL = "checkpoints/exp2-r3";
    /** That of this process, on this machine. Only for what looks at files. */
    static final NativeModel GAME = new NativeModel(ModelHost.model(), Arena.global());

    private final Arena arena;
    public final MemorySegment model;

    public NativeModel(FakeMachine machine) {
        arena = Arena.ofShared();
        model = machine.create(arena);
    }

    private NativeModel(MemorySegment model, Arena arena) {
        this.model = model;
        this.arena = arena;
    }

    /** A new one on the machine this runs on, for the live tests. */
    static NativeModel ofThisMachine() {
        Arena arena = Arena.ofShared();
        return new NativeModel(ModelHost.create(new ModelHost.Here(), arena).reinterpret(arena, TerrainModelAbi::sbg_model_destroy), arena);
    }

    /** The pipeline's JSON about itself. */
    public String status() {
        return text((out, cap) -> TerrainModelAbi.sbg_model_status(model, out, cap));
    }

    public TerrainModels.Choice resolve(TerrainModelRef world) {
        String[] c = choose(world.path(), world.contentId(), false).split(" \\| ", 3);
        return new TerrainModels.Choice(c[0], Boolean.parseBoolean(c[1]), c[2].equals("null") ? null : c[2]);
    }

    public String place(int which) {
        return text((out, cap) -> TerrainModelAbi.sbg_model_place(model, which, out, cap));
    }

    public static String text(Scratch.TextCall call) {
        try (Scratch s = Scratch.open()) {
            return s.text(call);
        }
    }

    public String problem(String path) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> TerrainModelAbi.sbg_model_problem(model, s.of(path), out, cap));
        }
    }

    /** "path | content id" */
    public String ref(String path) {
        try (Scratch s = Scratch.open()) {
            MemorySegment r = s.bytes(sbg_model_ref.BYTES);
            GameLibrary.check(TerrainModelAbi.sbg_model_ref_of(model, s.of(path), r));
            return NativeApi.text(sbg_model_ref.get_path(r)) + " | " + NativeApi.text(sbg_model_ref.get_content_id(r));
        }
    }

    /** "path | own | notice" */
    public String choose(String path, String id, boolean use) {
        try (Scratch s = Scratch.open()) {
            MemorySegment c = s.bytes(sbg_model_choice.BYTES);
            GameLibrary.check(use ? TerrainModelAbi.sbg_model_use(model, s.of(path), s.of(id), c) : TerrainModelAbi.sbg_model_resolve(model, s.of(path), s.of(id), c));
            return NativeApi.text(sbg_model_choice.get_path(c)) + " | " + (sbg_model_choice.get_own(c) != 0) + " | " + NativeApi.text(sbg_model_choice.get_notice(c));
        }
    }

    /** All the setup says, a line for each thing. */
    public List<String> setup() {
        try (Scratch s = Scratch.open()) {
            MemorySegment o = s.bytes(sbg_setup.BYTES);
            GameLibrary.check(TerrainModelAbi.sbg_setup_get(model, o));
            List<String> out = new ArrayList<>();
            out.add("outcome " + sbg_setup.get_outcome(o) + " work " + (sbg_setup.get_work_needed(o) != 0) + " shows " + (TerrainModelAbi.sbg_setup_shows(model) != 0));
            out.add("activity " + NativeApi.text(sbg_setup.get_activity(o)));
            out.add("message " + NativeApi.text(sbg_setup.get_message(o)));
            for (int i = 0; i < TerrainModelAbi.SBG_STEPS; i++) {
                long at = sbg_setup.steps + i * sbg_setup_step.BYTES;
                out.add(i + " " + sbg_setup_step.get_status(o, at) + " " + sbg_setup_step.get_fraction(o, at) + " " + NativeApi.text(sbg_setup_step.get_detail(o, at)));
            }
            return out;
        }
    }

    /** A status's GPU memory, in the order of the fields; null for none. */
    public static List<String> reading(String status) {
        try (Scratch s = Scratch.open()) {
            MemorySegment v = s.bytes(TerrainModelAbi.sbg_vram.BYTES);
            if (GameLibrary.check(TerrainModelAbi.sbg_vram_parse(s.of(status), v)) != 0) return null;
            List<String> out = new ArrayList<>();
            for (long at : new long[] {TerrainModelAbi.sbg_vram.device, TerrainModelAbi.sbg_vram.gpu}) {
                String text = v.asSlice(at, 32).getString(0);
                out.add(text.isEmpty() ? "null" : text);
            }
            for (long at = TerrainModelAbi.sbg_vram.process; at < TerrainModelAbi.sbg_vram.BYTES; at += 8) out.add("" + v.get(java.lang.foreign.ValueLayout.JAVA_LONG, at));
            return out;
        }
    }

    /** What starting says: null when it is up. */
    public String start(DoublePredicate progress) {
        return waiting(progress, (fn, model) -> TerrainModelAbi.sbg_model_start(model, fn, MemorySegment.NULL));
    }

    public String waitForSetup(DoublePredicate progress) {
        return waiting(progress, (fn, model) -> TerrainModelAbi.sbg_setup_wait(model, fn, MemorySegment.NULL));
    }

    private interface Call {
        int run(MemorySegment progress, MemorySegment model);
    }

    private String waiting(DoublePredicate progress, Call call) {
        try (Arena a = Arena.ofConfined()) {
            int result = call.run(TerrainModelAbi.sbg_model_progress_fn.pointer((user, fraction) -> progress.test(fraction) ? 1 : 0, a), model);
            if (result >= 0) return null;
            return NativeTiles.error(result, GameLibrary.error()).getMessage();
        }
    }

    @Override
    public void close() {
        arena.close();
    }
}
