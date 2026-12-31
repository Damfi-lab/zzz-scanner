import dev.zzzscan.core.*;
import java.io.*;
import java.lang.reflect.*;
import java.math.BigInteger;
import java.nio.*;
import java.nio.file.*;
import java.security.KeyFactory;
import java.security.spec.RSAPublicKeySpec;
import java.util.*;
import javax.crypto.Cipher;

/** Builds a fake game session (login, three inventory messages) as a PCAP and decodes it. */
public class PipelineTest {
    static GameData data;
    static final ByteArrayOutputStream pcap = new ByteArrayOutputStream();
    static int[] sn = {100, 7000};
    static long OFFSET = 3;

    // Proto.Field has a package private constructor, so messages are written by hand here.
    static void varint(ByteArrayOutputStream o, long v) { while ((v & ~127L) != 0) { o.write((int) (v & 127) | 128); v >>>= 7; } o.write((int) v); }
    static byte[] msg(Object... kv) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < kv.length; i += 2) {
            int n = (Integer) kv[i];
            if (kv[i + 1] instanceof byte[]) { byte[] b = (byte[]) kv[i + 1]; varint(o, n << 3 | 2); varint(o, b.length); o.write(b, 0, b.length); }
            else { varint(o, n << 3); varint(o, ((Number) kv[i + 1]).longValue()); }
        }
        return o.toByteArray();
    }

    /** Applies the same XOR the game applies (it is its own inverse). */
    static byte[] obfuscate(byte[] plain, int cmd) throws Exception {
        List<Proto.Field> f = Proto.parse(plain);
        Field byCmd = GameData.class.getDeclaredField("byCmd"); byCmd.setAccessible(true);
        Method unxor = GameData.class.getDeclaredMethod("unxor", List.class, Map.class, int.class); unxor.setAccessible(true);
        unxor.invoke(data, f, ((Map<?, ?>) byCmd.get(data)).get(cmd), 0);
        return Proto.write(f);
    }

    static void send(boolean fromClient, int cmd, byte[] body, long time, int fragment) throws Exception {
        ByteBuffer m = ByteBuffer.allocate(12 + body.length);
        m.putInt(0x01234567).putShort((short) cmd).putShort((short) 0).putInt(body.length).put(body);
        byte[] all = m.array();
        int count = (all.length + fragment - 1) / fragment, dir = fromClient ? 0 : 1;
        List<byte[]> packets = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            byte[] part = Arrays.copyOfRange(all, i * fragment, Math.min(all.length, (i + 1) * fragment));
            ByteBuffer k = ByteBuffer.allocate(28 + part.length).order(ByteOrder.LITTLE_ENDIAN);
            k.putInt(1).putInt(2).put((byte) 81).put((byte) (count - 1 - i)).putShort((short) 128).putInt(0)
             .putInt(sn[dir]++).putInt(0).putInt(part.length).put(part);
            packets.add(k.array());
        }
        if (packets.size() > 2) { Collections.swap(packets, 1, 2); packets.add(packets.get(1)); } // reorder + retransmit
        for (byte[] udp : packets) {
            ByteBuffer ip = ByteBuffer.allocate(28 + udp.length);
            ip.put((byte) 0x45).put((byte) 0).putShort((short) ip.capacity()).putInt(0).put((byte) 64).put((byte) 17).putShort((short) 0).putLong(0);
            ip.putShort((short) (fromClient ? 40000 : 20501)).putShort((short) (fromClient ? 20501 : 40000)).putShort((short) (8 + udp.length)).putShort((short) 0).put(udp);
            ByteBuffer r = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
            r.putInt((int) time).putInt(0).putInt(ip.capacity()).putInt(ip.capacity());
            pcap.write(r.array()); pcap.write(ip.array());
        }
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) OFFSET = Long.parseLong(args[0]);
        data = new GameData(new String(Files.readAllBytes(Paths.get("assets/datamine.json"))), new String(Files.readAllBytes(Paths.get("assets/nap.json"))));
        data.loadNames("{\"1011\":{\"rank\":3,\"en\":\"Anby\"}}", "{\"31000\":{\"en\":{\"name\":\"Woodpecker Electro\"}}}",
                "{\"14001\":{\"rank\":4,\"en\":\"Deep Sea Visitor\"}}");
        long seed = data.seeds.get("Europe"), time = 1798628400L, serverKey = 0x1122334455667788L;

        BigInteger n = new BigInteger(1, java.util.Base64.getDecoder().decode("rkQoCtGS5YSrzxm89Wq3GSR/uw5AJDwGqu+tkXViZwOF8H6xgL7KPi2OVATHCoaNFLTAD5nlLSjg0pHEAqHafvXtzj4Gh8tvF2A6/8yB5ceT3Oszo9UR5d7hsI55sxb37QUpQLHYoxKs79FohJ74Z5V2LgSY+0XvbGxMHxhxHTc="));
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, BigInteger.valueOf(65537))));
        byte[] enc = c.doFinal(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(serverKey).array());

        pcap.write(ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt(0xa1b2c3d4).putShort((short) 2).putShort((short) 4)
                .putInt(0).putInt(0).putInt(65535).putInt(101).array());
        send(false, 1290, Crypto.xor(msg(1, java.util.Base64.getEncoder().encode(enc)), Crypto.pad(seed, false)), time, 100);

        byte[] pad = Crypto.pad(serverKey ^ (OFFSET == 999999 ? Crypto.clientRandKeyFromSeed(-1) : Crypto.clientRandKey(time + OFFSET)), true);
        Random random = new Random(7);
        for (int size : new int[] {600, 240, 290}) {
            byte[] text = new byte[size];
            random.nextBytes(text);
            send(true, 9999, Crypto.xor(msg(1, text, 2, 5), pad), time, 1000);
        }

        byte[] stat = msg(14, 12103, 15, 100, 6, 1), sub = msg(14, 20103, 15, 240, 6, 3);
        byte[] disc = msg(9, 555, 3, 31044, 4, 15, 15, stat, 10, sub);
        byte[] engine = msg(8, 14001, 10, 777, 11, 60, 12, 1, 14, 5);
        Object[] a = {13, 1011, 9, 60, 5, 6, 11, 777, 4, 2, 10, msg(1, 555, 8, 4)};
        List<Object> agent = new ArrayList<>(Arrays.asList(a));
        for (int level : new int[] {11, 12, 9, 10, 7, 8}) { agent.add(7); agent.add(msg(4, 0, 13, level)); }
        int[][] m = {{1336, 8}, {5358, 12}, {3943, 15}};
        byte[][] items = {disc, engine, msg(agent.toArray())};
        for (int i = 0; i < 3; i++) send(false, m[i][0], Crypto.xor(obfuscate(msg(m[i][1], items[i]), m[i][0]), pad), time + 1, 40);

        Inventory inv = new Inventory();
        List<String> log = new ArrayList<>();
        Pcap.read(new ByteArrayInputStream(pcap.toByteArray()), new Decoder(data, seed, inv, log::add), null);
        log.forEach(System.out::println);
        List<String> skipped = new ArrayList<>();
        String json = inv.export(data, new Inventory.Settings(), skipped);
        System.out.println(json);
        check(inv.discs.size() == 1 && inv.engines.size() == 1 && inv.agents.size() == 1, "counts");
        check(skipped.isEmpty(), "skipped " + skipped);
        check(json.contains("\"setKey\":\"WoodpeckerElectro\",\"slotKey\":\"4\",\"level\":15,\"rarity\":\"S\",\"mainStatKey\":\"atk\",\"location\":\"Anby\""), "disc");
        check(json.contains("\"upgrades\":3"), "substat");
        check(json.contains("\"key\":\"DeepSeaVisitor\",\"level\":60,\"modification\":5,\"phase\":1,\"location\":\"Anby\""), "engine");
        check(json.contains("\"promotion\":5,\"core\":6,\"dodge\":9,\"basic\":11,\"chain\":10,\"special\":12,\"assist\":8"), "agent");
        System.out.println("PASS");
    }
}
