package com.stonebreak.frozen;


/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * A tile's surface channels (FrozenTerrainPipe v3): per {@link FrozenSurfaceChannel#slot() slot} a row-major byte plane of the
 * tile's columns (same layout as {@link FrozenTile}'s planes) or null when the tile does not carry that channel.
 * Bytes are unsigned; {@link FrozenSurfaceChannel#NO_DATA} = no data. Immutable after decoding.
 */
public final class FrozenSurfaceChannels {
    /** A tile without surface channels (older service, overview tile, model without the producing nodes). */
    public static final FrozenSurfaceChannels NONE = new FrozenSurfaceChannels(new byte[FrozenSurfaceChannel.SLOTS][]);

    private final byte[][] planes;   // [slot] -> plane or null
    private final boolean empty;     // computed once: isEmpty() runs per sample in the coarse profiles

    public FrozenSurfaceChannels(byte[][] planesBySlot) {
        if (planesBySlot.length != FrozenSurfaceChannel.SLOTS) {
            throw new IllegalArgumentException("expected " + FrozenSurfaceChannel.SLOTS + " slots");
        }
        this.planes = planesBySlot;
        boolean none = true;
        for (byte[] p : planesBySlot) {
            if (p != null) {
                none = false;
                break;
            }
        }
        this.empty = none;
    }

    /** True when no channel is present. */
    public boolean isEmpty() {
        return empty;
    }

    /** The raw plane of a slot (null when absent); do not modify. */
    public byte[] plane(int slot) {
        return planes[slot];
    }
}
