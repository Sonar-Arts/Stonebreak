package com.stonebreak.fx;

import com.openmason.engine.rendering.particles.FxInstance;

/**
 * A shipped FX that plays in place until its owner ends it (a rune zone's circle): started once, set up by the
 * caller through the handle {@link #start} returns, then {@link #end}ed with a fade. The {@link TrailFx} of things
 * that stay put.
 *
 * <p>Main thread only (FX handles live there): {@link #start} does nothing elsewhere. A runtime swap (new world, FX
 * switched off and on) drops the old handle without touching it.
 */
public final class HeldFx {

    private FxInstance instance;
    private FxRuntime owner;

    /**
     * Plays {@code id} at {@code (x, y, z)}, ending any instance this holder already had. Returns the handle so the
     * caller can set its parameters, or null when it did not play (FX off, not shipped, not the main thread).
     */
    public FxInstance start(String id, double x, double y, double z) {
        return start(Fx.runtime(), id, x, y, z);
    }

    /** {@link #start(String, double, double, double)} into {@code runtime} (null = does not play). */
    public FxInstance start(FxRuntime runtime, String id, double x, double y, double z) {
        if (!Fx.onMainThread()) {
            return null;
        }
        end(0f);
        if (runtime == null) {
            return null;
        }
        instance = runtime.play(id, x, y, z);
        owner = instance != null ? runtime : null;
        return instance;
    }

    /** The held instance while it still plays in the installed runtime, else null (nothing to move or set). */
    public FxInstance current() {
        return instance != null && Fx.isInstalled(owner) && instance.isAlive() ? instance : null;
    }

    /** True while an instance is held. */
    public boolean isActive() {
        return instance != null;
    }

    /** Stops emitting (particles already out finish, the emission fades over {@code fadeSeconds}) and lets go. */
    public void end(float fadeSeconds) {
        if (instance == null) {
            return;
        }
        if (!Fx.onMainThread()) {
            Fx.runOnMainThread(() -> end(fadeSeconds));
            return;
        }
        if (Fx.isInstalled(owner)) {
            try {
                instance.stop(fadeSeconds);
                instance.release();
            } catch (IllegalStateException alreadyReturned) {
                // the runtime recycled it already: nothing left to stop or release
            }
        }
        instance = null;
        owner = null;
    }
}
