package dev.zzzscan.core;

import java.io.ByteArrayOutputStream;
import java.util.*;

/** KCP reassembly, session keys and message decoding (kcp.hpp, session.hpp, pcap.hpp). */
public final class Decoder {
    public interface Listener {
        void onStatus(String status);
    }

    private static final class Segment {
        int frg;
        byte[] data;
    }

    private static final class Stream {
        final Map<Integer, Segment> buffer = new HashMap<>();
        final ArrayDeque<Segment> queue = new ArrayDeque<>();
        int next;
        int conv;
        boolean known;
    }

    public interface Trace {
        void onTrace(String line);
    }

    /** Optional diagnostics: command ids and sizes only, never message contents. */
    public Trace trace;
    private final StringBuilder seen = new StringBuilder();
    private final int[] datagrams = new int[2];
    private long lastReport;

    public void report() {
        if (trace == null) return;
        trace.onTrace("want " + data.cmd("cmdGetEquipDataScRsp") + "," + data.cmd("cmdGetWeaponDataScRsp") + ","
                + data.cmd("cmdGetAvatarDataScRsp") + " key=" + (sessionPad != null) + " have agents="
                + inventory.agents.size() + " engines=" + inventory.engines.size() + " discs=" + inventory.discs.size());
        trace.onTrace("udp out=" + datagrams[1] + " in=" + datagrams[0]
                + " waiting out=" + outgoing.buffer.size() + " in=" + incoming.buffer.size()
                + (incoming.buffer.isEmpty() ? "" : " (missing sn " + incoming.next + ")")
                + " partial in=" + incoming.queue.size()
                + " messages:" + (seen.length() == 0 ? " none" : seen.toString()));
        seen.setLength(0);
    }

    private final GameData data;
    private final long seed;
    private final byte[] initialPad;
    private final Listener listener;
    public final Inventory inventory;
    private final Stream incoming = new Stream(), outgoing = new Stream();
    private Long serverRandKey;
    private byte[] sessionPad;
    private boolean searchFailed;
    private final List<Pending> pending = new ArrayList<>();
    private final List<byte[]> samples = new ArrayList<>();
    private long sampleTime;

    private static final class Pending {
        final int cmd;
        final byte[] body;

        Pending(int cmd, byte[] body) {
            this.cmd = cmd;
            this.body = body;
        }
    }

    public Decoder(GameData data, long seed, Inventory inventory, Listener listener) {
        this.data = data;
        this.seed = seed;
        this.initialPad = Crypto.pad(seed, false);
        this.inventory = inventory;
        this.listener = listener;
    }

    private static int le32(byte[] d, int o) {
        return (d[o] & 0xFF) | (d[o + 1] & 0xFF) << 8 | (d[o + 2] & 0xFF) << 16 | (d[o + 3] & 0xFF) << 24;
    }

    /** One UDP payload, which may hold several KCP segments. */
    public void datagram(byte[] d, long unixSeconds, boolean fromClient) {
        Stream s = fromClient ? outgoing : incoming;
        int off = 0;
        while (d.length - off >= 28) {
            int conv = le32(d, off), sn = le32(d, off + 16), len = le32(d, off + 24);
            int cmd = d[off + 8] & 0xFF, frg = d[off + 9] & 0xFF;
            if (len < 0 || len > d.length - off - 28) break;
            if (cmd == 81 && len > 0) {
                if (s.known && s.conv != conv) { // the game reconnected
                    s.buffer.clear();
                    s.queue.clear();
                    s.known = false;
                }
                if (!s.known) {
                    s.next = sn;
                    s.conv = conv;
                    s.known = true;
                }
                if (sn - s.next >= 0 && !s.buffer.containsKey(sn)) {
                    Segment seg = new Segment();
                    seg.frg = frg;
                    seg.data = Arrays.copyOfRange(d, off + 28, off + 28 + len);
                    s.buffer.put(sn, seg);
                }
                promote(s);
                if (s.buffer.size() > 1024) { // a segment was lost for good, skip the gap
                    int first = 0;
                    boolean any = false;
                    for (int k : s.buffer.keySet()) {
                        if (!any || k - first < 0) first = k;
                        any = true;
                    }
                    s.next = first;
                    promote(s);
                }
            }
            off += 28 + len;
        }
        drain(s, unixSeconds);
        datagrams[fromClient ? 1 : 0]++;
        if (unixSeconds - lastReport >= 5) {
            lastReport = unixSeconds;
            report();
        }
    }

    private static void promote(Stream s) {
        Segment seg;
        while ((seg = s.buffer.remove(s.next)) != null) {
            s.queue.add(seg);
            s.next++;
        }
    }

    private void drain(Stream s, long unixSeconds) {
        while (!s.queue.isEmpty()) {
            int count = s.queue.peek().frg + 1;
            if (s.queue.size() < count) break;
            Iterator<Segment> it = s.queue.iterator();
            boolean complete = true;
            for (int i = 0; i < count; i++) {
                if (it.next().frg != count - 1 - i) {
                    complete = false;
                    break;
                }
            }
            if (!complete) {
                s.queue.poll();
                continue;
            }
            ByteArrayOutputStream msg = new ByteArrayOutputStream();
            for (int i = 0; i < count; i++) {
                byte[] part = s.queue.poll().data;
                msg.write(part, 0, part.length);
            }
            message(msg.toByteArray(), unixSeconds);
        }
    }

    /** Message header: 4 magic bytes, then big endian command id, head length and body length. */
    private void message(byte[] m, long unixSeconds) {
        if (m.length < 12) return;
        int cmd = (m[4] & 0xFF) << 8 | (m[5] & 0xFF);
        int head = (m[6] & 0xFF) << 8 | (m[7] & 0xFF);
        int bodyLength = Integer.reverseBytes(le32(m, 8));
        int start = Math.min(m.length, 12 + head);
        int length = bodyLength < 0 ? 0 : Math.min(bodyLength, m.length - start);
        byte[] body = Arrays.copyOfRange(m, start, start + length);
        if (seen.length() < 4000) seen.append(' ').append(cmd).append('/').append(length);

        if (cmd == data.cmd("cmdPlayerGetTokenScRsp")) { // also a new login after a restart
            Long key = serverKey(Crypto.xor(body, initialPad));
            if (key != null) {
                serverRandKey = key;
                sessionPad = null;
                searchFailed = false;
                pending.clear();
                samples.clear();
                inventory.clear();
                listener.onStatus(L.t("Вход в игру замечен, подбираю ключ сессии…", "Game login detected, looking for the session key…"));
            } else {
                listener.onStatus(L.t("Не удалось расшифровать вход. Проверьте выбранный регион.", "Could not decrypt the login. Check the selected region."));
            }
            return;
        }

        if (serverRandKey != null && sessionPad == null) {
            waitingForKey(cmd, body, unixSeconds);
            return;
        }
        inventoryMessage(cmd, body);
    }

    /**
     * Keeps messages until the session key is known. A wrong key can make one message look valid by
     * chance, so a candidate has to fit at least two of three different messages.
     */
    private void waitingForKey(int cmd, byte[] body, long unixSeconds) {
        if (searchFailed) return;
        if (pending.size() < 500) pending.add(new Pending(cmd, body));
        if (body.length >= 100 && body.length <= 8000 && samples.size() < 3) {
            if (samples.isEmpty()) sampleTime = unixSeconds;
            samples.add(body);
        }
        if (samples.size() < 3) return;

        // The Android client seeds its key with -1 rather than the time (seen in a real capture,
        // probably a saturating number conversion on ARM). The PC client uses the time.
        tryClientKey(Crypto.clientRandKeyFromSeed(-1), L.t("клиент Android", "Android client"));
        if (sessionPad == null) findSessionKey(0, 10);
        if (sessionPad == null) {
            // The key may have been seeded well before these packets (or from local time).
            listener.onStatus(L.t("Расширенный подбор ключа, это может занять несколько секунд…", "Extended key search, this may take a few seconds…"));
            findSessionKey(11, 90000);
        }
        if (sessionPad == null) {
            searchFailed = true;
            listener.onStatus(L.t("Ключ сессии подобрать не удалось.", "Could not find the session key."));
        } else {
            for (Pending p : pending) inventoryMessage(p.cmd, p.body);
        }
        pending.clear();
    }

    private void inventoryMessage(int cmd, byte[] body) {
        if (trace != null && (cmd == data.cmd("cmdGetEquipDataScRsp") || cmd == data.cmd("cmdGetWeaponDataScRsp")
                || cmd == data.cmd("cmdGetAvatarDataScRsp"))) {
            List<Proto.Field> probe = sessionPad == null ? null : Proto.parse(Crypto.xor(body, sessionPad));
            Map<String, Integer> shape = new TreeMap<>();
            if (probe != null) {
                for (Proto.Field f : probe) {
                    String k = f.number + ":" + f.wire;
                    shape.put(k, shape.containsKey(k) ? shape.get(k) + 1 : 1);
                }
            }
            trace.onTrace("inventory message " + cmd + " key=" + (sessionPad != null)
                    + " parsed=" + (probe != null) + " fields(number:type=count)=" + shape);
        }
        if (sessionPad == null) return;

        boolean discs = cmd == data.cmd("cmdGetEquipDataScRsp");
        boolean engines = cmd == data.cmd("cmdGetWeaponDataScRsp");
        boolean agents = cmd == data.cmd("cmdGetAvatarDataScRsp");
        if (!discs && !engines && !agents) return;

        List<Proto.Field> fields = Proto.parse(Crypto.xor(body, sessionPad));
        if (fields == null) {
            listener.onStatus(L.t("Не удалось разобрать сообщение ", "Could not parse message ") + cmd);
            return;
        }
        data.unxor(fields, data.byCmd.get(cmd), 0);

        int list = discs ? data.field("equipData", "discs")
                : engines ? data.field("weaponData", "weapons") : data.field("agentData", "agents");
        synchronized (inventory) {
            for (Proto.Field f : fields) {
                if (f.number != list || f.wire != 2) continue;
                List<Proto.Field> item = Proto.parse(f.bytes);
                if (item == null) continue;
                if (discs) disc(item);
                else if (engines) engine(item);
                else agent(item);
            }
        }
        listener.onStatus(L.t("Получено: агентов ", "Received: agents ") + inventory.agents.size() + L.t(", амплификаторов ", ", W-Engines ")
                + inventory.engines.size() + L.t(", дисков ", ", discs ") + inventory.discs.size());
    }

    private void findSessionKey(int from, int to) {
        for (int distance = from; distance <= to; distance++) {
            for (int delta = distance; ; delta = -delta) {
                tryClientKey(Crypto.clientRandKey(sampleTime + delta), L.t("сдвиг ", "offset ") + delta + L.t(" с", " s"));
                if (sessionPad != null) return;
                if (delta <= 0) break;
            }
        }
    }

    private void tryClientKey(long clientKey, String how) {
        byte[] pad = Crypto.pad(serverRandKey ^ clientKey, true);
        int fits = 0;
        for (byte[] sample : samples) if (plausible(sample, pad)) fits++;
        if (fits >= 2) {
            sessionPad = pad;
            listener.onStatus(L.t("Ключ сессии найден (", "Session key found (") + how
                    + L.t("), жду данные инвентаря…", "), waiting for inventory data…"));
        }
    }

    private static boolean plausible(byte[] body, byte[] pad) {
        List<Proto.Field> fields = Proto.parse(Crypto.xor(body, pad));
        if (fields == null || fields.isEmpty()) return false;
        for (Proto.Field f : fields) if (f.number > 5000 || f.wire == 3) return false;
        return true;
    }

    private static Long serverKey(byte[] body) {
        List<Proto.Field> fields = Proto.parse(body);
        if (fields == null) return null;
        for (Proto.Field f : fields) {
            if (f.wire != 2) continue;
            byte[] cipher = Base64.decode(new String(f.bytes, java.nio.charset.Charset.forName("ISO-8859-1")));
            if (cipher.length != 128) continue;
            try {
                byte[] plain = Crypto.rsaDecrypt(cipher);
                if (plain.length != 8) continue;
                long key = 0;
                for (int i = 7; i >= 0; i--) key = key << 8 | (plain[i] & 0xFF);
                return key;
            } catch (Exception ignored) {
                // not the field we are looking for
            }
        }
        return null;
    }

    private void disc(List<Proto.Field> item) {
        Inventory.Disc d = new Inventory.Disc();
        int uid = data.field("discInfo", "uid"), id = data.field("discInfo", "id");
        int level = data.field("discInfo", "level"), main = data.field("discInfo", "mainStat");
        int sub = data.field("discInfo", "subStats");
        for (Proto.Field f : item) {
            if (f.number == uid) d.uid = (int) f.value;
            else if (f.number == id) d.id = (int) f.value;
            else if (f.number == level) d.level = (int) f.value;
            else if (f.number == main) d.main = stat(f);
            else if (f.number == sub) d.subs.add(stat(f));
        }
        inventory.discs.put(d.uid, d);
    }

    private Inventory.Stat stat(Proto.Field field) {
        Inventory.Stat s = new Inventory.Stat();
        List<Proto.Field> fields = field.wire == 2 ? Proto.parse(field.bytes) : null;
        if (fields == null) return s;
        for (Proto.Field f : fields) {
            if (f.number == data.field("discStat", "key")) s.key = (int) f.value;
            else if (f.number == data.field("discStat", "base_value")) s.base = (int) f.value;
            else if (f.number == data.field("discStat", "add_value")) s.add = (int) f.value;
        }
        return s;
    }

    private void engine(List<Proto.Field> item) {
        Inventory.Engine e = new Inventory.Engine();
        for (Proto.Field f : item) {
            if (f.number == data.field("weaponInfo", "id")) e.id = (int) f.value;
            else if (f.number == data.field("weaponInfo", "uid")) e.uid = (int) f.value;
            else if (f.number == data.field("weaponInfo", "level")) e.level = (int) f.value;
            else if (f.number == data.field("weaponInfo", "phase")) e.phase = (int) f.value;
            else if (f.number == data.field("weaponInfo", "modification")) e.modification = (int) f.value;
        }
        inventory.engines.put(e.uid, e);
    }

    private void agent(List<Proto.Field> item) {
        Inventory.Agent a = new Inventory.Agent();
        for (Proto.Field f : item) {
            if (f.number == data.field("agentInfo", "id")) a.id = (int) f.value;
            else if (f.number == data.field("agentInfo", "level")) a.level = (int) f.value;
            else if (f.number == data.field("agentInfo", "promotion")) a.promotion = (int) f.value;
            else if (f.number == data.field("agentInfo", "weaponUid")) a.weaponUid = (int) f.value;
            else if (f.number == data.field("agentInfo", "mindscape")) a.mindscape = (int) f.value;
            else if (f.number == data.field("agentInfo", "skills")) a.skills.add(sub(f, "agentSkill", "level"));
            else if (f.number == data.field("agentInfo", "dressed_equips")) a.equips.add(sub(f, "agentEquip", "uid"));
        }
        inventory.agents.put(a.id, a);
    }

    private int sub(Proto.Field field, String group, String name) {
        List<Proto.Field> fields = field.wire == 2 ? Proto.parse(field.bytes) : null;
        if (fields != null) {
            for (Proto.Field f : fields) if (f.number == data.field(group, name)) return (int) f.value;
        }
        return 0;
    }
}
