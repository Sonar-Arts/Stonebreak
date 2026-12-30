package com.stonebreak.network;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketDirection;
import com.openmason.engine.net.PacketRegistry;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every packet has the bytes it had when Netty wrote it (OpenMason #221): {@code packet-bytes.txt} was recorded from
 * that code. A different byte needs a new protocol version; then record the line again.
 */
class PacketBytesTest {

    private static final int PER_PACKET = 4;

    @Test
    void everyPacketHasItsRecordedBytes() throws Exception {
        List<String> now = new ArrayList<>();
        PacketRegistry registry = StonebreakProtocol.registry();
        for (PacketDirection dir : PacketDirection.values()) {
            for (var e : registry.registeredTypes(dir).entrySet()) {
                int have = 0;
                for (long seed = 1; seed < 4000 && have < PER_PACKET; seed++) {
                    Packet sample = PacketSamples.of(e.getValue(), seed);
                    byte[] bytes = sample == null ? null : encode(registry, dir, sample, 0);
                    if (bytes == null) continue;
                    have++;
                    now.add(dir + " " + e.getKey() + " " + e.getValue().getSimpleName() + " " + seed + " "
                        + HexFormat.of().formatHex(bytes));
                }
                assertTrue(have > 0, "no sample of " + e.getValue().getSimpleName());
            }
        }
        for (long seed = 1; seed <= 2; seed++) {
            for (int mask : new int[] {0, PacketBuffer.blobMethods()}) {
                now.add("cubes " + seed + " " + mask + " " + HexFormat.of().formatHex(
                    encode(registry, PacketDirection.CLIENTBOUND, PacketSamples.cubes(seed), mask)));
            }
        }
        Path recorded = Path.of("src/test/resources/network/packet-bytes.txt");
        if (Boolean.getBoolean("stonebreak.packetBytes.record")) {
            Files.createDirectories(recorded.getParent());
            Files.write(recorded, now);
        }
        assertEquals(String.join("\n", Files.readAllLines(recorded)), String.join("\n", now));
    }

    private static byte[] encode(PacketRegistry registry, PacketDirection dir, Packet packet, int peerMethods) {
        try {
            PacketBuffer out = new PacketBuffer().setPeerMethods(peerMethods);
            registry.encode(dir, packet, out);
            return out.toByteArray();
        } catch (RuntimeException unencodable) {
            return null;
        }
    }
}
