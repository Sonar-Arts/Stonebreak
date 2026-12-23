package com.stonebreak.ui.worldHud;

import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Damage numbers floating up from hit entities: spawned by {@code LivingEntityCombat}, aged on the
 * render path ({@code FrameRenderer}) and collected each frame as {@link WorldMarker.Kind#DAMAGE}
 * markers for the world HUD document. A critical hit's number is larger, lasts longer and has a
 * {@link WorldMarker.Kind#CRIT} burst behind it; that of a hit its target saved against is smaller and grey.
 */
public class DamageNumbers {

    private static final DamageNumbers INSTANCE = new DamageNumbers();

    private static final float LIFETIME   = 0.75f;
    /** A crit's number flies the same arc, only slower. */
    private static final float CRIT_LIFETIME = 1.1f;
    private static final float CRIT_SCALE    = 1.35f;
    private static final float SAVED_SCALE   = 0.75f;
    private static final int   TEXT_RGB = 0x00FFFFFF, SAVED_TEXT_RGB = 0x00A8A8A8;
    /** Seconds a crit takes to pop up, overshooting its size by {@link #CRIT_OVERSHOOT} on the way. */
    private static final float CRIT_POP_SECONDS = 0.12f;
    private static final float CRIT_OVERSHOOT   = 0.25f;
    /** Half the burst's size, in font sizes of the number on it. */
    private static final float CRIT_BURST_HALF = 1.2f;
    private static final float GRAVITY_PX = 640f;
    private static final float VY_BASE    = -200f;
    private static final float VY_VARY    =   50f;
    private static final float VX_RANGE   =   70f;
    /** Enough for a spell striking every target of the firing range at once, and its damage over time after it. */
    private static final int   MAX_ACTIVE = 128;

    private final List<DamageNumber> active = new ArrayList<>();
    private final java.util.Random random = new java.util.Random();

    private DamageNumbers() {}

    public static DamageNumbers getInstance() {
        return INSTANCE;
    }

    public void spawn(double wx, double wy, double wz, float damage, boolean crit, boolean saved) {
        if (active.size() >= MAX_ACTIVE) return;
        float vx = (random.nextFloat() * 2f - 1f) * VX_RANGE;
        float vy = VY_BASE + (random.nextFloat() * 2f - 1f) * VY_VARY;
        active.add(new DamageNumber(wx, wy, wz, damage, crit, saved, vx, vy));
    }

    public void update(float deltaTime) {
        active.removeIf(n -> {
            n.age += deltaTime;
            return n.age >= n.lifetime();
        });
    }

    /** The live numbers, projected and offset by their arc, as {@link WorldMarker.Kind#DAMAGE} markers (#301). */
    public void collect(Matrix4f vp, int screenW, int screenH, List<WorldMarker> out) {
        Vector4f clip = new Vector4f();
        for (DamageNumber n : active) {
            clip.set(com.openmason.engine.rendering.RenderOrigin.relativeX(n.wx),
                com.openmason.engine.rendering.RenderOrigin.relativeY(n.wy),
                com.openmason.engine.rendering.RenderOrigin.relativeZ(n.wz), 1f);
            vp.transform(clip);
            if (clip.w <= 0f) continue;

            float ndcX = clip.x / clip.w;
            float ndcY = clip.y / clip.w;
            if (Math.abs(ndcX) > 1f || Math.abs(ndcY) > 1f) continue;

            float t    = n.age / n.lifetime();
            float age  = t * LIFETIME; // along the arc
            float offX = n.vx * age;
            float offY = n.vy * age + 0.5f * GRAVITY_PX * age * age;
            float sx   = (ndcX + 1f) * 0.5f * screenW + offX;
            float sy   = (1f - ndcY) * 0.5f * screenH + offY;

            float alpha = t < 0.5f ? 1f : 1f - (t - 0.5f) * 2f;
            float fontSize = Math.min(28f + n.damage * 1.5f, 44f);
            if (n.saved) fontSize *= SAVED_SCALE;
            if (n.crit) {
                fontSize *= CRIT_SCALE * pop(n.age);
                out.add(WorldMarker.crit(WorldMarker.id(WorldMarker.Kind.CRIT, n), sx, sy,
                    fontSize * CRIT_BURST_HALF, alpha)); // first, so the number paints over it
            }

            float baseline = sy + fontSize * 0.35f;
            String text = text(n.damage);

            int textColor   = (int)(alpha * 255)         << 24 | (n.saved ? SAVED_TEXT_RGB : TEXT_RGB);
            int shadowColor = (int)(alpha * 153)         << 24 | 0x001A1A1A;

            out.add(WorldMarker.text(WorldMarker.id(WorldMarker.Kind.DAMAGE, n), WorldMarker.Kind.DAMAGE, sx, baseline,
                text, fontSize, textColor, shadowColor));
        }
    }

    /** Scale of a crit {@code age} seconds old: from nothing past its full size, then back to it. */
    static float pop(float age) {
        if (age < CRIT_POP_SECONDS) {
            return (1f + CRIT_OVERSHOOT) * age / CRIT_POP_SECONDS;
        }
        return 1f + CRIT_OVERSHOOT * Math.max(0f, 1f - (age - CRIT_POP_SECONDS) / CRIT_POP_SECONDS);
    }

    /** Whole points, as ever; a hit of less than one point (a weak burn's tick) shows its tenths rather than 0. */
    static String text(float damage) {
        return damage > 0f && damage < 1f ? String.format(java.util.Locale.ROOT, "%.1f", damage)
                : String.valueOf((int) damage);
    }

    private static final class DamageNumber {
        final double wx, wy, wz;
        final float damage, vx, vy;
        final boolean crit, saved;
        float age;

        DamageNumber(double wx, double wy, double wz, float damage, boolean crit, boolean saved, float vx,
                     float vy) {
            this.wx = wx;
            this.wy = wy;
            this.wz = wz;
            this.damage = damage;
            this.crit = crit;
            this.saved = saved;
            this.vx = vx;
            this.vy = vy;
        }

        float lifetime() {
            return crit ? CRIT_LIFETIME : LIFETIME;
        }
    }
}
