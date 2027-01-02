package com.stonebreak.network;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketDirection;
import com.openmason.engine.net.PacketRegistry;
import com.stonebreak.network.packet.world.BlockStateNamesS2C;
import com.stonebreak.network.packet.world.CubeAckC2S;
import com.stonebreak.network.packet.world.CubeDataS2C;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every packet has the bytes it had when Netty wrote it (OpenMason #221): {@code packet-bytes.txt} was recorded from
 * that code. A different byte needs a new protocol version; then record the line again. {@code packet-values.txt} has the
 * same packets as Java reads them from those bytes, in words ({@link PacketWords}), and then {@code read} lines: other bytes,
 * most of them broken, what Java writes for what it read from them, and the words or why it refused. libstonebreak's
 * {@code game_packets} is held to both files.
 */
class PacketBytesTest {

    private static final int PER_PACKET = 4, HOSTILE_PER_PACKET = 3;

    @Test
    void everyPacketHasItsRecordedBytes() throws Exception {
        List<String> now = new ArrayList<>(), values = new ArrayList<>();
        PacketRegistry registry = StonebreakProtocol.registry();
        for (PacketDirection dir : PacketDirection.values()) {
            for (var e : registry.registeredTypes(dir).entrySet()) {
                int have = 0;
                for (long seed = 1; seed < 4000 && have < PER_PACKET; seed++) {
                    Packet sample = PacketSamples.of(e.getValue(), seed);
                    byte[] bytes = sample == null ? null : encode(registry, dir, sample, 0);
                    if (bytes == null) continue;
                    have++;
                    String line = dir + " " + e.getKey() + " " + e.getValue().getSimpleName() + " " + seed + " ";
                    now.add(line + HexFormat.of().formatHex(bytes));
                    values.add((line + words(registry, dir, e.getKey(), bytes)).strip());
                }
                assertTrue(have > 0, "no sample of " + e.getValue().getSimpleName());
            }
        }
        for (long seed = 1; seed <= 2; seed++) {
            for (int mask : new int[] {0, PacketBuffer.blobMethods()}) {
                byte[] bytes = encode(registry, PacketDirection.CLIENTBOUND, PacketSamples.cubes(seed), mask);
                now.add("cubes " + seed + " " + mask + " " + HexFormat.of().formatHex(bytes));
                values.add("cubes " + seed + " " + mask + " " + words(registry, PacketDirection.CLIENTBOUND,
                    registry.idOf(PacketDirection.CLIENTBOUND, CubeDataS2C.class), bytes));
            }
        }
        for (Packet whole : List.of(new CubeAckC2S(12, 300, 9.5f), new CubeAckC2S(CubeAckC2S.MAX_PROCESSED, 0, 0),
                new BlockStateNamesS2C(27, List.of("facing=north", "", "\u20ac^anim=Open")), new BlockStateNamesS2C(0xFFFF, List.of("last")))) {
            PacketDirection dir = whole instanceof CubeAckC2S ? PacketDirection.SERVERBOUND : PacketDirection.CLIENTBOUND;
            values.add(read(registry, dir, registry.idOf(dir, whole.getClass()), encode(registry, dir, whole, 0)));
        }
        values.addAll(hostile(registry, HOSTILE_PER_PACKET));
        check("packet-bytes.txt", now);
        check("packet-values.txt", values);
    }

    /** Samples with bytes changed, cut off or put in, and now and then nothing but noise. */
    static List<String> hostile(PacketRegistry registry, int perPacket) {
        List<String> lines = new ArrayList<>();
        Random rnd = new Random(482);
        for (PacketDirection dir : PacketDirection.values()) {
            for (var e : registry.registeredTypes(dir).entrySet()) {
                for (int i = 0; i < perPacket; i++) {
                    Packet sample = PacketSamples.of(e.getValue(), 1 + rnd.nextInt(100_000));
                    byte[] bytes = sample == null ? null : encode(registry, dir, sample, 0);
                    if (bytes == null || rnd.nextInt(8) == 0) rnd.nextBytes(bytes = new byte[rnd.nextInt(40)]);
                    for (int change = 1 + rnd.nextInt(3); change > 0 && bytes.length > 0; change--) {
                        int at = rnd.nextInt(bytes.length);
                        switch (rnd.nextInt(6)) {
                            case 0 -> bytes = Arrays.copyOf(bytes, at);
                            case 1 -> {
                                byte[] longer = Arrays.copyOf(bytes, bytes.length + 1);
                                System.arraycopy(bytes, at, longer, at + 1, bytes.length - at);
                                bytes = longer;
                            }
                            case 2 -> bytes[at] = (byte) (0x80 + rnd.nextInt(128));
                            case 3 -> bytes[at] += (byte) (rnd.nextBoolean() ? 1 : -1);
                            default -> bytes[at] = (byte) rnd.nextInt();
                        }
                    }
                    lines.add(read(registry, dir, e.getKey(), bytes));
                }
            }
        }
        return lines;
    }

    private static String read(PacketRegistry registry, PacketDirection dir, int id, byte[] bytes) {
        byte[] again = null;
        try {
            again = encode(registry, dir, registry.decode(dir, id, PacketBuffer.of(bytes)), 0);
        } catch (RuntimeException refused) {
            // the words say why
        }
        return ("read " + dir + " " + id + " 0x" + HexFormat.of().formatHex(bytes) + " "
            + (again == null ? "-" : "0x" + HexFormat.of().formatHex(again)) + " " + words(registry, dir, id, bytes)).strip();
    }

    private static void check(String file, List<String> now) throws IOException {
        Path recorded = Path.of("src/test/resources/network", file);
        if (Boolean.getBoolean("stonebreak.packetBytes.record")) {
            Files.createDirectories(recorded.getParent());
            Files.write(recorded, now);
        }
        assertEquals(String.join("\n", Files.readAllLines(recorded)), String.join("\n", now));
    }

    private static String words(PacketRegistry registry, PacketDirection dir, int id, byte[] bytes) {
        Packet packet;
        try {
            packet = registry.decode(dir, id, PacketBuffer.of(bytes));
        } catch (RuntimeException refused) {
            return "refused=" + PacketWords.text(refused.getMessage());
        }
        return PacketWords.fields((Record) packet);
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
