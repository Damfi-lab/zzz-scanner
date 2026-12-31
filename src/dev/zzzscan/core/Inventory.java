package dev.zzzscan.core;

import java.util.*;

/** Decoded items and the ZOD export (data/*.hpp, serialization/zod/*.cpp). */
public final class Inventory {
    public static final class Stat { public int key, base, add; }

    public static final class Disc {
        public int uid, id, level;
        public Stat main = new Stat();
        public final List<Stat> subs = new ArrayList<>();
    }

    public static final class Engine { public int id, uid, level, phase, modification; }

    public static final class Agent {
        public int id, level, promotion, weaponUid, mindscape;
        public final List<Integer> skills = new ArrayList<>();
        public final List<Integer> equips = new ArrayList<>();
    }

    public static final class Settings {
        public boolean discs = true, agents = true, engines = true;
        public int minDiscRarity = 3, minDiscLevel = 0;
        public int minEngineRarity = 3, minEngineLevel = 0;
        public int minAgentRarity = 4, minAgentLevel = 0;
    }

    public final Map<Integer, Disc> discs = new LinkedHashMap<>();
    public final Map<Integer, Engine> engines = new LinkedHashMap<>();
    public final Map<Integer, Agent> agents = new LinkedHashMap<>();

    public synchronized void clear() {
        discs.clear();
        engines.clear();
        agents.clear();
    }

    private static final Map<Integer, String> STATS = new HashMap<>();

    static {
        Object[] s = {11102, "hp_", 11103, "hp", 12102, "atk_", 12103, "atk", 12202, "impact_", 13102, "def_",
                13103, "def", 20103, "crit_", 21103, "crit_dmg_", 23103, "pen_", 23203, "pen", 30502, "enerRegen_",
                31203, "anomProf", 31402, "anomMas_", 31503, "physical_dmg_", 31603, "fire_dmg_", 31703, "ice_dmg_",
                31803, "electric_dmg_", 31903, "ether_dmg_", 32303, "wind_dmg_"};
        for (int i = 0; i < s.length; i += 2) STATS.put((Integer) s[i], (String) s[i + 1]);
    }

    public static String zodKey(String name) {
        StringBuilder out = new StringBuilder();
        boolean start = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '\'' || c == '-') continue;
            if (c < 128 && Character.isLetterOrDigit(c)) {
                out.append(start ? Character.toUpperCase(c) : c);
                start = false;
            } else {
                start = true;
            }
        }
        return out.toString();
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /** @param skipped receives a line for every item that could not be exported */
    public synchronized String export(GameData data, Settings s, List<String> skipped) {
        Map<Integer, String> engineOwner = new HashMap<>(), discOwner = new HashMap<>();
        for (Agent a : agents.values()) {
            GameData.Named n = data.characters.get(a.id);
            if (n == null) continue;
            engineOwner.put(a.weaponUid, zodKey(n.name));
            for (int uid : a.equips) discOwner.put(uid, zodKey(n.name));
        }

        Map<String, Object> root = map("format", "ZOD", "version", 1, "source", "ZZZ Packet Capture");

        if (s.agents) {
            List<Object> list = new ArrayList<>();
            for (Agent a : agents.values()) {
                GameData.Named n = data.characters.get(a.id);
                if (n == null || a.skills.size() < 6) {
                    skipped.add("agent " + a.id);
                    continue;
                }
                if (a.level < s.minAgentLevel || n.rank + 1 < s.minAgentRarity) continue;
                String key = zodKey(n.name);
                list.add(map("equippedEngine", "", "key", key, "level", a.level, "mindscape", a.mindscape,
                        "promotion", a.promotion - 1, "core", a.skills.get(4) - 1, "dodge", a.skills.get(2),
                        "basic", a.skills.get(0), "chain", a.skills.get(3), "special", a.skills.get(1),
                        "assist", a.skills.get(5), "potential", 0, "id", key));
            }
            root.put("characters", list);
        }

        if (s.discs) {
            List<Object> list = new ArrayList<>();
            for (Disc d : discs.values()) {
                int rarity = d.id / 10 % 10 + 1;
                String set = data.sets.get(d.id / 100 * 100);
                String main = STATS.get(d.main.key);
                if (set == null || main == null || rarity < 3 || rarity > 5) {
                    skipped.add("disc " + d.id);
                    continue;
                }
                if (d.level < s.minDiscLevel || rarity < s.minDiscRarity) continue;
                List<Object> subs = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    Stat st = i < d.subs.size() ? d.subs.get(i) : null;
                    String key = st == null ? null : STATS.get(st.key);
                    subs.add(map("key", key == null ? "" : key, "upgrades", st == null ? 0 : st.add));
                }
                String owner = discOwner.get(d.uid);
                list.add(map("setKey", zodKey(set), "slotKey", String.valueOf(d.id % 10), "level", d.level,
                        "rarity", rarity == 3 ? "B" : rarity == 4 ? "A" : "S", "mainStatKey", main,
                        "location", owner == null ? "" : owner, "lock", false, "trash", false, "substats", subs));
            }
            root.put("discs", list);
        }

        if (s.engines) {
            List<Object> list = new ArrayList<>();
            for (Engine e : engines.values()) {
                GameData.Named n = data.weapons.get(e.id);
                if (n == null) {
                    skipped.add("engine " + e.id);
                    continue;
                }
                if (e.level < s.minEngineLevel || n.rank + 1 < s.minEngineRarity) continue;
                String owner = engineOwner.get(e.uid);
                list.add(map("key", zodKey(n.name), "level", e.level, "modification", e.modification,
                        "phase", e.phase, "location", owner == null ? "" : owner, "lock", false,
                        "id", "zzz_wengine_" + (e.uid & 0xFFFFFFFFL)));
            }
            root.put("wengines", list);
        }
        return Json.write(root);
    }
}
