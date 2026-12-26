package com.stonebreak.world.generation.diffusion;


/**
 * A tile's surface channels (TGMPipe v3): per {@link SurfaceChannel#slot() slot} a row-major byte plane of the
 * tile's columns (same layout as {@link TerrainTile}'s planes) or null when the tile does not carry that channel.
 * Bytes are unsigned; {@link SurfaceChannel#NO_DATA} = no data. Immutable after decoding.
 */
public final class SurfaceChannels {
    /** A tile without surface channels (older service, overview tile, model without the producing nodes). */
    public static final SurfaceChannels NONE = new SurfaceChannels(new byte[SurfaceChannel.SLOTS][]);

    private final byte[][] planes;   // [slot] -> plane or null
    private final boolean empty;     // computed once: isEmpty() runs per sample in the coarse profiles

    public SurfaceChannels(byte[][] planesBySlot) {
        if (planesBySlot.length != SurfaceChannel.SLOTS) {
            throw new IllegalArgumentException("expected " + SurfaceChannel.SLOTS + " slots");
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
