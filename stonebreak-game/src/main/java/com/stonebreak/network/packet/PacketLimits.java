package com.stonebreak.network.packet;

/** The longest texts and lists of the protocol, for the fields several packets share. */
public final class PacketLimits {

    /** One full section. */
    public static final int MAX_MULTI_BLOCK_ENTRIES = 4096;
    public static final int MAX_USERNAME_CHARS = 32;
    public static final int MAX_CHAT_CHARS = 256;
    public static final int MAX_REASON_CHARS = 128;

    private PacketLimits() {}
}
