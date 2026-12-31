package dev.zzzscan.core;

import java.io.ByteArrayOutputStream;
import java.util.*;

/** Schema-less protobuf reader, the counterpart of google::protobuf::UnknownFieldSet. */
public final class Proto {
    public static final class Field {
        public final int number;
        public final int wire;
        public long value;   // varint and fixed
        public byte[] bytes; // length delimited

        Field(int number, int wire) { this.number = number; this.wire = wire; }
    }

    /** Returns null if the data is not a well formed message. */
    public static List<Field> parse(byte[] d) {
        int[] pos = {0};
        List<Field> out = parse(d, pos, 0, 0);
        return pos[0] == d.length ? out : null;
    }

    private static List<Field> parse(byte[] d, int[] pos, int group, int depth) {
        List<Field> out = new ArrayList<>();
        while (pos[0] < d.length) {
            Long tag = varint(d, pos);
            if (tag == null || tag < 0 || tag > 0xFFFFFFFFL) return null;
            int number = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (number == 0) return null;
            Field f = new Field(number, wire);
            if (wire == 0) {
                Long v = varint(d, pos);
                if (v == null) return null;
                f.value = v;
            } else if (wire == 1 || wire == 5) {
                int n = wire == 1 ? 8 : 4;
                if (d.length - pos[0] < n) return null;
                for (int i = 0; i < n; i++) f.value |= (d[pos[0]++] & 0xFFL) << (8 * i);
            } else if (wire == 2) {
                Long len = varint(d, pos);
                if (len == null || len < 0 || len > d.length - pos[0]) return null;
                f.bytes = Arrays.copyOfRange(d, pos[0], pos[0] + len.intValue());
                pos[0] += len.intValue();
            } else if (wire == 3) {
                if (depth > 64 || parse(d, pos, number, depth + 1) == null) return null;
            } else if (wire == 4) {
                return number == group ? out : null;
            } else {
                return null;
            }
            out.add(f);
        }
        return group == 0 ? out : null;
    }

    private static Long varint(byte[] d, int[] pos) {
        long v = 0;
        for (int shift = 0; shift < 70; shift += 7) {
            if (pos[0] >= d.length) return null;
            byte b = d[pos[0]++];
            v |= (long) (b & 0x7F) << shift;
            if (b >= 0) return v;
        }
        return null;
    }

    public static byte[] write(List<Field> fields) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Field f : fields) {
            if (f.wire == 3) continue; // groups are not used by the game
            writeVarint(out, ((long) f.number << 3) | f.wire);
            if (f.wire == 0) writeVarint(out, f.value);
            else if (f.wire == 2) {
                writeVarint(out, f.bytes.length);
                out.write(f.bytes, 0, f.bytes.length);
            } else {
                int n = f.wire == 1 ? 8 : 4;
                for (int i = 0; i < n; i++) out.write((int) (f.value >>> (8 * i)));
            }
        }
        return out.toByteArray();
    }

    static void writeVarint(ByteArrayOutputStream out, long v) {
        while ((v & ~0x7FL) != 0) {
            out.write((int) (v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write((int) v);
    }
}
