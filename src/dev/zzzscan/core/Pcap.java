package dev.zzzscan.core;

import java.io.*;
import java.util.Arrays;

/** Reads the PCAP stream sent by PCAPdroid and passes the game's UDP payloads to the decoder. */
public final class Pcap {
    public static final int GAME_PORT = 20501;

    public static void read(InputStream raw, Decoder decoder, Runnable onFirstGamePacket) throws IOException {

        DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 1 << 16));
        byte[] header = new byte[24];
        in.readFully(header);
        boolean little = (header[0] & 0xFF) == 0xD4 || (header[0] & 0xFF) == 0x4D;
        if (!little && (header[0] & 0xFF) != 0xA1) throw new IOException("not a PCAP stream");
        int link = u32(header, 20, little);
        boolean first = true;
        byte[] record = new byte[16];
        while (true) {
            int b = in.read();
            if (b < 0) return;
            record[0] = (byte) b;
            in.readFully(record, 1, 15);
            long seconds = u32(record, 0, little) & 0xFFFFFFFFL;
            int length = u32(record, 8, little);
            if (length < 0 || length > 1 << 20) throw new IOException("bad record length " + length);
            byte[] p = new byte[length];
            in.readFully(p);

            int ip = link == 1 ? 14 : 0; // Ethernet or raw IP
            if (p.length < ip + 20) continue;
            int version = (p[ip] >> 4) & 0xF, udp, protocol;
            if (version == 4) {
                udp = ip + (p[ip] & 0xF) * 4;
                protocol = p[ip + 9] & 0xFF;
            } else if (version == 6) {
                udp = ip + 40;
                protocol = p[ip + 6] & 0xFF;
            } else {
                continue;
            }
            if (protocol != 17 || p.length < udp + 8) continue;
            int src = be16(p, udp), dst = be16(p, udp + 2);
            if (src != GAME_PORT && dst != GAME_PORT) continue;
            int end = Math.min(p.length, udp + be16(p, udp + 4));
            if (end <= udp + 8) continue;
            if (first) {
                first = false;
                if (onFirstGamePacket != null) onFirstGamePacket.run();
            }
            decoder.datagram(Arrays.copyOfRange(p, udp + 8, end), seconds, dst == GAME_PORT);
        }
    }

    private static int be16(byte[] d, int o) { return (d[o] & 0xFF) << 8 | (d[o + 1] & 0xFF); }

    private static int u32(byte[] d, int o, boolean little) {
        int v = (d[o] & 0xFF) << 24 | (d[o + 1] & 0xFF) << 16 | (d[o + 2] & 0xFF) << 8 | (d[o + 3] & 0xFF);
        return little ? Integer.reverseBytes(v) : v;
    }
}
