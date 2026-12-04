package com.stonebreak.network.packet.world;

import com.openmason.engine.net.protocol.ByteBufIO;
import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.protocol.PacketCodec;
import io.netty.buffer.ByteBuf;

import java.util.ArrayList;
import java.util.List;

/**
 * Server → one client: the goblin watch (`/goblins`, cheats only). While {@code active}, the
 * server sends what the goblin camps and bands near the player are doing a couple of times a
 * second, as ready-made cards the client's debug overlay shows in its goblin view; an inactive
 * packet (no cards) turns the view off. Plain display data: the client draws it, nothing more.
 */
public record GoblinWatchS2C(boolean active, List<Card> cards) implements Packet {

    /** Most cards one packet carries; longest a title, label or value may be. */
    public static final int MAX_CARDS = 32;
    public static final int MAX_ROWS = 64;
    public static final int MAX_TEXT = 96;

    /**
     * One row: a section header ({@code section}, label only) or a label/value pair. {@code tone} is
     * the value's colour: 0 normal, 1 good, 2 warn, 3 bad, 4 dim (DebugCard.Tone order).
     */
    public record Row(boolean section, String label, String value, int tone) {
        public Row {
            label = label == null ? "" : label;
            value = value == null ? "" : value;
        }
    }

    public record Card(String title, List<Row> rows) {
        public Card {
            title = title == null ? "" : title;
            rows = List.copyOf(rows);
        }
    }

    public GoblinWatchS2C {
        cards = List.copyOf(cards);
    }

    /** Turns the view off. */
    public static GoblinWatchS2C off() {
        return new GoblinWatchS2C(false, List.of());
    }

    public static final PacketCodec<GoblinWatchS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(ByteBuf out, GoblinWatchS2C p) {
            out.writeBoolean(p.active());
            int cards = Math.min(p.cards().size(), MAX_CARDS);
            out.writeByte(cards);
            for (int i = 0; i < cards; i++) {
                Card c = p.cards().get(i);
                ByteBufIO.writeString(out, clip(c.title()), MAX_TEXT);
                int rows = Math.min(c.rows().size(), MAX_ROWS);
                out.writeByte(rows);
                for (int r = 0; r < rows; r++) {
                    Row row = c.rows().get(r);
                    out.writeBoolean(row.section());
                    ByteBufIO.writeString(out, clip(row.label()), MAX_TEXT);
                    ByteBufIO.writeString(out, clip(row.value()), MAX_TEXT);
                    out.writeByte(row.tone());
                }
            }
        }

        @Override
        public GoblinWatchS2C decode(ByteBuf in) {
            boolean active = in.readBoolean();
            int cards = Math.min(in.readUnsignedByte(), MAX_CARDS);
            List<Card> out = new ArrayList<>(cards);
            for (int i = 0; i < cards; i++) {
                String title = ByteBufIO.readString(in, MAX_TEXT);
                int rows = Math.min(in.readUnsignedByte(), MAX_ROWS);
                List<Row> list = new ArrayList<>(rows);
                for (int r = 0; r < rows; r++) {
                    boolean section = in.readBoolean();
                    String label = ByteBufIO.readString(in, MAX_TEXT);
                    String value = ByteBufIO.readString(in, MAX_TEXT);
                    list.add(new Row(section, label, value, in.readUnsignedByte()));
                }
                out.add(new Card(title, list));
            }
            return new GoblinWatchS2C(active, out);
        }
    };

    private static String clip(String s) {
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) : s;
    }
}
